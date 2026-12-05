package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.shared.error.BusinessException;

@ExtendWith(MockitoExtension.class)
class ReservationPaymentNoticeServiceTest {

    private static final Instant WAIT_START = Instant.parse("2026-12-05T01:00:00Z");
    private static final Instant NOTICED = WAIT_START.plusSeconds(300);

    @Mock
    private ReservationRepository reservationRepository;

    @Test
    void 잠근_예약에_최초_안내_시각으로_기한을_정한다() {
        Reservation booking = awaitingPayment();
        given(reservationRepository.findForUpdate(10L)).willReturn(Optional.of(booking));

        Optional<Instant> deadline = service().record(10L, NOTICED);

        assertThat(deadline).contains(NOTICED.plus(Reservation.PAYMENT_WINDOW));
        assertThat(booking.getPaymentDeadline()).isEqualTo(NOTICED.plus(Reservation.PAYMENT_WINDOW));
        assertThat(service().record(10L, NOTICED.plusSeconds(600))).isEqualTo(deadline);
    }

    @Test
    void 입금_대기가_아닌_예약은_기한_없이_empty를_돌려준다() {
        Reservation booking = awaitingPayment();
        booking.changeStatusByAdmin(ReservationStatus.CANCELED, NOTICED);
        given(reservationRepository.findForUpdate(10L)).willReturn(Optional.of(booking));

        assertThat(service().record(10L, NOTICED)).isEmpty();
        assertThat(booking.getPaymentDeadline()).isNull();
    }

    @Test
    void 없는_예약이면_NOT_FOUND() {
        given(reservationRepository.findForUpdate(10L)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service().record(10L, NOTICED))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
    }

    private ReservationPaymentNoticeService service() {
        return new ReservationPaymentNoticeService(reservationRepository);
    }

    private static Reservation awaitingPayment() {
        Reservation booking = Reservation.anywhere(7L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, WAIT_START);
        return booking;
    }
}
