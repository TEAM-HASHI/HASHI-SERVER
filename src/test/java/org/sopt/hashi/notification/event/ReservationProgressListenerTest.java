package org.sopt.hashi.notification.event;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.domain.NotificationType;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.sopt.hashi.reservation.ReservationProgressEvent.Step;

class ReservationProgressListenerTest {

    private static final long USER_ID = 7L;
    private static final long RESERVATION_ID = 12L;
    private static final String RESTAURANT = "하시 스시";
    private static final LocalDateTime VISIT_AT = LocalDateTime.of(2026, 11, 12, 20, 0);
    /** 한국 시각 12월 3일 오후 2시. */
    private static final Instant DEADLINE = Instant.parse("2026-12-03T05:00:00Z");

    private final NotificationService notificationService = mock(NotificationService.class);
    private final ReservationProgressListener listener = new ReservationProgressListener(notificationService);

    @Test
    void 진행_단계마다_그_단계의_알림을_예약자에게_보낸다() {
        assertThat(sentFor(Step.REQUESTED)).containsExactly(NotificationContent.reservationRequested(RESERVATION_ID));
        assertThat(sentFor(Step.REREQUESTED)).containsExactly(
                NotificationContent.reservationRerequested(RESERVATION_ID, RESTAURANT, VISIT_AT));
        assertThat(sentFor(Step.CONTACTING)).containsExactly(
                NotificationContent.reservationContacting(RESERVATION_ID, RESTAURANT));
        assertThat(sentFor(Step.CONFIRMED)).containsExactly(
                NotificationContent.reservationConfirmed(RESERVATION_ID, RESTAURANT, VISIT_AT));
        assertThat(sentFor(Step.FAILED)).containsExactly(NotificationContent.reservationUnavailable(RESERVATION_ID));
        assertThat(sentFor(Step.ALTERNATIVE_FAILED)).containsExactly(
                NotificationContent.alternativeReservationFailed(RESERVATION_ID, RESTAURANT));
        assertThat(sentFor(Step.CANCELED_BY_USER)).containsExactly(
                NotificationContent.reservationCanceledByUser(RESERVATION_ID));
        assertThat(sentFor(Step.CANCELED_BY_RESTAURANT)).containsExactly(
                NotificationContent.reservationCanceledByRestaurant(RESERVATION_ID));
        assertThat(sentFor(Step.PAYMENT_EXPIRED)).containsExactly(
                NotificationContent.reservationPaymentExpired(RESERVATION_ID));
    }

    @Test
    void 입금_안내_단계는_이벤트의_임시_기한으로_보내지_않고_기한을_확정하며_보내는_경로로_넘긴다() {
        listener.on(event(Step.PAYMENT_REQUESTED, RESTAURANT, 0L));

        verify(notificationService).sendPaymentRequested(USER_ID, RESERVATION_ID, RESTAURANT);
        verify(notificationService, never()).send(any(), any());
    }

    @Test
    void 입금_안내_이벤트에_기한이_실리지_않아도_기한을_확정하며_보내는_경로로_넘긴다() {
        listener.on(new ReservationProgressEvent(RESERVATION_ID, USER_ID, Step.PAYMENT_REQUESTED, RESTAURANT,
                VISIT_AT, null, 0L));

        verify(notificationService).sendPaymentRequested(USER_ID, RESERVATION_ID, RESTAURANT);
    }

    @Test
    void 식당명이_없는_입금_안내_이벤트는_기한을_확정하지_않고_끝낸다() {
        assertThatCode(() -> listener.on(event(Step.PAYMENT_REQUESTED, " ", 0L))).doesNotThrowAnyException();

        verifyNoInteractions(notificationService);
    }

    @ParameterizedTest
    @EnumSource(value = Step.class, names = {"FAILED", "ALTERNATIVE_FAILED", "CANCELED_BY_USER", "CANCELED_BY_RESTAURANT", "PAYMENT_EXPIRED"})
    void 포인트를_되돌린_사건은_그_단계의_알림_뒤에_포인트_반환_알림을_함께_보낸다(Step step) {
        listener.on(event(step, RESTAURANT, 1_500L));

        List<NotificationContent> sent = sent();
        assertThat(sent).hasSize(2);
        assertThat(sent.get(1)).isEqualTo(NotificationContent.refundCompleted(RESERVATION_ID, 0L, 1_500L));
        assertThat(sent.get(1).type()).isEqualTo(NotificationType.REFUND_COMPLETED);
        assertThat(sent.get(1).title()).isEqualTo("사용한 포인트가 반환됐어요");
    }

    @Test
    void 환불_완료_단계는_이벤트에_실린_환불_금액으로_환불_완료_알림만_보낸다() {
        listener.on(new ReservationProgressEvent(RESERVATION_ID, USER_ID, Step.REFUND_COMPLETED, RESTAURANT,
                VISIT_AT, DEADLINE, 0L, 3_500L));

        List<NotificationContent> sent = sent();
        assertThat(sent).containsExactly(NotificationContent.refundCompleted(RESERVATION_ID, 3_500L, 0L));
        assertThat(sent.getFirst().type()).isEqualTo(NotificationType.REFUND_COMPLETED);
        assertThat(sent.getFirst().title()).isEqualTo("예약 수수료 3,500원이 환불됐어요");
        assertThat(sent.getFirst().body()).isEqualTo("입금하신 계좌로 보내드렸어요.");
        assertThat(sent.getFirst().targetId()).isEqualTo(RESERVATION_ID);
    }

    @Test
    void 환불_금액이_없는_환불_완료_이벤트는_보내지_않고_예외도_올리지_않는다() {
        assertThatCode(() -> listener.on(event(Step.REFUND_COMPLETED, RESTAURANT, 0L))).doesNotThrowAnyException();

        verifyNoInteractions(notificationService);
    }

    @Test
    void 알림을_만들_수_없는_이벤트는_보내지_않고_예외도_올리지_않아_재제출되지_않는다() {
        assertThatCode(() -> listener.on(event(Step.CONTACTING, " ", 0L))).doesNotThrowAnyException();

        verifyNoInteractions(notificationService);
    }

    private List<NotificationContent> sentFor(Step step) {
        NotificationService service = mock(NotificationService.class);
        new ReservationProgressListener(service).on(event(step, RESTAURANT, 0L));
        ArgumentCaptor<NotificationContent> contents = ArgumentCaptor.forClass(NotificationContent.class);
        verify(service, atLeast(0)).send(eq(USER_ID), contents.capture());
        return contents.getAllValues();
    }

    private List<NotificationContent> sent() {
        ArgumentCaptor<NotificationContent> contents = ArgumentCaptor.forClass(NotificationContent.class);
        verify(notificationService, atLeast(0)).send(eq(USER_ID), contents.capture());
        return contents.getAllValues();
    }

    private static ReservationProgressEvent event(Step step, String restaurantName, long returnedPoint) {
        return new ReservationProgressEvent(RESERVATION_ID, USER_ID, step, restaurantName, VISIT_AT, DEADLINE,
                returnedPoint);
    }
}
