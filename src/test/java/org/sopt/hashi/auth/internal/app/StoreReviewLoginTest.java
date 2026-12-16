package org.sopt.hashi.auth.internal.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppTokenResponse;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.StoreReviewProperties;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.JwtProperties;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class StoreReviewLoginTest {
    private static final String PASSWORD = "test-only-random-pass";
    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(10);
    private static final String HASH = ENCODER.encode(PASSWORD);
    private static final JwtProperties JWT = new JwtProperties("test-secret-key-must-be-at-least-32-bytes-long",
            Duration.ofMinutes(30), Duration.ofDays(14), Duration.ofMinutes(5));
    private final StoreReviewProvisioner account = mock(StoreReviewProvisioner.class);
    private final AppAuthService sessions = mock(AppAuthService.class);
    private final StoreReviewLogin login = new StoreReviewLogin(
            new StoreReviewProperties(true, "demo", HASH), ENCODER, account, sessions);

    @Test
    void 인증된_심사자에게만_정해진_회원의_앱_세션을_발급한다() {
        when(account.prepare(true)).thenReturn(71L);
        var tokens = new AppTokenResponse("access", "refresh", 1800, 1209600);
        when(sessions.startReviewSession(71L)).thenReturn(tokens);
        var result = login.login("demo", PASSWORD);
        assertThat(result.registered()).isTrue();
        assertThat(result.tokens()).isEqualTo(tokens);
        assertThat(result.onboardingToken()).isNull();
        verify(account).prepare(true);
    }

    @Test
    void 아이디와_비밀번호_오류를_구분하지_않고_계정과_세션을_만들지_않는다() {
        for (String id : new String[]{"demo", "wrong"}) {
            assertThatThrownBy(() -> login.login(id, id.equals("demo") ? "wrong" : PASSWORD))
                    .isInstanceOfSatisfying(BusinessException.class,
                            ex -> assertThat(ex.getErrorCode()).isEqualTo(AuthErrorCode.INVALID_CREDENTIALS));
        }
        verifyNoInteractions(account, sessions);
    }

    @Test
    void 평문이나_빈_설정으로는_활성화할_수_없다() {
        assertThatThrownBy(() -> new StoreReviewProperties(true, "demo", PASSWORD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new StoreReviewProperties(true, " ", HASH))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 비활성_설정은_자격증명이_필요없고_설정_출력은_비밀값을_숨긴다() {
        assertThat(new StoreReviewProperties(false, null, null).enabled()).isFalse();
        assertThat(new StoreReviewProperties(true, "demo", HASH).toString()).doesNotContain("demo", HASH);
    }

    @Test
    void 회원_준비가_실패하면_세션을_발급하지_않는다() {
        when(account.prepare(true)).thenThrow(new BusinessException(AuthErrorCode.APP_AUTH_UNAVAILABLE));
        assertThatThrownBy(() -> login.login("demo", PASSWORD)).isInstanceOf(BusinessException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void 심사를_끄면_이미_발급한_앱과_웹_토큰도_거절하고_일반_회원은_유지한다() {
        var enabled = new JwtProvider(JWT, new StoreReviewProperties(true, "demo", HASH));
        var disabled = new JwtProvider(JWT);
        var sid = UUID.randomUUID().toString();
        for (String client : new String[]{"app", "web"}) {
            String access = enabled.createReviewAccessToken(71L, sid, client);
            String refresh = enabled.createReviewRefreshToken(71L, sid, client);
            assertThat(enabled.parse(access).storeReview()).isTrue();
            assertThat(enabled.parse(enabled.createSessionAccessToken(71L, sid, client)).storeReview()).isFalse();
            assertThat(enabled.parse(access).role()).isEqualTo(AuthRoles.USER);
            assertThatThrownBy(() -> disabled.parse(access)).isInstanceOf(BusinessException.class);
            assertThatThrownBy(() -> disabled.parse(refresh)).isInstanceOf(BusinessException.class);
            assertThat(disabled.parse(enabled.createSessionAccessToken(23L, sid, client)).subjectId()).isEqualTo(23L);
        }
    }

    @Test
    void 음수_애플_온보딩은_심사_회원이_아니다() {
        var jwt = new JwtProvider(JWT);
        assertThat(jwt.parse(jwt.createAppOnboardingToken(-71L)).isOnboardingToken()).isTrue();
    }
}
