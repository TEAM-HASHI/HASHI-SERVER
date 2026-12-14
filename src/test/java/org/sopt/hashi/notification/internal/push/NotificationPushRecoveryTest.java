package org.sopt.hashi.notification.internal.push;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.sopt.hashi.notification.internal.event.NotificationPushRequestedEvent;
import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;

class NotificationPushRecoveryTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-30T09:00:00Z"), ZoneOffset.UTC);
    private static final NotificationPushRequestedEvent PUSH = new NotificationPushRequestedEvent(1L);

    private final IncompleteEventPublications incompletePublications = mock(IncompleteEventPublications.class);
    private final NotificationPushRecovery recovery = new NotificationPushRecovery(incompletePublications, CLOCK);

    @Test
    void 기준_시간보다_오래된_푸시_발송_요청만_재제출한다() {
        recovery.resubmitFailedDeliveries();

        Predicate<EventPublication> predicate = capturedPredicate();
        Instant threshold = Instant.now(CLOCK).minus(NotificationPushRecovery.RESUBMIT_AGE);
        assertThat(predicate.test(publication(PUSH, threshold))).isTrue();
        assertThat(predicate.test(publication(PUSH, threshold.plusSeconds(1)))).isFalse();
    }

    @Test
    void 공지_푸시_발송_요청도_기준_시간보다_오래되면_재제출한다() {
        recovery.resubmitFailedDeliveries();

        Object noticePush = new NoticePushRequestedEvent(UUID.fromString("11111111-1111-4111-8111-111111111111"),
                5L, "연말 이벤트", "지금 확인해 보세요", false, Instant.now(CLOCK));
        Predicate<EventPublication> predicate = capturedPredicate();
        Instant threshold = Instant.now(CLOCK).minus(NotificationPushRecovery.RESUBMIT_AGE);
        assertThat(predicate.test(publication(noticePush, threshold))).isTrue();
        assertThat(predicate.test(publication(noticePush, threshold.plusSeconds(1)))).isFalse();
    }

    @Test
    void 다른_이벤트의_미완료_publication은_건드리지_않는다() {
        recovery.resubmitFailedDeliveries();

        Object logout = new UserLoggedOutEvent(7L, "11111111-1111-4111-8111-111111111111");
        assertThat(capturedPredicate().test(publication(logout, Instant.EPOCH))).isFalse();
    }

    @Test
    void 재제출이_실패해도_예외를_올리지_않아_다음_주기_실행이_이어진다() {
        willThrow(new IllegalStateException("db down"))
                .given(incompletePublications).resubmitIncompletePublications(any());

        assertThatCode(recovery::resubmitFailedDeliveries).doesNotThrowAnyException();
    }

    @SuppressWarnings("unchecked")
    private Predicate<EventPublication> capturedPredicate() {
        ArgumentCaptor<Predicate<EventPublication>> captor = ArgumentCaptor.forClass(Predicate.class);
        verify(incompletePublications).resubmitIncompletePublications(captor.capture());
        return captor.getValue();
    }

    private EventPublication publication(Object event, Instant publicationDate) {
        EventPublication publication = mock(EventPublication.class);
        given(publication.getEvent()).willReturn(event);
        given(publication.getPublicationDate()).willReturn(publicationDate);
        return publication;
    }
}
