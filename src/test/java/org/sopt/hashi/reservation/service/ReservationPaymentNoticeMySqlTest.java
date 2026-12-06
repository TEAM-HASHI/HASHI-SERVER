package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.UserPort;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 입금 안내 성공 시각으로 확정하는 입금 기한이 동시 요청과 롤백에서도 한 값으로 남는지 실제 MySQL 잠금으로 확인한다. */
@Testcontainers
@DataJpaTest
@Import({ReservationService.class, TimeConfig.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReservationPaymentNoticeMySqlTest {

    private static final Instant WAIT_START = Instant.parse("2026-11-27T01:00:00.123456Z");
    private static final Instant PROVISIONAL = WAIT_START.plusSeconds(86_400);

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Autowired ReservationRepository reservations;
    @Autowired TransactionTemplate transactions;
    @Autowired ReservationService reservationService;
    @MockitoBean PointPort points;
    @MockitoBean UserPort users;
    @MockitoBean RestaurantPort restaurants;
    @MockitoBean CurrentUserProvider currentUser;
    @MockitoBean CurrentActorProvider actor;
    @MockitoBean MediaPort media;

    @Test
    void 안내_전에는_임시_기한이고_확정된_기한은_다시_읽어도_확정으로_구분된다() {
        Long id = awaitingPayment();
        Reservation waiting = reservations.findById(id).orElseThrow();
        assertThat(waiting.getPaymentDeadline()).isEqualTo(PROVISIONAL);
        assertThat(waiting.paymentNoticeRecorded()).isFalse();

        Instant deadline = transactions.execute(tx -> reservations.findForUpdate(id).orElseThrow()
                .recordPaymentNotice(WAIT_START.plusSeconds(300)).orElseThrow());

        Reservation reloaded = reservations.findById(id).orElseThrow();
        assertThat(reloaded.getPaymentDeadline()).isEqualTo(deadline).isEqualTo(WAIT_START.plusSeconds(300 + 86_400));
        assertThat(reloaded.paymentNoticeRecorded()).isTrue();
    }

    @Test
    void 안내가_동시에_기록돼도_양쪽이_처음_확정한_같은_기한을_받는다() throws Exception {
        Long id = awaitingPayment();
        var start = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(recordNotice(id, WAIT_START.plusSeconds(10), start));
            var second = workers.submit(recordNotice(id, WAIT_START.plusSeconds(40), start));
            Instant deadline = first.get(10, TimeUnit.SECONDS);

            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(deadline);
            assertThat(deadline).isIn(WAIT_START.plusSeconds(10 + 86_400), WAIT_START.plusSeconds(40 + 86_400));
            assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(deadline);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void 안내와_관리자_취소가_겹쳐도_먼저_잠근_쪽의_결과만_남는다() throws Exception {
        Long id = awaitingPayment();
        var start = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var notice = workers.submit(recordNotice(id, WAIT_START.plusSeconds(10), start));
            var cancel = workers.submit(() -> {
                start.await(10, TimeUnit.SECONDS);
                transactions.executeWithoutResult(tx -> reservations.findForUpdate(id).orElseThrow()
                        .changeStatusByAdmin(ReservationStatus.CANCELED, WAIT_START.plusSeconds(10)));
                return null;
            });
            cancel.get(10, TimeUnit.SECONDS);
            Instant noticed = notice.get(10, TimeUnit.SECONDS);

            Reservation saved = reservations.findById(id).orElseThrow();
            assertThat(saved.getReservationStatus()).isEqualTo(ReservationStatus.CANCELED);
            // 안내가 먼저면 확정 기한이 남고, 취소가 먼저면 안내는 아무것도 바꾸지 않아 임시 기한이 남는다
            assertThat(saved.getPaymentDeadline()).isEqualTo(noticed == null ? PROVISIONAL : noticed);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void 안내_저장이_롤백되면_임시_기한으로_남고_다음_성공_시각으로_확정한다() {
        Long id = awaitingPayment();

        transactions.executeWithoutResult(tx -> {
            reservations.findForUpdate(id).orElseThrow().recordPaymentNotice(WAIT_START.plusSeconds(10));
            tx.setRollbackOnly();   // 같은 트랜잭션의 알림 저장이 실패한 경우
        });
        Reservation rolledBack = reservations.findById(id).orElseThrow();
        assertThat(rolledBack.getPaymentDeadline()).isEqualTo(PROVISIONAL);
        assertThat(rolledBack.paymentNoticeRecorded()).isFalse();

        Instant retried = WAIT_START.plusSeconds(70);
        Instant deadline = transactions.execute(tx ->
                reservations.findForUpdate(id).orElseThrow().recordPaymentNotice(retried).orElseThrow());
        assertThat(deadline).isEqualTo(retried.plusSeconds(86_400));
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(deadline);
    }

    @Test
    void 입금_기한_확정은_호출자_트랜잭션_밖에서_부르면_거부하고_안에서는_기한을_확정한다() {
        // 서비스는 서버 시계를 쓰므로 방금 입금 대기로 바꾼 예약으로 확인한다
        Instant waitStart = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Long id = awaitingPayment(waitStart);
        Instant provisional = waitStart.plus(Reservation.PAYMENT_WINDOW);

        assertThatThrownBy(() -> reservationService.recordPaymentNotice(id))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(provisional);

        Instant deadline = transactions.execute(tx -> reservationService.recordPaymentNotice(id).orElseThrow());
        assertThat(deadline).isAfter(provisional);
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(deadline);
        Optional<Instant> again = transactions.execute(tx -> reservationService.recordPaymentNotice(id));
        assertThat(again).contains(deadline);
        Optional<Instant> missing = transactions.execute(tx -> reservationService.recordPaymentNotice(-1L));
        assertThat(missing).isEmpty();
    }

    @Test
    void 같은_트랜잭션에서_먼저_읽어_둔_예약이어도_다른_트랜잭션이_확정한_기한을_덮어쓰지_않는다() throws Exception {
        Long id = awaitingPayment(Instant.now().truncatedTo(ChronoUnit.MICROS));
        CountDownLatch staleRead = new CountDownLatch(1);
        CountDownLatch otherCommitted = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<Instant> stale = pool.submit(() -> transactions.execute(tx -> {
                Reservation cached = reservations.findById(id).orElseThrow();
                assertThat(cached.paymentNoticeRecorded()).isFalse();
                staleRead.countDown();
                await(otherCommitted);
                return reservationService.recordPaymentNotice(id).orElseThrow();
            }));
            await(staleRead);
            Instant first = transactions.execute(tx -> reservationService.recordPaymentNotice(id).orElseThrow());
            otherCommitted.countDown();

            assertThat(stale.get(30, TimeUnit.SECONDS)).isEqualTo(first);
            assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(first);
        } finally {
            pool.shutdownNow();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(30, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void 읽기_전용_트랜잭션에서는_입금_기한_확정을_거부하고_기한을_바꾸지_않는다() {
        Long id = awaitingPayment(Instant.now().truncatedTo(ChronoUnit.MICROS));
        Instant provisional = reservations.findById(id).orElseThrow().getPaymentDeadline();
        TransactionTemplate readOnly = new TransactionTemplate(transactions.getTransactionManager());
        readOnly.setReadOnly(true);

        assertThatThrownBy(() -> readOnly.executeWithoutResult(tx -> reservationService.recordPaymentNotice(id)))
                .isInstanceOf(IllegalStateException.class);
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(provisional);
    }

    private Long awaitingPayment() {
        return awaitingPayment(WAIT_START);
    }

    private Long awaitingPayment(Instant waitStart) {
        Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, waitStart);
        return reservations.saveAndFlush(booking).getId();
    }

    private Callable<Instant> recordNotice(Long id, Instant noticedAt, CyclicBarrier start) {
        return () -> {
            start.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> reservations.findForUpdate(id).orElseThrow()
                    .recordPaymentNotice(noticedAt).orElse(null));
        };
    }
}
