package org.sopt.hashi.notification.internal.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.notification.domain.NoticePushDispatchRepository;
import org.sopt.hashi.notification.domain.NoticePushTarget;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.springframework.data.domain.Limit;

/** 공지 푸시 발송의 대상 선택, 묶음 발송, 한 번만 보내기와 실패 처리를 확인한다(#375). */
class NoticePushDeliveryTest {

    private static final Instant NOW = Instant.parse("2026-12-14T03:00:00Z");
    private static final long NOTICE_ID = 5L;
    private static final UUID REQUEST_ID = UUID.fromString("11111111-1111-4111-8111-111111111111");

    private final NoticePushDispatchRepository dispatches = mock(NoticePushDispatchRepository.class);
    private final NotificationDeviceRepository devices = mock(NotificationDeviceRepository.class);
    private final PushSender pushSender = mock(PushSender.class);
    private final NoticePushDelivery delivery =
            new NoticePushDelivery(dispatches, devices, pushSender, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void 공지_제목과_입력한_본문으로_기기를_묶음마다_이어_읽어_보낸다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(3L, "token-a"), target(9L, "token-b")));
        given(devices.findNoticePushTargets(eq(9L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(12L, "token-c")));
        given(devices.findNoticePushTargets(eq(12L), eq(false), any(Limit.class))).willReturn(List.of());
        given(pushSender.send(any(), anyList())).willReturn(PushResult.delivered(2), PushResult.delivered(1));

        delivery.deliver(request(false, NOW));

        ArgumentCaptor<PushMessage> message = ArgumentCaptor.forClass(PushMessage.class);
        ArgumentCaptor<List<String>> tokens = ArgumentCaptor.captor();
        verify(pushSender, times(2)).send(message.capture(), tokens.capture());
        assertThat(tokens.getAllValues()).containsExactly(List.of("token-a", "token-b"), List.of("token-c"));
        assertThat(message.getValue())
                .isEqualTo(new PushMessage(null, PushMessage.SERVICE_NOTICE, "연말 이벤트", "지금 확인해 보세요", NOTICE_ID));
        verify(dispatches).claim(eq(REQUEST_ID.toString()), eq(NOTICE_ID), eq(false), any());
    }

    @Test
    void 광고성_푸시는_광고성_수신에_동의한_기기만_대상으로_읽는다() {
        claimed();
        given(devices.findNoticePushTargets(anyLong(), anyBoolean(), any(Limit.class))).willReturn(List.of());

        delivery.deliver(request(true, NOW));

        verify(devices).findNoticePushTargets(eq(0L), eq(true), eq(Limit.of(NoticePushDelivery.BATCH_SIZE)));
        verify(devices, never()).findNoticePushTargets(anyLong(), eq(false), any(Limit.class));
    }

    @Test
    void 받을_기기가_없으면_보내지_않고_요청을_끝낸다() {
        claimed();
        given(devices.findNoticePushTargets(anyLong(), anyBoolean(), any(Limit.class))).willReturn(List.of());

        assertThatCode(() -> delivery.deliver(request(false, NOW))).doesNotThrowAnyException();

        verify(pushSender, never()).send(any(), anyList());
        verify(dispatches, never()).release(any());
    }

    @Test
    void 발송_기한이_지난_요청은_맡지도_보내지도_않는다() {
        Instant tooOld = NOW.minus(NoticePushDelivery.MAX_PUSH_AGE).minusSeconds(1);

        delivery.deliver(request(false, tooOld));

        verify(dispatches, never()).claim(any(), anyLong(), anyBoolean(), any());
        verify(pushSender, never()).send(any(), anyList());
    }

    @Test
    void 이미_다른_쪽이_맡은_요청은_다시_보내지_않는다() {
        given(dispatches.claim(any(), anyLong(), anyBoolean(), any())).willReturn(0);

        delivery.deliver(request(false, NOW));

        verify(devices, never()).findNoticePushTargets(anyLong(), anyBoolean(), any(Limit.class));
        verify(pushSender, never()).send(any(), anyList());
    }

    @Test
    void 여러_기기_행에_같은_토큰이_있어도_한_번만_보낸다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(1L, "token-a"), target(2L, "token-a")));
        given(devices.findNoticePushTargets(eq(2L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(3L, "token-a")));
        given(devices.findNoticePushTargets(eq(3L), eq(false), any(Limit.class))).willReturn(List.of());
        given(pushSender.send(any(), anyList())).willReturn(PushResult.delivered(1));

        delivery.deliver(request(false, NOW));

        verify(pushSender, times(1)).send(any(), eq(List.of("token-a")));
    }

    @Test
    void 아무_기기에도_전달하지_못한_채_요청이_실패하면_맡은_표시를_지우고_다시_시도하게_한다() {
        claimed();
        firstBatch();
        given(pushSender.send(any(), anyList())).willThrow(new PushDeliveryException("FCM 발송 요청 실패"));

        assertThatThrownBy(() -> delivery.deliver(request(false, NOW))).isInstanceOf(PushDeliveryException.class);

        verify(dispatches).release(REQUEST_ID.toString());
    }

    @Test
    void 아무_기기에도_전달하지_못한_일시_장애는_맡은_표시를_지우고_다시_시도하게_한다() {
        claimed();
        firstBatch();
        given(pushSender.send(any(), anyList())).willReturn(new PushResult(0, List.of(), true));

        assertThatThrownBy(() -> delivery.deliver(request(false, NOW))).isInstanceOf(PushDeliveryException.class);

        verify(dispatches).release(REQUEST_ID.toString());
    }

    @Test
    void 일부_기기에_전달한_뒤의_실패는_다시_시도하지_않고_남은_기기에_계속_보낸다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(1L, "token-a")));
        given(devices.findNoticePushTargets(eq(1L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(2L, "token-b")));
        given(devices.findNoticePushTargets(eq(2L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(3L, "token-c")));
        given(devices.findNoticePushTargets(eq(3L), eq(false), any(Limit.class))).willReturn(List.of());
        given(pushSender.send(any(), eq(List.of("token-a")))).willReturn(PushResult.delivered(1));
        given(pushSender.send(any(), eq(List.of("token-b")))).willThrow(new PushDeliveryException("FCM 발송 요청 실패"));
        given(pushSender.send(any(), eq(List.of("token-c")))).willReturn(PushResult.delivered(1));

        assertThatCode(() -> delivery.deliver(request(false, NOW))).doesNotThrowAnyException();

        verify(pushSender).send(any(), eq(List.of("token-c")));
        verify(dispatches, never()).release(any());
    }

    @Test
    void 제공자가_무효라고_알려_준_토큰은_그_토큰을_가진_기기에서_지운다() {
        claimed();
        firstBatch();
        given(pushSender.send(any(), anyList())).willReturn(new PushResult(1, List.of("token-b"), false));
        given(devices.findIdsByPushToken("token-b")).willReturn(List.of(9L));

        delivery.deliver(request(false, NOW));

        verify(devices).clearPushToken(9L, "token-b");
        verify(dispatches, never()).release(any());
    }

    @Test
    void 아무_기기에도_전달하지_못한_채_기기_조회가_실패하면_맡은_표시를_지우고_다시_시도하게_한다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willThrow(new IllegalStateException("db down"));

        assertThatThrownBy(() -> delivery.deliver(request(false, NOW))).isInstanceOf(IllegalStateException.class);

        verify(dispatches).release(REQUEST_ID.toString());
    }

    @Test
    void 일부_기기에_전달한_뒤_기기_조회가_실패하면_다시_시도하지_않고_끝낸다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(1L, "token-a")));
        given(devices.findNoticePushTargets(eq(1L), eq(false), any(Limit.class)))
                .willThrow(new IllegalStateException("db down"));
        given(pushSender.send(any(), anyList())).willReturn(PushResult.delivered(1));

        assertThatCode(() -> delivery.deliver(request(false, NOW))).doesNotThrowAnyException();

        verify(dispatches, never()).release(any());
    }

    @Test
    void 무효_토큰_정리에_실패해도_남은_기기에_계속_보낸다() {
        claimed();
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(1L, "token-a")));
        given(devices.findNoticePushTargets(eq(1L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(2L, "token-b")));
        given(devices.findNoticePushTargets(eq(2L), eq(false), any(Limit.class))).willReturn(List.of());
        given(pushSender.send(any(), eq(List.of("token-a"))))
                .willReturn(new PushResult(0, List.of("token-a"), false));
        given(pushSender.send(any(), eq(List.of("token-b")))).willReturn(PushResult.delivered(1));
        given(devices.findIdsByPushToken("token-a")).willThrow(new IllegalStateException("deadlock"));

        assertThatCode(() -> delivery.deliver(request(false, NOW))).doesNotThrowAnyException();

        verify(pushSender).send(any(), eq(List.of("token-b")));
        verify(dispatches, never()).release(any());
    }

    private void claimed() {
        given(dispatches.claim(any(), anyLong(), anyBoolean(), any())).willReturn(1);
    }

    private void firstBatch() {
        given(devices.findNoticePushTargets(eq(0L), eq(false), any(Limit.class)))
                .willReturn(List.of(target(3L, "token-a"), target(9L, "token-b")));
        given(devices.findNoticePushTargets(eq(9L), eq(false), any(Limit.class))).willReturn(List.of());
    }

    private static NoticePushTarget target(long deviceId, String token) {
        return new NoticePushTarget(deviceId, token);
    }

    private static NoticePushRequestedEvent request(boolean advertising, Instant requestedAt) {
        return new NoticePushRequestedEvent(REQUEST_ID, NOTICE_ID, "연말 이벤트", "지금 확인해 보세요", advertising,
                requestedAt);
    }
}
