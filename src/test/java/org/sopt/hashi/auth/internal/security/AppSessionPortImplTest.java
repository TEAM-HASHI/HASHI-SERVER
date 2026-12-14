package org.sopt.hashi.auth.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppSessionPort.AppSession;
import org.sopt.hashi.auth.internal.app.AppAuthService;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

class AppSessionPortImplTest {

    private final AppSessionPortImpl sessions = new AppSessionPortImpl(
            mock(AppAuthService.class), mock(SessionTokenStore.class));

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

    private void authenticate(MemberPrincipal principal, String role) {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, List.of(new SimpleGrantedAuthority(role))));
    }
}
