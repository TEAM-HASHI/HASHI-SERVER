package org.sopt.hashi.notification.internal.push;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.notification.internal.event.NotificationPushRequestedEvent;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 실패했거나 실행기 대기열이 차서 처리하지 못한 푸시 발송 요청(소식 알림·공지)을 다시 제출한다. 발송기는 기한이 지난 알림을
 * 보내지 않고 완료 처리하므로, 계속 실패하는 요청도 기한 뒤에는 저장소에서 빠진다.
 */
@Slf4j
class NotificationPushRecovery {

    /** 방금 발행돼 아직 처리 중인 요청을 두 번 보내지 않기 위한 여유. */
    static final Duration RESUBMIT_AGE = Duration.ofMinutes(1);
    private static final long RESUBMIT_INTERVAL_MILLIS = 60_000L;

    private final IncompleteEventPublications incompletePublications;
    private final Clock clock;

    NotificationPushRecovery(IncompleteEventPublications incompletePublications, Clock clock) {
        this.incompletePublications = incompletePublications;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = RESUBMIT_INTERVAL_MILLIS, initialDelay = RESUBMIT_INTERVAL_MILLIS)
    public void resubmitFailedDeliveries() {
        Instant publishedBefore = Instant.now(clock).minus(RESUBMIT_AGE);
        try {
            incompletePublications.resubmitIncompletePublications(publication ->
                    (publication.getEvent() instanceof NotificationPushRequestedEvent
                            || publication.getEvent() instanceof NoticePushRequestedEvent)
                            && !publication.getPublicationDate().isAfter(publishedBefore));
        } catch (RuntimeException e) {
            log.warn("푸시 발송 요청 재제출 실패 — 다음 주기에 다시 시도한다. errorType={}",
                    e.getClass().getSimpleName());
        }
    }
}
