package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.sopt.hashi.reservation.ReservationStatus.AWAITING_PAYMENT;
import static org.sopt.hashi.reservation.ReservationStatus.CONFIRMED;
import static org.sopt.hashi.reservation.ReservationStatus.CONTACTING;

import java.time.Instant;
import java.time.LocalDateTime;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.sopt.hashi.reservation.PaymentStatus;
import org.sopt.hashi.reservation.dto.ReservationDetailResponse;
import org.sopt.hashi.reservation.dto.ReservationResponse;
import org.sopt.hashi.shared.error.BusinessException;

class ReservationPaymentWindowTest {

    private static final Instant START = Instant.parse("2026-11-27T01:00:00Z");
    /** 입금 대기 전환 5분 뒤 알림함에 입금 안내가 저장된 시각. */
    private static final Instant NOTICED = START.plusSeconds(300);
    private static final Instant DEADLINE = NOTICED.plusSeconds(86_400);

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1, 86_400})
    void 안내_기한_전후_어느_때나_입금을_확인해_확정할_수_있다(long secondsFromDeadline) {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START.plusSeconds(600));
        assertThat(booking.recordPaymentNotice(NOTICED)).contains(DEADLINE);

        assertThat(booking.getPaymentStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(booking.refundableOnCancel()).isTrue();
        assertThat(ReservationResponse.of(booking, null, null, null).paymentWaitStartedAt()).isEqualTo(START);
        assertThat(ReservationDetailResponse.of(booking, null, null, null, null).paymentDeadline()).isEqualTo(DEADLINE);
        Instant confirmationTime = DEADLINE.plusSeconds(secondsFromDeadline);
        booking.changeStatusByAdmin(CONFIRMED, confirmationTime);
        booking.changeStatusByAdmin(CONFIRMED, confirmationTime.plusSeconds(1));
        assertThat(booking.getReservationStatus()).isEqualTo(CONFIRMED);
        assertThat(booking.getPaymentDeadline()).isEqualTo(DEADLINE);
        assertThat(booking.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    void 유상_예약은_대기를_생략하거나_기한을_되돌릴_수_없다() {
        Reservation booking = standard(0);
        assertThatThrownBy(() -> booking.changeStatusByAdmin(CONFIRMED, START))
                .isInstanceOf(BusinessException.class);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        assertThatThrownBy(() -> booking.changeStatusByAdmin(CONTACTING, DEADLINE))
                .isInstanceOf(BusinessException.class);
        booking.cancel();
        assertThatThrownBy(() -> booking.changeStatusByAdmin(CONFIRMED, DEADLINE))
                .isInstanceOf(BusinessException.class);
        assertThat(booking.getPaymentStatus()).isEqualTo(PaymentStatus.CANCELED);
    }

    @Test
    void 전액_포인트_예약은_입금_기한을_만들지_않고_관리자가_확정한다() {
        Reservation booking = standard(Reservation.BASE_FEE);
        assertThatThrownBy(() -> booking.changeStatusByAdmin(AWAITING_PAYMENT, START))
                .isInstanceOf(BusinessException.class);
        booking.changeStatusByAdmin(CONFIRMED, START);
        assertThat(booking.getPaymentDeadline()).isNull();
        assertThat(booking.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
    }

    @Test
    void 입금_대기로_바꿔도_안내가_성공하기_전에는_기한이_없다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

        assertThat(booking.getPaymentWaitStartedAt()).isEqualTo(START);
        assertThat(booking.getPaymentDeadline()).isNull();
        assertThat(ReservationDetailResponse.of(booking, null, null, null, null).paymentDeadline()).isNull();
    }

    @Test
    void 기한은_최초_안내_저장_시각부터_24시간이고_재시도로_늘어나지_않는다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

        assertThat(booking.recordPaymentNotice(NOTICED)).contains(DEADLINE);
        // 재제출·재발송·기한 임박 안내가 다시 불러도 처음 기한을 돌려준다
        assertThat(booking.recordPaymentNotice(NOTICED.plusSeconds(3_600))).contains(DEADLINE);
        assertThat(booking.recordPaymentNotice(DEADLINE.plusSeconds(1))).contains(DEADLINE);
        assertThat(booking.getPaymentDeadline()).isEqualTo(DEADLINE);
        assertThat(booking.getPaymentWaitStartedAt()).isEqualTo(START);
    }

    @Test
    void 안내_시각은_마이크로초로_자르고_입금_대기_전환보다_앞설_수_없다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

        assertThat(booking.recordPaymentNotice(START.minusSeconds(5)))
                .contains(START.plusSeconds(86_400));

        Reservation same = standard(2000);
        same.changeStatusByAdmin(AWAITING_PAYMENT, START);
        assertThat(same.recordPaymentNotice(START)).contains(START.plusSeconds(86_400));

        Reservation precise = standard(2000);
        precise.changeStatusByAdmin(AWAITING_PAYMENT, START);
        assertThat(precise.recordPaymentNotice(NOTICED.plusNanos(123_456_789)))
                .contains(DEADLINE.plusNanos(123_456_000));
    }

    @Test
    void 입금_대기가_아니면_기한을_만들지_않는다() {
        Reservation requested = standard(2000);
        assertThat(requested.recordPaymentNotice(NOTICED)).isEmpty();
        assertThat(requested.getPaymentDeadline()).isNull();

        Reservation canceled = standard(2000);
        canceled.changeStatusByAdmin(AWAITING_PAYMENT, START);
        canceled.cancel();
        assertThat(canceled.recordPaymentNotice(NOTICED)).isEmpty();
        assertThat(canceled.getPaymentDeadline()).isNull();

        Reservation confirmed = standard(2000);
        confirmed.changeStatusByAdmin(AWAITING_PAYMENT, START);
        confirmed.changeStatusByAdmin(CONFIRMED, START.plusSeconds(60));
        assertThat(confirmed.recordPaymentNotice(NOTICED)).isEmpty();
        assertThat(confirmed.getPaymentDeadline()).isNull();

        Reservation free = standard(Reservation.BASE_FEE);
        free.changeStatusByAdmin(CONFIRMED, START);
        assertThat(free.recordPaymentNotice(NOTICED)).isEmpty();
        assertThat(free.getPaymentDeadline()).isNull();
    }

    @Test
    void 확정_뒤_늦게_온_안내도_이미_정한_기한을_바꾸지_않는다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        booking.recordPaymentNotice(NOTICED);
        booking.changeStatusByAdmin(CONFIRMED, DEADLINE);

        assertThat(booking.recordPaymentNotice(DEADLINE.plusSeconds(60))).isEmpty();
        assertThat(booking.getPaymentDeadline()).isEqualTo(DEADLINE);
    }

    @Test
    void 안내_시각이_없으면_거부한다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        assertThatThrownBy(() -> booking.recordPaymentNotice(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private Reservation standard(long points) {
        return Reservation.standard(1L, "예약자", 2L, LocalDateTime.of(2027, 1, 1, 12, 0),
                1, 0, 0, null, points, Reservation.BASE_FEE - points);
    }
}
