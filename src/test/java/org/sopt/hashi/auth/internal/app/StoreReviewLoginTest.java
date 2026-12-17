package org.sopt.hashi.auth.internal.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppTokenResponse;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.StoreReviewProperties;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class StoreReviewLoginTest {
    private static final String PASSWORD = "test-only-random-pass";
    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(10);
    private static final String HASH = ENCODER.encode(PASSWORD);
    private final StoreReviewProvisioner account = mock(StoreReviewProvisioner.class);
    private final AppAuthService sessions = mock(AppAuthService.class);
    private final StoreReviewLogin login = new StoreReviewLogin(
            new StoreReviewProperties(true, "demo", HASH), ENCODER, account, sessions);

    @Test
    void 인증된_심사자에게만_정해진_회원의_앱_세션을_발급한다() {
        when(account.prepare(true)).thenReturn(71L);
        var tokens = new AppTokenResponse("access", "refresh", 1800, 1209600);
        when(sessions.startSession(71L)).thenReturn(tokens);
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
    void 가입이_경합하면_먼저_연결된_회원으로_로그인한다() {
        when(account.prepare(true)).thenThrow(new DataIntegrityViolationException("duplicate"));
        when(account.prepare(false)).thenReturn(71L);
        var tokens = new AppTokenResponse("access", "refresh", 1800, 1209600);
        when(sessions.startSession(71L)).thenReturn(tokens);
        assertThat(login.login("demo", PASSWORD).tokens()).isEqualTo(tokens);
    }

    @Test
    void 비밀번호가_문자_수_제한_이내여도_BCrypt의_바이트_한도를_넘으면_거절한다() {
        assertThatThrownBy(() -> login.login("demo", "가".repeat(25)))
                .hasFieldOrPropertyWithValue("errorCode", AuthErrorCode.INVALID_CREDENTIALS);
        verifyNoInteractions(account, sessions);
    }
}
