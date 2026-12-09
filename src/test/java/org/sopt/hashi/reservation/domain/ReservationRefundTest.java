package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.test.util.ReflectionTestUtils;

/** 어드민 환불 완료 처리의 도메인 규칙 — 입금 안내 후 취소된 예약에 한 번만, 1원 이상 수수료 이하의 금액으로 기록한다. */
class ReservationRefundTest {

    private static final Instant NOW = Instant.parse("2026-12-08T03:00:00.123456789Z");

    @Test
    void 취소된_예약에_환불_금액과_처리_시각을_기록한다() {
        Reservation booking = canceled(1_000);

        booking.completeRefund(3_000, NOW);

        assertThat(booking.getRefundedAmount()).isEqualByComparingTo(BigDecimal.valueOf(3_000));
        // DB 컬럼(DATETIME(6)) 정밀도로 맞춘다
        assertThat(booking.getRefundedAt()).isEqualTo(Instant.parse("2026-12-08T03:00:00.123456Z"));
    }

    @Test
    void 수수료보다_적은_금액도_실제_환불_금액으로_기록한다() {
        Reservation booking = canceled(0);

        booking.completeRefund(1, NOW);

        assertThat(booking.getRefundedAmount()).isEqualByComparingTo(BigDecimal.ONE);
    }

    @Test
    void 환불_완료_처리_전에는_환불_기록이_없다() {
        Reservation booking = canceled(0);

        assertThat(booking.getRefundedAmount()).isNull();
        assertThat(booking.getRefundedAt()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = ReservationStatus.class, names = "CANCELED", mode = EnumSource.Mode.EXCLUDE)
    void 취소되지_않은_예약은_환불_완료_처리할_수_없다(ReservationStatus status) {
        Reservation booking = booking(0);
        ReflectionTestUtils.setField(booking, "reservationStatus", status);

        assertThatThrownBy(() -> booking.completeRefund(4_000, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.REFUND_NOT_ALLOWED));
        assertThat(booking.getRefundedAt()).isNull();
    }

    @Test
    void 이미_환불_완료_처리한_예약은_같은_금액으로도_다시_처리할_수_없고_처음_기록을_유지한다() {
        Reservation booking = canceled(0);
        booking.completeRefund(3_000, NOW);

        assertThatThrownBy(() -> booking.completeRefund(3_000, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.ALREADY_REFUNDED));
        assertThatThrownBy(() -> booking.completeRefund(4_000, NOW.plusSeconds(60)))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.ALREADY_REFUNDED));

        assertThat(booking.getRefundedAmount()).isEqualByComparingTo(BigDecimal.valueOf(3_000));
        assertThat(booking.getRefundedAt()).isEqualTo(Instant.parse("2026-12-08T03:00:00.123456Z"));
    }

    @ParameterizedTest
    @ValueSource(longs = {Long.MIN_VALUE, -1, 0, 3_001, 4_000, Long.MAX_VALUE})
    void 환불_금액이_1원_미만이거나_수수료보다_크면_기록하지_않는다(long refundedAmount) {
        Reservation booking = canceled(1_000);   // 수수료 3,000원

        assertThatThrownBy(() -> booking.completeRefund(refundedAmount, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.INVALID_REFUND_AMOUNT));
        assertThat(booking.getRefundedAmount()).isNull();
        assertThat(booking.getRefundedAt()).isNull();
    }

    @Test
    void 입금_안내가_나간_적_없이_취소된_예약은_환불_완료_처리할_수_없다() {
        Reservation booking = booking(0);
        booking.cancel();

        assertThatThrownBy(() -> booking.completeRefund(4_000, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.REFUND_NOT_ALLOWED));
        assertThat(booking.getRefundedAmount()).isNull();
        assertThat(booking.getRefundedAt()).isNull();
    }

    @Test
    void 포인트만으로_결제한_예약은_입금한_수수료가_없어_환불_완료_처리할_수_없다() {
        Reservation booking = canceled(Reservation.BASE_FEE);

        assertThatThrownBy(() -> booking.completeRefund(1, NOW))
                .isInstanceOfSatisfying(BusinessException.class, e ->
                        assertThat(e.getErrorCode()).isEqualTo(ReservationErrorCode.INVALID_REFUND_AMOUNT));
    }

    /** 입금 안내를 받은 뒤 취소된 예약. 포인트만으로 결제한 예약은 입금 안내 없이 취소된다. */
    private static Reservation canceled(long usedPoint) {
        Reservation booking = booking(usedPoint);
        if (usedPoint < Reservation.BASE_FEE) {
            booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, NOW.minusSeconds(3_600));
        }
        booking.cancel();
        return booking;
    }

    private static Reservation booking(long usedPoint) {
        return Reservation.anywhere(7L, "예약자", "긴자 미등록 식당", "도쿄도 주오구 긴자",
                LocalDateTime.of(2027, 1, 10, 18, 0), 2, 0, 0, null, usedPoint, Reservation.BASE_FEE - usedPoint);
    }
}
