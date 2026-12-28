package org.sopt.hashi.notification.internal.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.SendResponse;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.notification.domain.NotificationType;
import org.springframework.test.util.ReflectionTestUtils;

class FcmPushSenderTest {

    private static final PushMessage MESSAGE =
            new PushMessage(1L, NotificationType.RESERVATION_CONFIRMED.name(), "예약 확정", "예약이 확정됐어요", 10L);
    private static final List<String> TOKENS = List.of("token-a", "token-b", "token-c");

    private final FirebaseMessaging messaging = mock(FirebaseMessaging.class);
    private final FcmPushSender sender = new FcmPushSender(messaging);

    @Test
    void 등록이_풀렸거나_다른_프로젝트의_토큰만_무효로_돌려준다() throws Exception {
        givenResponses(success(), failure(MessagingErrorCode.UNREGISTERED),
                failure(MessagingErrorCode.SENDER_ID_MISMATCH));

        PushResult result = sender.send(MESSAGE, TOKENS);

        assertThat(result.deliveredCount()).isEqualTo(1);
        assertThat(result.invalidTokens()).containsExactly("token-b", "token-c");
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void 모든_기기의_등록이_풀렸으면_다시_시도하지_않고_무효_토큰으로_돌려준다() throws Exception {
        givenResponses(failure(MessagingErrorCode.UNREGISTERED), failure(MessagingErrorCode.UNREGISTERED),
                failure(MessagingErrorCode.UNREGISTERED));

        PushResult result = sender.send(MESSAGE, TOKENS);

        assertThat(result.deliveredCount()).isZero();
        assertThat(result.invalidTokens()).containsExactlyElementsOf(TOKENS);
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void 요청_형식_오류는_토큰을_무효로_보지_않고_다시_시도하지도_않는다() throws Exception {
        givenResponses(failure(MessagingErrorCode.INVALID_ARGUMENT), failure(MessagingErrorCode.INVALID_ARGUMENT),
                failure(MessagingErrorCode.INVALID_ARGUMENT));

        PushResult result = sender.send(MESSAGE, TOKENS);

        assertThat(result.invalidTokens()).isEmpty();
        assertThat(result.retryable()).isFalse();
    }

    @Test
    void 어느_기기에도_전달하지_못했고_일시_장애로_실패한_기기가_있으면_다시_시도하게_한다() throws Exception {
        givenResponses(failure(MessagingErrorCode.UNAVAILABLE), failure(MessagingErrorCode.UNREGISTERED),
                failure(null));

        PushResult result = sender.send(MESSAGE, TOKENS);

        assertThat(result.retryable()).isTrue();
        assertThat(result.invalidTokens()).containsExactly("token-b");
    }

    @Test
    void 한_기기라도_전달했으면_일시_장애가_섞여도_다시_시도하지_않는다() throws Exception {
        givenResponses(success(), failure(MessagingErrorCode.UNAVAILABLE), failure(MessagingErrorCode.INTERNAL));

        assertThat(sender.send(MESSAGE, TOKENS).retryable()).isFalse();
    }

    @Test
    void 발송_요청_자체가_실패하면_다시_시도하도록_예외를_올린다() throws Exception {
        FirebaseMessagingException failure = mock(FirebaseMessagingException.class);
        given(messaging.sendEachForMulticast(any(MulticastMessage.class))).willThrow(failure);

        assertThatThrownBy(() -> sender.send(MESSAGE, TOKENS))
                .isInstanceOf(PushDeliveryException.class)
                .hasCause(failure);
    }

    @Test
    void 알림함에_없는_공지_푸시도_알림_ID_없이_보낸다() throws Exception {
        givenResponses(success(), success(), success());

        PushResult result = sender.send(PushMessage.ofNotice(5L, "연말 이벤트", "지금 확인해 보세요"), TOKENS);

        assertThat(result.deliveredCount()).isEqualTo(3);
        ArgumentCaptor<MulticastMessage> sent = ArgumentCaptor.forClass(MulticastMessage.class);
        verify(messaging).sendEachForMulticast(sent.capture());
        assertThat(ReflectionTestUtils.getField(sent.getValue(), "data"))
                .isEqualTo(Map.of("type", "SERVICE_NOTICE", "targetId", "5"));
    }

    private void givenResponses(SendResponse... responses) throws Exception {
        BatchResponse batch = mock(BatchResponse.class);
        long successCount = List.of(responses).stream().filter(SendResponse::isSuccessful).count();
        given(batch.getResponses()).willReturn(List.of(responses));
        given(batch.getSuccessCount()).willReturn((int) successCount);
        given(messaging.sendEachForMulticast(any(MulticastMessage.class))).willReturn(batch);
    }

    private SendResponse success() {
        SendResponse response = mock(SendResponse.class);
        given(response.isSuccessful()).willReturn(true);
        return response;
    }

    private SendResponse failure(MessagingErrorCode errorCode) {
        FirebaseMessagingException exception = mock(FirebaseMessagingException.class);
        given(exception.getMessagingErrorCode()).willReturn(errorCode);
        SendResponse response = mock(SendResponse.class);
        given(response.isSuccessful()).willReturn(false);
        given(response.getException()).willReturn(exception);
        return response;
    }
}
