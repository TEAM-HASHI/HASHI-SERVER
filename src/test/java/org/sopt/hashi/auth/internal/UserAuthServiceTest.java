package org.sopt.hashi.auth.internal;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.auth.internal.token.RefreshTokenStore;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.kakao.KakaoOAuthClient;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.account.AuthProvider;
import org.sopt.hashi.auth.internal.account.AuthAccountService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.mockito.ArgumentCaptor;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.jwt.JwtProvider.JwtClaims;
import org.sopt.hashi.auth.internal.UserAuthService.TokenPair;
import org.sopt.hashi.shared.error.BusinessException;

/**
 * 보안 크리티컬: 재발급은 리프레시 토큰으로만 가능하고(권한 상승 차단), 매 재발급마다 회전(rotate)이 일어나야 한다.
 * 로그아웃은 유저 리프레시 토큰만 수용하고(어드민·액세스 토큰 거부) 세션을 폐기(revoke)해야 한다.
 */
class UserAuthServiceTest {

    private final KakaoOAuthClient kakaoOAuthClient = Mockito.mock(KakaoOAuthClient.class);
    private final AuthAccountService authAccountService = Mockito.mock(AuthAccountService.class);
    private final JwtProvider jwtProvider = Mockito.mock(JwtProvider.class);
    private final RefreshTokenStore refreshTokenStore = Mockito.mock(RefreshTokenStore.class);
    private final OnboardingTokenStore onboardingTokenStore = Mockito.mock(OnboardingTokenStore.class);
    private final TokenBlacklist tokenBlacklist = Mockito.mock(TokenBlacklist.class);
    private final org.sopt.hashi.auth.internal.token.SessionTokenStore sessions =
            Mockito.mock(org.sopt.hashi.auth.internal.token.SessionTokenStore.class);

    private final org.sopt.hashi.auth.internal.LogoutEventPublisher logoutEvents = Mockito.mock(org.sopt.hashi.auth.internal.LogoutEventPublisher.class);

    private final UserAuthService service = new UserAuthService(
            kakaoOAuthClient, authAccountService, jwtProvider, refreshTokenStore, onboardingTokenStore,
            tokenBlacklist, sessions, logoutEvents);

    @Test
    void 새_웹_토큰은_자기_세션만_회전한다() {
        given(jwtProvider.parse("old")).willReturn(new JwtClaims(7L, AuthRoles.USER,
                JwtProvider.TYPE_REFRESH, "sid", "web"));
        given(jwtProvider.createSessionRefreshToken(7L, "sid", "web")).willReturn("new");
        given(jwtProvider.createSessionAccessToken(7L, "sid", "web")).willReturn("access");
        service.reissue("old");
        verify(sessions).rotate(7L, "sid", "web", "old", "new");
        service.logout("old", null);
        verify(sessions).revoke(7L, "sid", "web", "old");
    }

