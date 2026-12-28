package org.sopt.hashi.auth.internal.onboarding;

import jakarta.servlet.http.HttpServletResponse;
import java.util.UUID;
import org.sopt.hashi.auth.AppTokenResponse;
import org.sopt.hashi.auth.OnboardingSessions;
import org.sopt.hashi.auth.internal.app.AppAuthService;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.jwt.OnboardingPrincipal;
import org.sopt.hashi.auth.internal.security.CookieUtil;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

@Service
public class OnboardingJwtIssuer implements OnboardingSessions {
    private final AppAuthService app;
    private final JwtProvider jwt;
    private final SessionTokenStore sessions;
    private final OnboardingTokenStore onboarding;
    private final CookieUtil cookies;

    public OnboardingJwtIssuer(AppAuthService app, JwtProvider jwt, SessionTokenStore sessions,
                               OnboardingTokenStore onboarding, CookieUtil cookies) {
        this.app = app;
        this.jwt = jwt;
        this.sessions = sessions;
        this.onboarding = onboarding;
        this.cookies = cookies;
    }

    @Override
    public AppTokenResponse complete(long userId, HttpServletResponse response) {
        var auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !(auth.getPrincipal() instanceof OnboardingPrincipal principal)) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        onboarding.consume(principal.actorId());
        if (principal.app()) {
            return app.startSession(userId);
        }
        String sid = UUID.randomUUID().toString();
        String access = jwt.createSessionAccessToken(userId, sid, "web");
        String refresh = jwt.createSessionRefreshToken(userId, sid, "web");
        sessions.save(userId, sid, "web", refresh);
        response.setHeader(HttpHeaders.AUTHORIZATION, "Bearer " + access);
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.createRefreshTokenCookie(refresh).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.expireSignupTokenCookie().toString());
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.expireLegacySignupTokenCookie().toString());
        return null;
    }
}
