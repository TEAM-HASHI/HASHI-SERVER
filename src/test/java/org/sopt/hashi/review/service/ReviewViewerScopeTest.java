package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.user.UserPort;

class ReviewViewerScopeTest {

    private final CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
    private final UserPort userPort = mock(UserPort.class);
    private final ReviewViewerScope scope = new ReviewViewerScope(currentUserProvider, userPort);

    @Test
    void 비회원은_차단_제외_없이_조회한다() {
        given(currentUserProvider.isAuthenticatedUser()).willReturn(false);

        var viewer = scope.current();

        assertThat(viewer.isMember()).isFalse();
        assertThat(viewer.hiddenAuthorIds()).isEmpty();
        verify(currentUserProvider, never()).currentUserId();
        verifyNoInteractions(userPort);
    }

    @Test
    void 회원은_양방향_차단_관계의_작성자를_숨긴다() {
        given(currentUserProvider.isAuthenticatedUser()).willReturn(true);
        given(currentUserProvider.currentUserId()).willReturn(7L);
        given(userPort.findBlockRelatedUserIds(7L)).willReturn(Set.of(3L, 9L));

        var viewer = scope.current();

        assertThat(viewer.id()).isEqualTo(7L);
        assertThat(viewer.canSee(3L)).isFalse();
        assertThat(viewer.canSee(9L)).isFalse();
        assertThat(viewer.canSee(4L)).isTrue();
    }
}
