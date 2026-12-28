package org.sopt.hashi.media.internal.recovery;

import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import org.sopt.hashi.media.internal.event.MediaProcessingRequestedEvent;
import org.sopt.hashi.media.internal.metrics.MediaPipelineMetrics;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "hashi.media.queue", name = "enabled", havingValue = "true")
public class MediaEventPublicationRecovery {

    private final IncompleteEventPublications incompletePublications;
    private final MediaRecoveryProperties properties;
    private final MediaPipelineMetrics metrics;
    private final Clock clock;

    public MediaEventPublicationRecovery(
            IncompleteEventPublications incompletePublications,
            MediaRecoveryProperties properties,
            MediaPipelineMetrics metrics,
            @Qualifier("japanClock") Clock clock) {
        this.incompletePublications = incompletePublications;
        this.properties = properties;
        this.metrics = metrics;
        this.clock = clock;
    }

    public void resubmitOnStartup() {
        resubmit("startup");
    }

    @Scheduled(
            fixedDelayString = "${hashi.media.recovery.epr-resubmit-interval:1m}",
            initialDelayString = "${hashi.media.recovery.epr-resubmit-interval:1m}"
    )
    public void resubmitOldPublications() {
        resubmit("scheduled");
    }

    private void resubmit(String trigger) {
        if (!properties.enabled()) {
            return;
        }
        // 롤링 배포 중 이전 서버가 전송하고 있는 새 발행 건은 기동 복구에서도 기다린다.
        Instant cutoff = clock.instant().minus(properties.eprResubmitAge());
        AtomicInteger selected = new AtomicInteger();
        incompletePublications.resubmitIncompletePublications(publication ->
                publication.getEvent() instanceof MediaProcessingRequestedEvent
                        && !publication.getPublicationDate().isAfter(cutoff)
                        && selected.getAndIncrement() < properties.eprResubmitBatchSize());
        metrics.recordEprResubmission(trigger);
    }
}
