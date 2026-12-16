package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentActorProvider;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.point.PointPort;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.domain.Reservation;
import org.sopt.hashi.reservation.domain.ReservationRebookEntryRepository;
import org.sopt.hashi.reservation.domain.ReservationRepository;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.UserPort;
import org.springframework.context.ApplicationEventPublisher;

class ReservationPaymentNoticeTest {

    private static final Instant WAIT_START = Instant.parse("2026-12-05T01:00:00Z");
    private static final Instant NOTICED = WAIT_START.plusSeconds(300);

    private final ReservationRepository reservationRepository = mock(ReservationRepository.class);

    @Test
    void 잠근_예약을_서버_시계의_안내_시각으로_확정하고_다시_불러도_늘리지_않는다() {
        Reservation booking = awaitingPayment();
        given(reservationRepository.findForUpdateRefreshed(10L)).willReturn(Optional.of(booking));

        Optional<Instant> deadline = serviceAt(NOTICED).recordPaymentNotice(10L);

        assertThat(deadline).contains(NOTICED.plus(Reservation.PAYMENT_WINDOW));
        assertThat(booking.paymentNoticeRecorded()).isTrue();
        assertThat(serviceAt(NOTICED.plusSeconds(3_600)).recordPaymentNotice(10L)).isEqualTo(deadline);
    }

    @Test
    void 입금_대기가_아닌_예약은_기한을_바꾸지_않고_empty를_돌려준다() {
        Reservation booking = awaitingPayment();
        booking.changeStatusByAdmin(ReservationStatus.CANCELED, NOTICED);
        given(reservationRepository.findForUpdateRefreshed(10L)).willReturn(Optional.of(booking));

        assertThat(serviceAt(NOTICED).recordPaymentNotice(10L)).isEmpty();
        assertThat(booking.getPaymentDeadline()).isEqualTo(WAIT_START.plus(Reservation.PAYMENT_WINDOW));
    }

    @Test
    void 없는_예약은_호출자_트랜잭션을_깨지_않도록_예외_대신_empty를_돌려준다() {
        given(reservationRepository.findForUpdateRefreshed(10L)).willReturn(Optional.empty());

        assertThat(serviceAt(NOTICED).recordPaymentNotice(10L)).isEmpty();
    }

    private ReservationService serviceAt(Instant now) {
        return new ReservationService(reservationRepository, mock(ReservationRebookEntryRepository.class),
                mock(RestaurantPort.class), mock(MediaPort.class),
                mock(PointPort.class), mock(UserPort.class), mock(CurrentUserProvider.class),
                mock(CurrentActorProvider.class), mock(ApplicationEventPublisher.class),
                Clock.fixed(now, ZoneId.of("Asia/Tokyo")),
                new DepositAccountProperties(null, null, null), java.util.Optional.empty());
    }

    private static Reservation awaitingPayment() {
        Reservation booking = Reservation.anywhere(7L, "예약자", "식당", "도쿄",
                LocalDateTime.of(2027, 1, 1, 18, 0), 2, 0, 0, null, 0, Reservation.BASE_FEE);
        booking.changeStatusByAdmin(ReservationStatus.AWAITING_PAYMENT, WAIT_START);
        return booking;
    }
}
