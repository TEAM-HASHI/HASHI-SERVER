package org.sopt.hashi.notification.internal.recovery;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.reservation.ReservationProgressEvent;
import org.sopt.hashi.review.ReviewRewardedEvent;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 소식 알림을 만드는 이벤트(예약 진행·리뷰 보상 지급)의 재제출기. 알림 리스너가 실패하면 publication이 미완료로 남는데
 * Spring Modulith는 기본 설정에서 이를 다시 보내지 않으므로, 기동 직후와 주기적으로 두 이벤트의 publication만 골라
 * 재제출한다(로그아웃 이벤트 재제출기와 같은 패턴). 재제출하지 않으면 그 사건의 알림이 영영 만들어지지 않는다.
 *
 * <p>두 이벤트의 구독자가 notification뿐이라 발행 모듈이 아닌 여기에 둔다. 리스너는 사건 키로 멱등이라 재제출이 안전하다.
 */
@Slf4j
@Component
@ConditionalOnBooleanProperty(name = "hashi.scheduling.enabled", matchIfMissing = true)
public class NotificationSourceEventRecovery {

    /** 주기 실행이 건드리지 않는 publication 나이 — 방금 발행돼 아직 처리 중인 것을 두 번 보내지 않기 위한 여유. */
    static final Duration RESUBMIT_AGE = Duration.ofMinutes(1);
    private static final long RESUBMIT_INTERVAL_MILLIS = 60_000L;

    private final IncompleteEventPublications incompletePublications;
    private final Clock clock;

    public NotificationSourceEventRecovery(IncompleteEventPublications incompletePublications,
                                           @Qualifier("japanClock") Clock clock) {
        this.incompletePublications = incompletePublications;
        this.clock = clock;
    }

    /** 기동 직후 — 재배포·장애로 남은 publication을 나이와 무관하게 재제출한다. 실패해도 기동은 막지 않는다. */
    @EventListener(ApplicationReadyEvent.class)
    public void resubmitOnStartup() {
        try {
            resubmit(publication -> true, "startup");
        } catch (RuntimeException e) {
            log.warn("기동 시 알림 원천 이벤트 재제출 실패 — 주기 실행이 다시 시도한다. errorType={}",
                    e.getClass().getSimpleName());
        }
    }

    /** 주기 실행 — 기준 시간보다 오래된 publication만 재제출한다. */
    @Scheduled(fixedDelay = RESUBMIT_INTERVAL_MILLIS, initialDelay = RESUBMIT_INTERVAL_MILLIS)
    public void resubmitOldPublications() {
        Instant publishedBefore = Instant.now(clock).minus(RESUBMIT_AGE);
        resubmit(publication -> !publication.getPublicationDate().isAfter(publishedBefore), "scheduled");
    }

    private void resubmit(Predicate<EventPublication> eligible, String trigger) {
        AtomicInteger resubmitted = new AtomicInteger();
        incompletePublications.resubmitIncompletePublications(publication -> {
            Object event = publication.getEvent();
            boolean selected = (event instanceof ReservationProgressEvent || event instanceof ReviewRewardedEvent)
                    && eligible.test(publication);
            if (selected) {
                resubmitted.incrementAndGet();
            }
            return selected;
        });
        if (resubmitted.get() > 0) {
            log.warn("미완료 알림 원천 이벤트 재제출. trigger={}, count={}", trigger, resubmitted.get());
        }
    }
}
