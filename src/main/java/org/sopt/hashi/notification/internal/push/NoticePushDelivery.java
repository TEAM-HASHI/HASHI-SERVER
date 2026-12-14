package org.sopt.hashi.notification.internal.push;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.domain.NoticePushDispatchRepository;
import org.sopt.hashi.notification.domain.NoticePushTarget;
import org.sopt.hashi.notification.domain.NotificationDeviceRepository;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.springframework.data.domain.Limit;

/**
 * 운영자가 발송을 선택한 공지의 푸시를 기기로 보낸다(NOTIFICATION_NOTICE §4.3). 공지는 소식 알림함에 저장하지 않고
 * 푸시만 보낸다. 대상은 회원이 아니라 기기다 — 로그인 여부와 관계없이 전체 알림을 켠 기기에 보내고, 광고성이면
 * 그중 광고성 정보 수신에 동의한 기기에만 보낸다.
 *
 * <p>소식 알림의 푸시처럼 외부 호출 동안 DB 트랜잭션을 쥐지 않도록 트랜잭션 없이 실행하고, 조회와 발송 표시·토큰
 * 정리는 문장마다 따로 커밋한다(ADR 0006).
 */
@Slf4j
class NoticePushDelivery {

    /** 이보다 오래된 요청은 보내지 않는다 — 장애 뒤 한참 지나 도착한 푸시는 운영자가 의도한 시점과 다르다. */
    static final Duration MAX_PUSH_AGE = NotificationPushDelivery.MAX_PUSH_AGE;

    /** 제공자가 한 번에 받는 토큰 수의 상한이자 기기를 한 번에 읽는 묶음 크기. */
    static final int BATCH_SIZE = NotificationPushDelivery.MAX_TOKENS_PER_MESSAGE;

    private final NoticePushDispatchRepository dispatchRepository;
    private final NotificationDeviceRepository deviceRepository;
    private final PushSender pushSender;
    private final Clock clock;

    NoticePushDelivery(NoticePushDispatchRepository dispatchRepository,
                       NotificationDeviceRepository deviceRepository,
                       PushSender pushSender,
                       Clock clock) {
        this.dispatchRepository = dispatchRepository;
        this.deviceRepository = deviceRepository;
        this.pushSender = pushSender;
        this.clock = clock;
    }

    /**
     * 보낼 수 없는 경우(너무 늦음, 이미 발송을 맡음, 받을 기기 없음)는 조용히 끝내 발송 요청을 완료로 남긴다.
     *
     * <p>발송 전에 요청 ID로 발송 기록을 남겨 한쪽만 보내게 한다. 대기열에 오래 머문 요청은 재제출기가 한 번 더
     * 넣으므로, 기록이 없으면 같은 푸시가 여러 번 나간다.
     *
     * <p>기기를 묶음으로 나눠 보낸다. 아직 아무 기기에도 전달하지 못한 채 실패하면 기록을 지우고
     * {@link PushDeliveryException}을 올려 처음부터 다시 시도되게 한다. 일부 기기에 이미 전달한 뒤의 실패는 다시
     * 시도하지 않는다 — 다시 보내면 이미 받은 기기가 같은 푸시를 또 받는다. 실패한 묶음은 건너뛰고 남은 기기에 계속
     * 보낸다.
     */
    void deliver(NoticePushRequestedEvent request) {
        Instant now = Instant.now(clock);
        if (request.requestedAt().isBefore(now.minus(MAX_PUSH_AGE))) {
            log.warn("발송 기한이 지난 공지 푸시를 보내지 않는다. noticeId={}, requestId={}",
                    request.noticeId(), request.requestId());
            return;
        }
        String requestId = request.requestId().toString();
        boolean claimed = dispatchRepository.claim(requestId, request.noticeId(), request.advertising(),
                LocalDateTime.now(clock).truncatedTo(ChronoUnit.MICROS)) > 0;
        if (!claimed) {
            log.info("이미 발송을 맡은 공지 푸시 요청이라 보내지 않는다. noticeId={}, requestId={}",
                    request.noticeId(), requestId);
            return;
        }
        PushMessage message = PushMessage.ofNotice(request.noticeId(), request.title(), request.body());
        Set<String> sentTokens = new HashSet<>();
        int delivered = 0;
        int failedBatches = 0;
        long afterDeviceId = 0L;
        try {
            while (true) {
                List<NoticePushTarget> targets = deviceRepository.findNoticePushTargets(
                        afterDeviceId, request.advertising(), Limit.of(BATCH_SIZE));
                if (targets.isEmpty()) {
                    break;
                }
                afterDeviceId = targets.getLast().deviceId();
                List<String> tokens =
                        targets.stream().map(NoticePushTarget::pushToken).filter(sentTokens::add).toList();
                if (tokens.isEmpty()) {
                    continue;
                }
                PushResult result;
                try {
                    result = pushSender.send(message, tokens);
                } catch (RuntimeException e) {
                    if (delivered == 0) {
                        throw e;
                    }
                    failedBatches++;
                    log.warn("공지 푸시의 한 묶음을 보내지 못했다 — 이미 받은 기기가 있어 다시 시도하지 않는다. noticeId={}, "
                            + "requestId={}, devices={}, errorType={}", request.noticeId(), requestId, tokens.size(),
                            e.getClass().getSimpleName());
                    continue;
                }
                result.invalidTokens().forEach(this::clearInvalidToken);
                if (result.retryable()) {
                    if (delivered == 0) {
                        throw new PushDeliveryException("제공자의 일시 장애로 어느 기기에도 전달하지 못했다");
                    }
                    failedBatches++;
                }
                delivered += result.deliveredCount();
            }
        } catch (RuntimeException e) {
            // 발송 실패뿐 아니라 기기 조회 실패도 여기로 온다. 표시를 남긴 채 끝내면 다시 제출돼도 보내지 않는다.
            if (delivered == 0) {
                dispatchRepository.release(requestId);
                throw e;
            }
            log.error("공지 푸시를 끝까지 보내지 못했다 — 이미 받은 기기가 있어 다시 시도하지 않는다. noticeId={}, requestId={}, "
                    + "lastDeviceId={}, delivered={}, errorType={}", request.noticeId(), requestId, afterDeviceId,
                    delivered, e.getClass().getSimpleName());
            return;
        }
        log.info("공지 푸시 발송. noticeId={}, requestId={}, advertising={}, devices={}, delivered={}, failedBatches={}",
                request.noticeId(), requestId, request.advertising(), sentTokens.size(), delivered, failedBatches);
    }

    /**
     * 그 토큰을 아직 가진 기기에서만 지운다 — 그 사이 기기가 새 토큰을 등록했으면 건드리지 않는다. 정리에 실패해도
     * 남은 기기 발송은 이어간다. 남은 무효 토큰은 다음 발송 때 다시 정리된다.
     */
    private void clearInvalidToken(String token) {
        try {
            for (Long deviceId : deviceRepository.findIdsByPushToken(token)) {
                deviceRepository.clearPushToken(deviceId, token);
            }
        } catch (RuntimeException e) {
            log.warn("무효 푸시 토큰을 정리하지 못했다. errorType={}", e.getClass().getSimpleName());
        }
    }
}
