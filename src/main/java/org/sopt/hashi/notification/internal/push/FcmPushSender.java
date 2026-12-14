package org.sopt.hashi.notification.internal.push;

import com.google.firebase.messaging.BatchResponse;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingException;
import com.google.firebase.messaging.MessagingErrorCode;
import com.google.firebase.messaging.MulticastMessage;
import com.google.firebase.messaging.Notification;
import com.google.firebase.messaging.SendResponse;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;

/**
 * Firebase Cloud Messaging으로 푸시를 보낸다. iOS·Android 기기 모두 FCM 등록 토큰으로 받는다.
 */
@Slf4j
class FcmPushSender implements PushSender {

    private static final String DATA_NOTIFICATION_ID = "notificationId";
    private static final String DATA_TYPE = "type";
    private static final String DATA_TARGET_ID = "targetId";

    /** 그 토큰으로는 다시 보내도 받을 수 없는 실패 — 앱 삭제·토큰 만료, 다른 Firebase 프로젝트의 토큰. */
    private static final Set<MessagingErrorCode> INVALID_TOKEN_ERRORS =
            EnumSet.of(MessagingErrorCode.UNREGISTERED, MessagingErrorCode.SENDER_ID_MISMATCH);

    /** 잠시 뒤 다시 보내면 성공할 수 있는 제공자 쪽 실패. */
    private static final Set<MessagingErrorCode> TRANSIENT_ERRORS = EnumSet.of(
            MessagingErrorCode.UNAVAILABLE, MessagingErrorCode.INTERNAL,
            MessagingErrorCode.QUOTA_EXCEEDED, MessagingErrorCode.THIRD_PARTY_AUTH_ERROR);

    private final FirebaseMessaging messaging;

    FcmPushSender(FirebaseMessaging messaging) {
        this.messaging = messaging;
    }

    @Override
    public PushResult send(PushMessage message, List<String> tokens) {
        BatchResponse response;
        try {
            response = messaging.sendEachForMulticast(toMulticastMessage(message, tokens));
        } catch (FirebaseMessagingException e) {
            throw new PushDeliveryException("FCM 발송 요청 실패: " + e.getMessagingErrorCode(), e);
        }

        List<String> invalidTokens = new ArrayList<>();
        int transientFailures = 0;
        int rejected = 0;
        String firstTransientError = null;
        List<SendResponse> responses = response.getResponses();
        for (int index = 0; index < responses.size(); index++) {
            SendResponse sent = responses.get(index);
            if (sent.isSuccessful()) {
                continue;
            }
            MessagingErrorCode errorCode = errorCodeOf(sent);
            if (INVALID_TOKEN_ERRORS.contains(errorCode)) {
                invalidTokens.add(tokens.get(index));
            } else if (errorCode == null || TRANSIENT_ERRORS.contains(errorCode)) {
                transientFailures++;
                if (firstTransientError == null && sent.getException() != null) {
                    firstTransientError = sent.getException().getMessage();
                }
            } else {
                rejected++;
            }
        }
        if (rejected > 0) {
            // 요청 형식 오류 등은 다시 보내도 같고 토큰 탓인지도 알 수 없어, 토큰을 지우지도 재시도하지도 않는다
            log.warn("FCM이 일부 기기 발송을 거부했다. type={}, notificationId={}, targetId={}, rejected={}",
                    message.type(), message.notificationId(), message.targetId(), rejected);
        }
        if (transientFailures > 0) {
            // 서비스 계정 키·프로젝트 설정 오류도 여기로 온다 — 원인을 남기지 않으면 재시도만 반복하다 기한이 지난다
            log.warn("FCM 발송이 일시 실패했다. type={}, notificationId={}, targetId={}, failures={}, firstError={}",
                    message.type(), message.notificationId(), message.targetId(), transientFailures,
                    firstTransientError);
        }
        boolean retryable = response.getSuccessCount() == 0 && transientFailures > 0;
        return new PushResult(response.getSuccessCount(), invalidTokens, retryable);
    }

    private MulticastMessage toMulticastMessage(PushMessage message, List<String> tokens) {
        MulticastMessage.Builder builder = MulticastMessage.builder()
                .addAllTokens(tokens)
                .setNotification(Notification.builder()
                        .setTitle(message.title())
                        .setBody(message.body())
                        .build())
                .putData(DATA_TYPE, message.type());
        if (message.notificationId() != null) {
            builder.putData(DATA_NOTIFICATION_ID, String.valueOf(message.notificationId()));
        }
        if (message.targetId() != null) {
            builder.putData(DATA_TARGET_ID, String.valueOf(message.targetId()));
        }
        return builder.build();
    }

    private MessagingErrorCode errorCodeOf(SendResponse response) {
        return response.getException() == null ? null : response.getException().getMessagingErrorCode();
    }
}
