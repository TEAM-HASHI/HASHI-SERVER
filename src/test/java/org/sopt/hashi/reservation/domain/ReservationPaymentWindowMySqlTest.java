package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.ReservationStatus;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@TestPropertySource(properties = "spring.jpa.hibernate.ddl-auto=validate")
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ReservationPaymentWindowMySqlTest {

    @Container
    @ServiceConnection
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4");

    @Autowired ReservationRepository reservations;
    @Autowired TransactionTemplate transactions;
    @Autowired JdbcTemplate jdbc;

    @Test
    void 입금_시각은_DB_세션_시간대와_무관하게_UTC로_저장하고_조회한다() {
        Instant start = Instant.parse("2041-05-01T23:59:58.123456Z");
        Long id = transactions.execute(tx -> {
            String previousZone = jdbc.queryForObject("select @@session.time_zone", String.class);
            try {
                jdbc.execute("set time_zone = '+09:00'");
                Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                        LocalDateTime.of(2041, 5, 2, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
                booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, start);
                reservations.saveAndFlush(booking);
                assertThat(jdbc.queryForObject("""
                        select concat(payment_wait_started_at, '/', payment_deadline)
                        from reservation where id = ?
                        """, String.class, booking.getId()))
                        .isEqualTo("2041-05-01 23:59:58.123456/2041-05-02 23:59:58.123456");
                return booking.getId();
            } finally {
                jdbc.update("set time_zone = ?", previousZone);
            }
        });
        Reservation reloaded = reservations.findById(id).orElseThrow();
        assertThat(reloaded.getPaymentWaitStartedAt()).isEqualTo(start);
        assertThat(reloaded.getPaymentDeadline()).isEqualTo(start.plusSeconds(86_400));
    }

    @Test
    void 환불_금액과_처리_시각을_저장하고_처리_시각은_DB_세션_시간대와_무관하게_UTC로_조회한다() {
        Instant refundedAt = Instant.parse("2041-05-01T23:59:58.123456Z");
        Long id = transactions.execute(tx -> {
            String previousZone = jdbc.queryForObject("select @@session.time_zone", String.class);
            try {
                jdbc.execute("set time_zone = '+09:00'");
                Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                        LocalDateTime.of(2041, 5, 2, 18, 0), 2, 0, 0, null, 1_000, Reservation.BASE_FEE - 1_000);
                booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, refundedAt.minusSeconds(86_400));
                booking.cancel();
                reservations.saveAndFlush(booking);
                assertThat(jdbc.queryForObject("""
                        select concat(ifnull(refunded_amount, 'null'), '/', ifnull(refunded_at, 'null'))
                        from reservation where id = ?
                        """, String.class, booking.getId())).isEqualTo("null/null");
                booking.completeRefund(2_500, refundedAt);
                reservations.saveAndFlush(booking);
                assertThat(jdbc.queryForObject("""
                        select concat(refunded_amount, '/', refunded_at) from reservation where id = ?
                        """, String.class, booking.getId())).isEqualTo("2500.00/2041-05-01 23:59:58.123456");
                return booking.getId();
            } finally {
                jdbc.update("set time_zone = ?", previousZone);
            }
        });
        Reservation reloaded = reservations.findById(id).orElseThrow();
        assertThat(reloaded.getRefundedAmount()).isEqualByComparingTo("2500");
        assertThat(reloaded.getRefundedAt()).isEqualTo(refundedAt);
    }

    @Test
    void 동시에_입금대기를_요청해도_양쪽이_같은_마감을_받는다() throws Exception {
        Long id = reservations.saveAndFlush(Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE)).getId();
        var start = new CyclicBarrier(2);
        Instant now = Instant.parse("2026-11-27T01:00:00.123456Z");
        var workers = Executors.newFixedThreadPool(2);
        try {
            var first = workers.submit(startPaymentWait(id, now, start));
            var second = workers.submit(startPaymentWait(id, now.plusSeconds(30), start));
            Instant deadline = first.get(10, TimeUnit.SECONDS);
            assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo(deadline);
            Reservation saved = reservations.findById(id).orElseThrow();
            assertThat(saved.getPaymentDeadline()).isEqualTo(deadline);
            assertThat(saved.getPaymentWaitStartedAt().plusSeconds(86_400)).isEqualTo(deadline);
        } finally {
            workers.shutdownNow();
        }
    }

    @Test
    void 안내_기한이_지난_어디든_예약도_입금_확인_후_확정된다() {
        Instant start = Instant.parse("2026-11-25T01:00:00Z");
        Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, start);
        Long id = reservations.saveAndFlush(booking).getId();

        transactions.executeWithoutResult(tx -> {
            Reservation waiting = reservations.findForUpdate(id).orElseThrow();
            assertThat(waiting.getReservationStatus()).isEqualTo(ReservationStatus.AWAITING_PAYMENT);
            waiting.changeStatusByAdmin(ReservationStatus.CONFIRMED, waiting.getPaymentDeadline().plusSeconds(3_600));
        });

        Reservation confirmed = reservations.findById(id).orElseThrow();
        assertThat(confirmed.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(confirmed.getPaymentDeadline()).isEqualTo(start.plusSeconds(86_400));
    }

    @Test
    void 입금_기한_범위_조회는_해당_상태의_예약만_시작_제외_끝_포함으로_찾는다() {
        Instant start = Instant.parse("2045-03-01T00:00:00Z");
        Instant deadline = start.plusSeconds(86_400);
        Long waiting = reservations.saveAndFlush(awaitingPayment(start)).getId();
        Reservation paid = awaitingPayment(start);
        paid.changeStatusByAdmin(ReservationStatus.CONFIRMED, start.plusSeconds(60));
        reservations.saveAndFlush(paid);

        assertThat(reservations.findByStatusAndPaymentDeadline(
                ReservationStatus.AWAITING_PAYMENT, deadline.minusSeconds(1), deadline))
                .extracting(Reservation::getId).containsExactly(waiting);
        assertThat(reservations.findByStatusAndPaymentDeadline(
                ReservationStatus.AWAITING_PAYMENT, deadline, deadline.plusSeconds(60))).isEmpty();
        assertThat(reservations.findByStatusAndPaymentDeadline(
                ReservationStatus.AWAITING_PAYMENT, deadline.minusSeconds(60), deadline.minusSeconds(1))).isEmpty();
    }

    @Test
    void 방문_일시_범위_조회는_해당_상태의_예약만_시작_포함_끝_제외로_찾는다() {
        LocalDateTime day = LocalDateTime.of(2046, 4, 10, 0, 0);
        Long atStart = reservations.saveAndFlush(confirmed(day)).getId();
        Long lastMinute = reservations.saveAndFlush(confirmed(day.plusDays(1).minusMinutes(1))).getId();
        reservations.saveAndFlush(confirmed(day.plusDays(1)));
        reservations.saveAndFlush(Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                day.plusHours(12), 2, 0, 0, null, 0, Reservation.BASE_FEE));

        assertThat(reservations.findByStatusAndReservedAt(ReservationStatus.CONFIRMED, day, day.plusDays(1)))
                .extracting(Reservation::getId).containsExactly(atStart, lastMinute);
    }

    @Test
    void 대안_식당_출처_조회는_그_회원이_기간_안에_실패한_예약_중_그_식당을_제시한_최근_예약을_찾는다() {
        Instant failedAt = Instant.parse("2047-05-01T03:00:00Z");
        Long newer = failedWithAlternatives(9_001L, List.of(77L), failedAt.plusSeconds(3600));
        Long older = failedWithAlternatives(9_001L, List.of(77L, 78L), failedAt);
        failedWithAlternatives(9_002L, List.of(77L), failedAt.plusSeconds(7200));
        // 수정 시각이 실패 시각보다 늦게 바뀌어도(대안 재등록·탈퇴 익명화 등) 실패 시각으로만 판정한다
        jdbc.update("update reservation set updated_at = ? where id = ?", LocalDateTime.of(2047, 5, 9, 0, 0), older);

        assertThat(reservations.findAlternativeSourceIds(9_001L, 77L, failedAt.minusNanos(1000), PageRequest.of(0, 1)))
                .containsExactly(newer);
        assertThat(reservations.findAlternativeSourceIds(9_001L, 78L, failedAt.minusNanos(1000), PageRequest.of(0, 1)))
                .containsExactly(older);
        // 경계: 기준 시각과 같은 실패 시각은 만료(대안 화면의 정각 = 만료와 같은 규칙)
        assertThat(reservations.findAlternativeSourceIds(9_001L, 78L, failedAt, PageRequest.of(0, 1)))
                .isEmpty();
        assertThat(reservations.findAlternativeSourceIds(9_001L, 79L, failedAt.minusSeconds(1), PageRequest.of(0, 1)))
                .isEmpty();
    }

    @Test
    void 대안_식당_출처는_새_예약에_저장되고_다시_읽힌다() {
        Long source = failedWithAlternatives(9_003L, List.of(77L), Instant.parse("2047-05-02T03:00:00Z"));
        Reservation booking = Reservation.anywhere(9_003L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2047, 6, 2, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.linkAlternativeSource(source);

        Long id = reservations.saveAndFlush(booking).getId();

        assertThat(reservations.findById(id).orElseThrow().getAlternativeSourceReservationId()).isEqualTo(source);
    }

    private Long failedWithAlternatives(Long userId, List<Long> restaurantIds, Instant failedAt) {
        Reservation booking = Reservation.anywhere(userId, "예약자", "식당", "도쿄",
                LocalDateTime.of(2047, 6, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.FAILED, failedAt);
        booking.replaceAlternatives(restaurantIds);
        return reservations.saveAndFlush(booking).getId();
    }

    private Reservation awaitingPayment(Instant start) {
        Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2045, 4, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, start);
        return booking;
    }

    private Reservation confirmed(LocalDateTime reservedAt) {
        Instant start = Instant.parse("2046-03-01T00:00:00Z");
        Reservation booking = Reservation.anywhere(1L, "예약자", "식당", "도쿄",
                reservedAt, 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, start);
        booking.changeStatusByAdmin(ReservationStatus.CONFIRMED, start.plusSeconds(60));
        return booking;
    }

    private Callable<Instant> startPaymentWait(Long id, Instant now, CyclicBarrier start) {
        return () -> {
            start.await(10, TimeUnit.SECONDS);
            return transactions.execute(tx -> {
                Reservation booking = reservations.findForUpdate(id).orElseThrow();
                booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, now);
                return booking.getPaymentDeadline();
            });
        };
    }
}