    @Test
    void 앱_토큰은_기존_웹_재발급과_로그아웃에서_거절한다() {
        given(jwtProvider.parse("app")).willReturn(new JwtClaims(7L, AuthRoles.USER,
                JwtProvider.TYPE_REFRESH, "sid", "app"));
        assertThatThrownBy(() -> service.reissue("app")).isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> service.logout("app", null)).isInstanceOf(BusinessException.class);
        Mockito.verifyNoInteractions(sessions, refreshTokenStore);
    }

    @Test
    void 관리자_재발급은_기존_별도_키를_유지한다() {
        given(jwtProvider.parse("admin")).willReturn(new JwtClaims(7L, AuthRoles.ADMIN, JwtProvider.TYPE_REFRESH));
        given(jwtProvider.createRefreshToken(7L, AuthRoles.ADMIN)).willReturn("new-admin");
        service.reissue("admin");
        verify(refreshTokenStore).rotate(AuthRoles.ADMIN, 7L, "admin", "new-admin");
        Mockito.verifyNoInteractions(sessions);
    }

    @Test
    @DisplayName("재발급 시 리프레시를 회전(rotate)한다 — 재사용 감지가 걸리도록 매번 교체")
    void 재발급_회전() {
        given(jwtProvider.parse("oldRefresh"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_REFRESH));
        given(jwtProvider.createSessionRefreshToken(eq(7L), anyString(), eq("web"))).willReturn("newRefresh");
        given(jwtProvider.createSessionAccessToken(eq(7L), anyString(), eq("web"))).willReturn("newAccess");

        TokenPair pair = service.reissue("oldRefresh");

        assertThat(pair.refreshToken()).isEqualTo("newRefresh");
        var accessSid = ArgumentCaptor.forClass(String.class);
        var refreshSid = ArgumentCaptor.forClass(String.class);
        var storedSid = ArgumentCaptor.forClass(String.class);
        verify(jwtProvider).createSessionAccessToken(eq(7L), accessSid.capture(), eq("web"));
        verify(jwtProvider).createSessionRefreshToken(eq(7L), refreshSid.capture(), eq("web"));
        verify(sessions).migrate(eq(7L), storedSid.capture(), eq("oldRefresh"), eq("newRefresh"));
        assertThat(storedSid.getValue()).isNotBlank().isEqualTo(accessSid.getValue())
                .isEqualTo(refreshSid.getValue());
    }

    @Test
    @DisplayName("액세스·온보딩 등 리프레시가 아닌 토큰으로 재발급하면 INVALID_TOKEN으로 거부하고 회전하지 않는다")
    void 재발급_리프레시아님_거부() {
        given(jwtProvider.parse("accessToken"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_ACCESS));

        assertThatThrownBy(() -> service.reissue("accessToken"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.INVALID_TOKEN);
        verify(refreshTokenStore, never()).rotate(any(), any(), any(), any());
    }

    @Test
    @DisplayName("탈퇴(블랙리스트) 회원의 리프레시 토큰으로 재발급하면 INVALID_TOKEN으로 거부하고 회전하지 않는다")
    void 재발급_탈퇴_회원_거부() {
        given(jwtProvider.parse("withdrawnRefresh"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_REFRESH));
        given(tokenBlacklist.isUserBlocked(7L)).willReturn(true);

        assertThatThrownBy(() -> service.reissue("withdrawnRefresh"))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.INVALID_TOKEN);
        verify(refreshTokenStore, never()).rotate(any(), any(), any(), any());
    }

    @Test
    @DisplayName("로그아웃 시 유저 리프레시 세션을 폐기(revoke)한다 — 이후 재발급은 세션 부재로 거부된다")
    void 로그아웃_세션_폐기() {
        given(jwtProvider.parse("userRefresh"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_REFRESH));

        service.logout("userRefresh", null);

        verify(refreshTokenStore).revoke(AuthRoles.USER, 7L);
    }

    @Test
    @DisplayName("로그아웃 시 세션을 폐기한 뒤 로그아웃한 회원과 기기를 이벤트 발행기로 넘긴다")
    void 로그아웃_이벤트_발행() {
        given(jwtProvider.parse("userRefresh"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_REFRESH));

        service.logout("userRefresh", "11111111-1111-4111-8111-111111111111");

        org.mockito.InOrder order = Mockito.inOrder(refreshTokenStore, logoutEvents);
        order.verify(refreshTokenStore).revoke(AuthRoles.USER, 7L);
        order.verify(logoutEvents).publish(7L, "11111111-1111-4111-8111-111111111111");
    }

    @Test
    void 웹뷰_로그아웃_이벤트에는_부모_앱_세션을_담는다() {
        String installationId = "11111111-1111-4111-8111-111111111111";
        String webSid = "22222222-2222-4222-8222-222222222222";
        String appSid = "33333333-3333-4333-8333-333333333333";
        Mockito.when(jwtProvider.parse("webRefresh")).thenReturn(
                new JwtProvider.JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_REFRESH, webSid, "web"));
        Mockito.when(sessions.webSessionParent(7L, webSid)).thenReturn(appSid);

        service.logout("webRefresh", installationId);

        var order = Mockito.inOrder(sessions, logoutEvents);
        order.verify(sessions).revoke(7L, webSid, "web", "webRefresh");
        order.verify(logoutEvents).publish(7L, installationId, appSid);
    }

    @Test
    @DisplayName("거부된 로그아웃은 이벤트를 발행하지 않는다")
    void 거부된_로그아웃_이벤트_미발행() {
        given(jwtProvider.parse("adminRefresh"))
                .willReturn(new JwtClaims(1L, AuthRoles.ADMIN, JwtProvider.TYPE_REFRESH));

        assertThatThrownBy(() -> service.logout("adminRefresh", "11111111-1111-4111-8111-111111111111"))
                .isInstanceOf(BusinessException.class);

        Mockito.verifyNoInteractions(logoutEvents);
    }

    @Test
    @DisplayName("어드민 리프레시 토큰으로 로그아웃하면 INVALID_TOKEN으로 거부하고 세션을 폐기하지 않는다")
    void 로그아웃_어드민_리프레시_거부() {
        given(jwtProvider.parse("adminRefresh"))
                .willReturn(new JwtClaims(7L, AuthRoles.ADMIN, JwtProvider.TYPE_REFRESH));

        assertThatThrownBy(() -> service.logout("adminRefresh", null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.INVALID_TOKEN);
        verify(refreshTokenStore, never()).revoke(any(), any());
    }

    @Test
    @DisplayName("액세스 토큰으로 로그아웃하면 INVALID_TOKEN으로 거부하고 세션을 폐기하지 않는다")
    void 로그아웃_액세스_토큰_거부() {
        given(jwtProvider.parse("accessToken"))
                .willReturn(new JwtClaims(7L, AuthRoles.USER, JwtProvider.TYPE_ACCESS));

        assertThatThrownBy(() -> service.logout("accessToken", null))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.INVALID_TOKEN);
        verify(refreshTokenStore, never()).revoke(any(), any());
    }
}
