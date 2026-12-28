package org.sopt.hashi.media.internal.recovery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.media.internal.event.MediaProcessingRequestedEvent;
import org.sopt.hashi.media.internal.metrics.MediaPipelineMetrics;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;

class MediaEventPublicationRecoveryTest {

    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-27T09:00:00Z"),
            ZoneOffset.UTC
    );

    private final IncompleteEventPublications incompletePublications =
            mock(IncompleteEventPublications.class);
    private final MediaPipelineMetrics metrics = mock(MediaPipelineMetrics.class);

    @Test
    void 시작할_때_기준_시각의_media_발행도_재제출한다() {
        var eligible = startupFilter();

        assertThat(eligible.test(media(60))).isTrue();
        verify(metrics).recordEprResubmission("startup");
    }

    @Test
    void 기동_시_다른_서버가_발행_중일_수_있는_최근_작업은_기다린다() {
        assertThat(startupFilter().test(media(59))).isFalse();
    }

    @Test
    void 한_주기에는_설정한_개수까지만_media_publication을_재제출한다() {
        var eligible = startupFilter();

        assertThat(eligible.test(media(60))).isTrue();
        assertThat(eligible.test(media(90))).isTrue();
        assertThat(eligible.test(media(120))).isFalse();
    }

    @Test
    void 최근_발행과_다른_모듈_이벤트는_복구_한도를_소비하지_않는다() {
        var eligible = startupFilter();

        assertThat(eligible.test(media(1))).isFalse();
        assertThat(eligible.test(publication("other-module-event", CLOCK.instant().minusSeconds(120)))).isFalse();
        assertThat(eligible.test(media(90))).isTrue();
        assertThat(eligible.test(media(120))).isTrue();
    }

    @Test
    void 기동_복구에서_한도를_다_써도_다음_주기에_다시_복구한다() {
        var recovery = new MediaEventPublicationRecovery(incompletePublications, properties(true), metrics, CLOCK);
        recovery.resubmitOnStartup();
        recovery.resubmitOldPublications();

        var captor = predicateCaptor();
        verify(incompletePublications, times(2)).resubmitIncompletePublications(captor.capture());
        for (var eligible : captor.getAllValues()) {
            assertThat(eligible.test(media(90))).isTrue();
            assertThat(eligible.test(media(120))).isTrue();
        }
    }

    @Test
    void 실행_중에는_기준_시간보다_오래된_publication만_재제출한다() {
        MediaEventPublicationRecovery recovery = new MediaEventPublicationRecovery(
                incompletePublications, properties(true), metrics, CLOCK);

        recovery.resubmitOldPublications();

        ArgumentCaptor<Predicate<EventPublication>> captor = predicateCaptor();
        verify(incompletePublications).resubmitIncompletePublications(captor.capture());
        MediaProcessingRequestedEvent event =
                new MediaProcessingRequestedEvent(UUID.randomUUID(), UUID.randomUUID());
        assertThat(captor.getValue().test(publication(
                event, Instant.now(CLOCK).minus(Duration.ofMinutes(1))))).isTrue();
        assertThat(captor.getValue().test(publication(
                event, Instant.now(CLOCK).minusSeconds(59)))).isFalse();
        assertThat(captor.getValue().test(publication(
                "other-module-event",
                Instant.now(CLOCK).minus(Duration.ofMinutes(10))))).isFalse();
        verify(metrics).recordEprResubmission("scheduled");
    }

    @Test
    void 복구가_중지되면_publication을_재제출하지_않는다() {
        MediaEventPublicationRecovery recovery = new MediaEventPublicationRecovery(
                incompletePublications, properties(false), metrics, CLOCK);

        recovery.resubmitOnStartup();
        recovery.resubmitOldPublications();

        verify(incompletePublications, never()).resubmitIncompletePublications(any());
    }

    private Predicate<EventPublication> startupFilter() {
        var recovery = new MediaEventPublicationRecovery(incompletePublications, properties(true), metrics, CLOCK);
        recovery.resubmitOnStartup();

        var captor = predicateCaptor();
        verify(incompletePublications).resubmitIncompletePublications(captor.capture());
        return captor.getValue();
    }

    private EventPublication media(long ageSeconds) {
        return publication(new MediaProcessingRequestedEvent(UUID.randomUUID(), UUID.randomUUID()),
                CLOCK.instant().minusSeconds(ageSeconds));
    }

    @SuppressWarnings("unchecked")
    private ArgumentCaptor<Predicate<EventPublication>> predicateCaptor() {
        return ArgumentCaptor.forClass(Predicate.class);
    }

    private EventPublication publication(Object event, Instant publicationDate) {
        EventPublication publication = mock(EventPublication.class);
        org.mockito.BDDMockito.given(publication.getEvent()).willReturn(event);
        org.mockito.BDDMockito.given(publication.getPublicationDate()).willReturn(publicationDate);
        return publication;
    }

    private MediaRecoveryProperties properties(boolean enabled) {
        return new MediaRecoveryProperties(
                enabled,
                Duration.ofMinutes(1),
                Duration.ofMinutes(1),
                2,
                Duration.ofMinutes(10),
                Duration.ofMinutes(15),
                3,
                100,
                10,
                Duration.ofSeconds(30),
                Duration.ofHours(24),
                Duration.ofHours(24),
                Duration.ofDays(7),
                Duration.ofDays(7)
        );
    }
}
