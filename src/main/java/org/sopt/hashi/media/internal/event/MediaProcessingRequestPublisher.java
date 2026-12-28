package org.sopt.hashi.media.internal.event;

import java.util.Optional;
import org.sopt.hashi.media.internal.job.MediaProcessingRequestReader;
import org.sopt.hashi.media.internal.metrics.MediaPipelineMetrics;
import org.sopt.hashi.media.internal.queue.MediaQueueExecutionConfig;
import org.sopt.hashi.media.internal.queue.MediaTransformRequest;
import org.sopt.hashi.media.internal.queue.MediaTransformRequestPublisher;
import org.sopt.hashi.shared.event.PublicationDelivery;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.core.EventPublicationRepository;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
public class MediaProcessingRequestPublisher {

    public static final String LISTENER_ID = "media-processing-sqs-publisher-v1";

    private final MediaProcessingRequestReader requestReader;
    private final ObjectProvider<MediaTransformRequestPublisher> publisherProvider;
    private final MediaPipelineMetrics metrics;
    private final PublicationDelivery delivery;

    public MediaProcessingRequestPublisher(
            MediaProcessingRequestReader requestReader,
            ObjectProvider<MediaTransformRequestPublisher> publisherProvider,
            MediaPipelineMetrics metrics,
            EventPublicationRepository publications,
            JdbcTemplate jdbc) {
        this.requestReader = requestReader;
        this.publisherProvider = publisherProvider;
        this.metrics = metrics;
        this.delivery = new PublicationDelivery(publications, jdbc);
    }

    @Async(MediaQueueExecutionConfig.PUBLISHER_EXECUTOR)
    @TransactionalEventListener(
            phase = TransactionPhase.AFTER_COMMIT,
            fallbackExecution = false,
            id = LISTENER_ID
    )
    public void publish(MediaProcessingRequestedEvent event) {
        delivery.deliver(event, LISTENER_ID, () -> publishCurrent(event));
    }

    private void publishCurrent(MediaProcessingRequestedEvent event) {
        Optional<MediaTransformRequest> request =
                requestReader.findCurrent(event.assetId(), event.jobId());
        if (request.isEmpty()) {
            metrics.recordRequest("stale");
            return;
        }
        MediaTransformRequestPublisher publisher = publisherProvider.getIfAvailable();
        if (publisher == null) {
            metrics.recordRequest("unavailable");
            throw new IllegalStateException("media transform request publisher is unavailable");
        }
        try {
            publisher.publish(request.get());
            metrics.recordRequest("published");
        } catch (RuntimeException e) {
            metrics.recordRequest("failed");
            throw e;
        }
    }
}
