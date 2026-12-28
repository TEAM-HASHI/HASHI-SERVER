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
import org.springframework.test.util.ReflectionTestUtils;

class ReservationPaymentWindowTest {

    private static final Instant START = Instant.parse("2026-11-27T01:00:00Z");
    private static final Instant DEADLINE = START.plusSeconds(86_400);

    @ParameterizedTest
    @ValueSource(longs = {-1, 0, 1, 86_400})
    void 안내_기한_전후_어느_때나_입금을_확인해_확정할_수_있다(long secondsFromDeadline) {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START.plusSeconds(600));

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
    void 입금_대기로_바꾸면_안내_전까지는_전환_시각부터_24시간인_임시_기한을_둔다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

        assertThat(booking.getPaymentDeadline()).isEqualTo(DEADLINE);
        assertThat(booking.paymentNoticeRecorded()).isFalse();
    }

    @Test
    void 최초_안내_저장_시각부터_24시간으로_확정하고_재시도로_늘어나지_않는다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        Instant noticed = START.plusSeconds(300);
        Instant confirmed = noticed.plusSeconds(86_400);

        assertThat(booking.recordPaymentNotice(noticed)).contains(confirmed);
        assertThat(booking.paymentNoticeRecorded()).isTrue();
        // 재제출·재발송·기한 임박 안내가 다시 불러도 처음 확정한 기한을 돌려준다
        assertThat(booking.recordPaymentNotice(noticed.plusSeconds(3_600))).contains(confirmed);
        assertThat(booking.recordPaymentNotice(confirmed.plusSeconds(1))).contains(confirmed);
        assertThat(booking.getPaymentDeadline()).isEqualTo(confirmed);
        assertThat(booking.getPaymentWaitStartedAt()).isEqualTo(START);
    }

    @Test
    void 안내_시각이_전환_시각과_같거나_앞서도_전환_직후로_맞춰_확정한다() {
        Instant earliest = START.plusNanos(1_000).plusSeconds(86_400);
        for (Instant noticed : new Instant[] {START, START.minusSeconds(5)}) {
            Reservation booking = standard(2000);
            booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

            assertThat(booking.recordPaymentNotice(noticed)).contains(earliest);
            assertThat(booking.paymentNoticeRecorded()).isTrue();
            assertThat(booking.recordPaymentNotice(START.plusSeconds(60))).contains(earliest);
        }
    }

    @Test
    void 안내_시각은_마이크로초로_자른다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);

        assertThat(booking.recordPaymentNotice(START.plusSeconds(300).plusNanos(123_456_789)))
                .contains(START.plusSeconds(300 + 86_400).plusNanos(123_456_000));
    }

    @Test
    void 입금_대기가_아니면_기한을_바꾸지_않는다() {
        Reservation requested = standard(2000);
        assertThat(requested.recordPaymentNotice(START)).isEmpty();
        assertThat(requested.getPaymentDeadline()).isNull();

        Reservation canceled = standard(2000);
        canceled.changeStatusByAdmin(AWAITING_PAYMENT, START);
        canceled.cancel();
        assertThat(canceled.recordPaymentNotice(START.plusSeconds(300))).isEmpty();
        assertThat(canceled.getPaymentDeadline()).isEqualTo(DEADLINE);

        Reservation confirmed = standard(2000);
        confirmed.changeStatusByAdmin(AWAITING_PAYMENT, START);
        confirmed.changeStatusByAdmin(CONFIRMED, START.plusSeconds(60));
        assertThat(confirmed.recordPaymentNotice(START.plusSeconds(300))).isEmpty();
        assertThat(confirmed.getPaymentDeadline()).isEqualTo(DEADLINE);

        Reservation free = standard(Reservation.BASE_FEE);
        free.changeStatusByAdmin(CONFIRMED, START);
        assertThat(free.recordPaymentNotice(START)).isEmpty();
        assertThat(free.getPaymentDeadline()).isNull();
    }

    @Test
    void 안내_시각이_없으면_거부한다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        assertThatThrownBy(() -> booking.recordPaymentNotice(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(longs = {600, 75_600, 75_601, 82_800, 86_400, 108_000})
    void 안내가_늦게_성공해도_최초_성공_시각부터_24시간으로_확정한다(long secondsAfterStart) {
        // 10분, 21시간(경계)과 그 직후, 23시간, 임시 기한 정각, 임시 기한이 지난 뒤(30시간)
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        Instant noticed = START.plusSeconds(secondsAfterStart);
        Instant confirmed = noticed.plusSeconds(86_400);

        assertThat(booking.recordPaymentNotice(noticed)).contains(confirmed);
        assertThat(booking.paymentNoticeRecorded()).isTrue();
        // 중복 전달·재시도·기한 임박 안내가 다시 불러도 바뀌지 않는다
        assertThat(booking.recordPaymentNotice(noticed.plusSeconds(3_600))).contains(confirmed);
        assertThat(booking.getPaymentDeadline()).isEqualTo(confirmed);
    }

    @Test
    void 확정_기한이_지난_뒤에도_관리자가_입금을_확인해_확정할_수_있다() {
        Reservation booking = standard(2000);
        booking.changeStatusByAdmin(AWAITING_PAYMENT, START);
        Instant confirmed = booking.recordPaymentNotice(START.plusSeconds(600)).orElseThrow();

        booking.changeStatusByAdmin(CONFIRMED, confirmed.plusSeconds(7_200));

        assertThat(booking.getReservationStatus()).isEqualTo(CONFIRMED);
        assertThat(booking.getPaymentStatus()).isEqualTo(PaymentStatus.PAID);
        assertThat(booking.getPaymentDeadline()).isEqualTo(confirmed);
        // 정정으로 연락 중으로 되돌려도 입금 대기를 다시 시작해 확정 기한을 덮어쓸 수 없다
        booking.changeStatusByAdmin(CONTACTING, confirmed.plusSeconds(7_300));
        assertThatThrownBy(() -> booking.changeStatusByAdmin(AWAITING_PAYMENT, confirmed.plusSeconds(7_400)))
                .isInstanceOf(BusinessException.class);
        assertThat(booking.getPaymentDeadline()).isEqualTo(confirmed);
    }

    @Test
    void 전환_시각이_없는_비정상_행은_예외_없이_그대로_둔다() {
        Reservation broken = standard(2000);
        broken.changeStatusByAdmin(AWAITING_PAYMENT, START);
        ReflectionTestUtils.setField(broken, "paymentWaitStartedAt", null);

        assertThat(broken.recordPaymentNotice(START.plusSeconds(300))).contains(DEADLINE);
        assertThat(broken.getPaymentDeadline()).isEqualTo(DEADLINE);
    }

    private Reservation standard(long points) {
        return Reservation.standard(1L, "예약자", 2L, LocalDateTime.of(2027, 1, 1, 12, 0),
                1, 0, 0, null, points, Reservation.BASE_FEE - points);
    }
}
