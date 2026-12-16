package org.sopt.hashi.auth.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppSessionPort.AppSession;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class AppSessionPortImplTest {

    private final SessionTokenStore tokens = mock(SessionTokenStore.class);
    private final AppSessionPortImpl sessions = new AppSessionPortImpl(tokens);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void 앱_회원의_인증에서만_현재_앱_세션을_반환한다() {
        authenticate(new MemberPrincipal(7L, "sid"), AuthRoles.USER);
        assertThat(sessions.currentAppSession()).contains(new AppSession(7L, "sid"));

        authenticate(new MemberPrincipal(7L), AuthRoles.USER);
        assertThat(sessions.currentAppSession()).isEmpty();

        authenticate(new MemberPrincipal(9L, "sid"), AuthRoles.ADMIN);
        assertThat(sessions.currentAppSession()).isEmpty();
    }

    @Test
    void 심사_앱과_연결된_웹만_같은_범위를_사용한다() {
        when(tokens.isActiveApp(7L, "first")).thenReturn(true);
        when(tokens.isActiveApp(7L, "second")).thenReturn(true);
        when(tokens.webSessionParent(7L, "web")).thenReturn("first");
        authenticate(new MemberPrincipal(7L, "first", true, null), AuthRoles.USER);
        String scope = sessions.requireStoreReviewScope();
        authenticate(new MemberPrincipal(7L, null, true, "web"), AuthRoles.USER);
        assertThat(sessions.requireStoreReviewScope()).isEqualTo(scope);
        assertThat(sessions.currentAppSession()).isEmpty();
        authenticate(new MemberPrincipal(7L, "second", true, null), AuthRoles.USER);
        assertThat(sessions.requireStoreReviewScope()).isNotEqualTo(scope);
    }

    @Test
    void 일반_회원이나_끊긴_심사_세션은_거절한다() {
        authenticate(new MemberPrincipal(7L, "app"), AuthRoles.USER);
        assertThatThrownBy(sessions::requireStoreReviewScope).isInstanceOf(BusinessException.class);
        authenticate(new MemberPrincipal(7L, "app", true, null), AuthRoles.USER);
        assertThatThrownBy(sessions::requireStoreReviewScope).isInstanceOf(BusinessException.class);
        authenticate(new MemberPrincipal(7L, null, true, "web"), AuthRoles.USER);
        assertThatThrownBy(sessions::requireStoreReviewScope).isInstanceOf(BusinessException.class);
    }

    private void authenticate(MemberPrincipal principal, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(role))));
    }
}
