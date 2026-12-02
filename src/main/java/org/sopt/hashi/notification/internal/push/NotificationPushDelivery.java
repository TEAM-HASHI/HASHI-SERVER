package org.sopt.hashi.notification.internal.push;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.notification.domain.NotificationRepository;

/**
 * 저장된 소식 알림 한 건을 수신 회원의 기기로 보낸다. 외부 호출 동안 DB 트랜잭션을 쥐지 않도록 트랜잭션 없이
 * 실행하고, 조회와 발송 표시·토큰 정리는 문장마다 따로 커밋한다(ADR 0006).
 */
@Slf4j
class NotificationPushDelivery {

    /** 이보다 오래된 알림은 푸시를 보내지 않는다 — 장애 뒤 한참 지나 도착한 푸시는 사용자를 헷갈리게 한다. */
    static final Duration MAX_PUSH_AGE = Duration.ofMinutes(10);

    /** 제공자가 한 번에 받는 토큰 수의 상한. */
    static final int MAX_TOKENS_PER_MESSAGE = 500;

    private final NotificationRepository notificationRepository;
    private final NotificationDeviceRepository deviceRepository;
    private final PushSender pushSender;
    private final Clock clock;

    NotificationPushDelivery(NotificationRepository notificationRepository,
                             NotificationDeviceRepository deviceRepository,
                             PushSender pushSender,
                             Clock clock) {
        this.notificationRepository = notificationRepository;
        this.deviceRepository = deviceRepository;
        this.pushSender = pushSender;
        this.clock = clock;
    }

    /**
     * 보낼 수 없는 경우(알림이 지워짐, 너무 늦음, 이미 발송을 맡음, 받을 기기 없음)는 조용히 끝내 발송 요청을
     * 완료로 남긴다. 제공자의 일시 장애로 전혀 전달하지 못했으면 {@link PushDeliveryException}을 올려 재제출되게 한다.
     *
     * <p>발송 전에 알림에 발송 표시를 남겨 한쪽만 보내게 한다. 대기열에 오래 머문 발송 요청은 재제출기가 한 번 더
     * 넣으므로, 표시가 없으면 같은 푸시가 여러 번 나간다. 다시 시도할 실패에서는 표시를 풀어 준다.
     */
    void deliver(Long notificationId) {
        Notification notification = notificationRepository.findById(notificationId).orElse(null);
        if (notification == null) {
            return;
        }
        LocalDateTime now = LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS);
        boolean isTooLate = notification.getCreatedAt().isBefore(now.minus(MAX_PUSH_AGE));
        if (isTooLate) {
            log.warn("발송 기한이 지난 푸시를 보내지 않는다. notificationId={}, type={}",
                    notificationId, notification.getType());
            return;
        }
        boolean claimed = notificationRepository.claimPush(notificationId, now) > 0;
        if (!claimed) {
            return;
        }
        List<String> tokens = deviceRepository.findPushTargetTokensByUserId(notification.getUserId()).stream()
                .limit(MAX_TOKENS_PER_MESSAGE)
                .toList();
        if (tokens.isEmpty()) {
            return;
        }

        PushResult result;
        try {
            result = pushSender.send(PushMessage.from(notification), tokens);
        } catch (RuntimeException e) {
            notificationRepository.releasePush(notificationId);
            throw e;
        }
        result.invalidTokens().forEach(this::clearInvalidToken);
        if (result.retryable()) {
            notificationRepository.releasePush(notificationId);
            throw new PushDeliveryException("제공자의 일시 장애로 어느 기기에도 전달하지 못했다");
        }
        log.info("푸시 발송. notificationId={}, type={}, devices={}, delivered={}, invalidTokens={}",
                notificationId, notification.getType(), tokens.size(), result.deliveredCount(),
                result.invalidTokens().size());
    }

    /** 그 토큰을 아직 가진 기기에서만 지운다 — 그 사이 기기가 새 토큰을 등록했으면 건드리지 않는다. */
    private void clearInvalidToken(String token) {
        for (Long deviceId : deviceRepository.findIdsByPushToken(token)) {
            deviceRepository.clearPushToken(deviceId, token);
        }
    }
}
