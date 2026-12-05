package org.sopt.hashi.notification.internal.recovery;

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
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.sopt.hashi.user.UserWithdrawnEvent;
import org.springframework.modulith.events.EventPublication;
import org.springframework.modulith.events.IncompleteEventPublications;

class LogoutEventPublicationRecoveryTest {

    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-28T09:00:00Z"), ZoneOffset.UTC);
    private static final UserLoggedOutEvent LOGOUT =
            new UserLoggedOutEvent(7L, "11111111-1111-4111-8111-111111111111");

    private final IncompleteEventPublications incompletePublications = mock(IncompleteEventPublications.class);
    private final LogoutEventPublicationRecovery recovery =
            new LogoutEventPublicationRecovery(incompletePublications, CLOCK);

    @Test
    void 기동_시_로그아웃_이벤트의_미완료_publication만_나이와_무관하게_재제출한다() {
        recovery.resubmitOnStartup();

        Predicate<EventPublication> predicate = capturedPredicate();
        assertThat(predicate.test(publication(LOGOUT, Instant.now(CLOCK)))).isTrue();
        assertThat(predicate.test(publication(new UserWithdrawnEvent(7L), Instant.now(CLOCK)))).isFalse();
    }

    @Test
    void 주기_실행은_기준_시간보다_오래된_publication만_재제출한다() {
        recovery.resubmitOldPublications();

        Predicate<EventPublication> predicate = capturedPredicate();
        Instant threshold = Instant.now(CLOCK).minus(LogoutEventPublicationRecovery.RESUBMIT_AGE);
        assertThat(predicate.test(publication(LOGOUT, threshold))).isTrue();
        assertThat(predicate.test(publication(LOGOUT, threshold.plusSeconds(1)))).isFalse();
    }

    @Test
    void 기동_시_재제출이_실패해도_예외를_올리지_않는다() {
        willThrow(new IllegalStateException("db down"))
                .given(incompletePublications).resubmitIncompletePublications(any());

        assertThatCode(recovery::resubmitOnStartup).doesNotThrowAnyException();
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
