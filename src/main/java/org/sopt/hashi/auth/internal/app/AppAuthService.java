package org.sopt.hashi.auth.internal.app;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;
import org.sopt.hashi.auth.AppDeviceLoggedOutEvent;
import org.sopt.hashi.auth.AppTokenResponse;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.UserAuthService.TokenPair;
import org.sopt.hashi.auth.internal.account.AuthAccountService;
import org.sopt.hashi.auth.internal.account.AuthProvider;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.JwtProperties;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.kakao.KakaoAppClient;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;

@Service
public class AppAuthService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final OnboardingTokenStore onboardingTokens;
    private final KakaoAppClient kakao;
    private final AuthAccountService accounts;
    private final JwtProvider jwt;
    private final JwtProperties properties;
    private final SessionTokenStore sessions;
    private final TokenBlacklist blacklist;
    private final ApplicationEventPublisher events;

    public AppAuthService(KakaoAppClient kakao, AuthAccountService accounts, JwtProvider jwt,
                          JwtProperties properties, SessionTokenStore sessions, TokenBlacklist blacklist,
                          OnboardingTokenStore onboardingTokens, ApplicationEventPublisher events) {
        this.onboardingTokens = onboardingTokens;
        this.kakao = kakao;
        this.accounts = accounts;
        this.jwt = jwt;
        this.properties = properties;
        this.sessions = sessions;
        this.blacklist = blacklist;
        this.events = events;
    }

    public AppLoginResponse login(String kakaoAccessToken) {
        Long kakaoId = kakao.verify(kakaoAccessToken);
        return loginVerifiedAccount(AuthProvider.KAKAO, kakaoId.toString());
    }

    AppLoginResponse loginVerifiedAccount(AuthProvider provider, String providerUserId) {
        Long userId = accounts.findUserId(provider, providerUserId).orElse(null);
        if (userId != null) {
            return new AppLoginResponse(true, startSession(userId), null);
        }
        if (provider == AuthProvider.APPLE) {
            var account = accounts.reserveApple(providerUserId);
            if (account.userId() != null) {
                return new AppLoginResponse(true, startSession(account.userId()), null);
            }
            return onboarding(-account.id());
        }
        return onboarding(Long.parseLong(providerUserId));
    }

    private AppLoginResponse onboarding(long actorId) {
        String token = jwt.createAppOnboardingToken(actorId);
        onboardingTokens.save(actorId, token);
        return new AppLoginResponse(false, null, token);
    }

    public AppTokenResponse startSession(long userId) {
        return startSession(userId, false);
    }

    AppTokenResponse startReviewSession(long userId) {
        return startSession(userId, true);
    }

    private AppTokenResponse startSession(long userId, boolean storeReview) {
        rejectBlocked(userId);
        String sid = UUID.randomUUID().toString();
        TokenPair tokens = appTokens(userId, sid, storeReview);
        sessions.save(userId, sid, "app", tokens.refreshToken());
        return response(tokens);
    }

    public AppTokenResponse reissue(String refreshToken) {
        var claims = appClaims(refreshToken, false);
        TokenPair tokens = appTokens(claims.subjectId(), claims.sid(), claims.storeReview());
        sessions.rotate(claims.subjectId(), claims.sid(), "app", refreshToken, tokens.refreshToken());
        return response(tokens);
    }

    public void logout(String refreshToken, UUID installationId) {
        if (installationId == null) {
            var claims = appClaims(refreshToken, false);
            sessions.revoke(claims.subjectId(), claims.sid(), "app", refreshToken);
            return;
        }

        var parsed = jwt.parseForAppLogout(refreshToken);
        var claims = requireAppClaims(parsed.claims(), false);
        sessions.revokeAppForDevice(claims.subjectId(), claims.sid(), refreshToken, parsed.expired());
        events.publishEvent(new AppDeviceLoggedOutEvent(claims.subjectId(), installationId, claims.sid()));
    }

    public WebviewCodeResponse issueCode(String accessToken, String challenge) {
        var claims = appClaims(accessToken, true);
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        sessions.issueCode(claims.subjectId(), claims.sid(), code, challenge, claims.storeReview());
        return new WebviewCodeResponse(code, 60);
    }

    public String exchange(String code, String verifier) {
        var bridge = sessions.findCode(code);
        Long userId = Long.valueOf(bridge.userId());
        rejectBlocked(userId);
        String sid = UUID.randomUUID().toString();
        String refresh = bridge.storeReview()
                ? jwt.createReviewRefreshToken(userId, sid, "web")
                : jwt.createSessionRefreshToken(userId, sid, "web");
        sessions.exchange(bridge, code, verifier, sid, refresh);
        return refresh;
    }

    private JwtProvider.JwtClaims appClaims(String token, boolean access) {
        return requireAppClaims(jwt.parse(token), access);
    }

    private JwtProvider.JwtClaims requireAppClaims(JwtProvider.JwtClaims claims, boolean access) {
        if (!claims.isApp() || claims.sid() == null || !AuthRoles.USER.equals(claims.role())
                || (access ? !claims.isAccessToken() : !claims.isRefreshToken())) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        rejectBlocked(claims.subjectId());
        return claims;
    }

    private void rejectBlocked(Long userId) {
        if (blacklist.isUserBlocked(userId)) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
    }

    private TokenPair appTokens(Long userId, String sid, boolean storeReview) {
        if (storeReview) {
            return new TokenPair(jwt.createReviewAccessToken(userId, sid, "app"),
                    jwt.createReviewRefreshToken(userId, sid, "app"));
        }
        return new TokenPair(jwt.createSessionAccessToken(userId, sid, "app"),
                jwt.createSessionRefreshToken(userId, sid, "app"));
    }

    private AppTokenResponse response(TokenPair tokens) {
        return new AppTokenResponse(tokens.accessToken(), tokens.refreshToken(),
                properties.accessTokenTtl().toSeconds(), properties.refreshTokenTtl().toSeconds());
    }

    /** 미가입자는 onboardingToken으로 가입 API를 호출하고, 회원은 tokens로 앱 세션을 시작한다. */
    public record AppLoginResponse(boolean registered, AppTokenResponse tokens,
                                   @JsonInclude(JsonInclude.Include.NON_NULL)
                                   String onboardingToken) {
        @Override public String toString() { return "AppLoginResponse[registered=" + registered + "]"; }
    }
    public record WebviewCodeResponse(String code, long expiresIn) {
        @Override public String toString() { return "WebviewCodeResponse[redacted]"; }
    }
}
