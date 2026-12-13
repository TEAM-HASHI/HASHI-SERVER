package org.sopt.hashi.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.domain.NotificationRepository;
import org.sopt.hashi.notification.domain.NotificationType;
import org.sopt.hashi.reservation.ReservationPort;
import org.sopt.hashi.user.UserPort;
import org.springframework.context.ApplicationEventPublisher;

/** 입금 안내 저장이 입금 기한 확정 계약(호출 순서, 호출하지 않는 경우, 저장 실패 처리)을 지키는지 확인한다(#363). */
class NotificationServicePaymentNoticeTest {

    private static final long USER_ID = 7L;
    private static final long RESERVATION_ID = 12L;
    private static final String KEY = NotificationContent.paymentRequestedKey(RESERVATION_ID);
    private static final Instant DEADLINE = Instant.parse("2026-12-03T05:05:00Z");

    private final NotificationRepository notifications = mock(NotificationRepository.class);
    private final UserPort users = mock(UserPort.class);
    private final ReservationPort reservations = mock(ReservationPort.class);
    private final NotificationService service = new NotificationService(notifications,
            mock(CurrentUserProvider.class), users, reservations, mock(ApplicationEventPublisher.class),
            Clock.system(ZoneId.of("Asia/Tokyo")));

    @Test
    void 회원_행을_잠그고_기한을_확정한_뒤_확정한_기한으로_입금_안내를_저장한다() {
        given(users.lockActiveUser(USER_ID)).willReturn(true);
        given(notifications.findByUserIdAndDedupKey(USER_ID, KEY))
                .willReturn(Optional.empty(), Optional.of(mock(Notification.class)));
        given(reservations.recordPaymentNotice(RESERVATION_ID)).willReturn(Optional.of(DEADLINE));
        given(notifications.insertIfAbsent(any(), any(), any(), any(), any(), any(), any())).willReturn(1);

        assertThat(service.sendPaymentRequested(USER_ID, RESERVATION_ID, "하시 스시")).isTrue();

        InOrder order = inOrder(users, reservations, notifications);
        order.verify(users).lockActiveUser(USER_ID);
        order.verify(reservations).recordPaymentNotice(RESERVATION_ID);
        order.verify(notifications).insertIfAbsent(eq(USER_ID), eq(NotificationType.PAYMENT_REQUESTED.name()),
                any(), eq("[하시 스시] 12월 3일 오후 2시 5분까지 입금해 주세요."), eq(RESERVATION_ID), eq(KEY), any());
    }

    @Test
    void 이미_입금_안내가_있으면_기한을_다시_확정하지_않는다() {
        given(users.lockActiveUser(USER_ID)).willReturn(true);
        given(notifications.findByUserIdAndDedupKey(USER_ID, KEY)).willReturn(Optional.of(mock(Notification.class)));

        assertThat(service.sendPaymentRequested(USER_ID, RESERVATION_ID, "하시 스시")).isFalse();

        verify(reservations, never()).recordPaymentNotice(anyLong());
        verify(notifications, never()).insertIfAbsent(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 탈퇴한_회원이면_기한을_확정하지_않는다() {
        given(users.lockActiveUser(USER_ID)).willReturn(false);

        assertThat(service.sendPaymentRequested(USER_ID, RESERVATION_ID, "하시 스시")).isFalse();

        verify(reservations, never()).recordPaymentNotice(anyLong());
        verify(notifications, never()).insertIfAbsent(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 입금_대기를_벗어난_예약은_입금_안내를_저장하지_않는다() {
        given(users.lockActiveUser(USER_ID)).willReturn(true);
        given(notifications.findByUserIdAndDedupKey(USER_ID, KEY)).willReturn(Optional.empty());
        given(reservations.recordPaymentNotice(RESERVATION_ID)).willReturn(Optional.empty());

        assertThat(service.sendPaymentRequested(USER_ID, RESERVATION_ID, "하시 스시")).isFalse();

        verify(notifications, never()).insertIfAbsent(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void 기한을_확정한_뒤_입금_안내를_저장하지_못하면_예외를_올려_되돌리게_한다() {
        given(users.lockActiveUser(USER_ID)).willReturn(true);
        given(notifications.findByUserIdAndDedupKey(USER_ID, KEY)).willReturn(Optional.empty());
        given(reservations.recordPaymentNotice(RESERVATION_ID)).willReturn(Optional.of(DEADLINE));
        given(notifications.insertIfAbsent(any(), any(), any(), any(), any(), any(), any())).willReturn(0);

        assertThatThrownBy(() -> service.sendPaymentRequested(USER_ID, RESERVATION_ID, "하시 스시"))
                .isInstanceOf(IllegalStateException.class);
    }
}
