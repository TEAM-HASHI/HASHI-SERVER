package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.config.TimeConfig;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** 입금 안내 성공 시각으로 정하는 입금 기한이 동시 요청과 롤백에서도 한 값으로 남는지 실제 MySQL 잠금으로 확인한다. */
@Testcontainers
@DataJpaTest
@Import({ReservationPaymentNoticeService.class, TimeConfig.class})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReservationPaymentNoticeMySqlTest {

    private static final Instant WAIT_START = Instant.parse("2026-11-27T01:00:00.123456Z");

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Autowired ReservationRepository reservations;
    @Autowired TransactionTemplate transactions;
    @Autowired ReservationPaymentNoticeService paymentNotices;

    @Test
    void 입금_대기로_저장해도_안내_전에는_기한이_비어_있다() {
        Long id = awaitingPayment();

        Reservation saved = reservations.findById(id).orElseThrow();
        assertThat(saved.getPaymentWaitStartedAt()).isEqualTo(WAIT_START);
        assertThat(saved.getPaymentDeadline()).isNull();
    }

    @Test
    void 안내가_동시에_기록돼도_양쪽이_처음_정한_같은_기한을_받는다() throws Exception {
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
            // 안내가 먼저면 그 기한이 남고, 취소가 먼저면 안내는 기한을 만들지 않는다
            assertThat(saved.getPaymentDeadline()).isEqualTo(noticed);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void 안내_저장이_롤백되면_기한도_남지_않고_다음_성공_시각으로_정한다() {
        Long id = awaitingPayment();

        transactions.executeWithoutResult(tx -> {
            reservations.findForUpdate(id).orElseThrow().recordPaymentNotice(WAIT_START.plusSeconds(10));
            tx.setRollbackOnly();   // 같은 트랜잭션의 알림 저장이 실패한 경우
        });
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isNull();

        Instant retried = WAIT_START.plusSeconds(70);
        Instant deadline = transactions.execute(tx ->
                reservations.findForUpdate(id).orElseThrow().recordPaymentNotice(retried).orElseThrow());
        assertThat(deadline).isEqualTo(retried.plusSeconds(86_400));
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(deadline);
    }

    @Test
    void 입금_안내_서비스는_호출자_트랜잭션_밖에서_부르면_거부하고_안에서는_기한을_정한다() {
        Long id = awaitingPayment();

        assertThatThrownBy(() -> paymentNotices.record(id)).isInstanceOf(IllegalTransactionStateException.class);
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isNull();

        Instant deadline = transactions.execute(tx -> paymentNotices.record(id).orElseThrow());
        assertThat(reservations.findById(id).orElseThrow().getPaymentDeadline()).isEqualTo(deadline);
        Optional<Instant> again = transactions.execute(tx -> paymentNotices.record(id));
        assertThat(again).contains(deadline);
        Optional<Instant> missing = transactions.execute(tx -> paymentNotices.record(-1L));
        assertThat(missing).isEmpty();
    }

    private Long awaitingPayment() {
        Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, WAIT_START);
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
