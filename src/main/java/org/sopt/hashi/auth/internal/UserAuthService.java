package org.sopt.hashi.auth.internal;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.auth.internal.token.RefreshTokenStore;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.kakao.KakaoOAuthClient;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.account.AuthProvider;
import org.sopt.hashi.auth.internal.account.AuthAccountService;

import lombok.extern.slf4j.Slf4j;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.stereotype.Service;
import java.util.UUID;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;

/**
 * 유저 인증 오케스트레이션 — 카카오 로그인(가입 여부 판정·토큰 발급)·재발급(회전)·로그아웃(리프레시 폐기).
 */
@Slf4j
@Service
public class UserAuthService {

    private final KakaoOAuthClient kakaoOAuthClient;
    private final AuthAccountService authAccountService;
    private final JwtProvider jwtProvider;
    private final RefreshTokenStore refreshTokenStore;
    private final OnboardingTokenStore onboardingTokenStore;
    private final TokenBlacklist tokenBlacklist;
    private final SessionTokenStore sessionTokenStore;
    private final LogoutEventPublisher logoutEventPublisher;

    public UserAuthService(KakaoOAuthClient kakaoOAuthClient,
                           AuthAccountService authAccountService,
                           JwtProvider jwtProvider,
                           RefreshTokenStore refreshTokenStore,
                           OnboardingTokenStore onboardingTokenStore,
                           TokenBlacklist tokenBlacklist, SessionTokenStore sessionTokenStore,
                           LogoutEventPublisher logoutEventPublisher) {
        this.kakaoOAuthClient = kakaoOAuthClient;
        this.authAccountService = authAccountService;
        this.jwtProvider = jwtProvider;
        this.refreshTokenStore = refreshTokenStore;
        this.onboardingTokenStore = onboardingTokenStore;
        this.tokenBlacklist = tokenBlacklist;
        this.sessionTokenStore = sessionTokenStore;
        this.logoutEventPublisher = logoutEventPublisher;
    }

    /** 카카오 인가코드로 로그인한다. 회원이면 정식 토큰, 비회원이면 온보딩 임시 토큰을 발급한다. */
    public KakaoLoginResult kakaoLogin(String authorizationCode) {
        Long kakaoId = kakaoOAuthClient.fetchKakaoId(authorizationCode);
        return authAccountService.findUserId(AuthProvider.KAKAO, String.valueOf(kakaoId))
                .map(this::issueMemberTokens)
                .orElseGet(() -> issueOnboardingToken(kakaoId));
    }

    /** 리프레시 쿠키로 토큰을 재발급한다. 회전 시 재사용이 감지되면 세션이 무효화되고, 탈퇴 회원은 거부된다. */
    public TokenPair reissue(String presentedRefreshToken) {
        JwtProvider.JwtClaims claims = jwtProvider.parse(presentedRefreshToken);
        if (!claims.isRefreshToken() || claims.isApp()) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        rejectIfBlacklisted(claims);
        if (AuthRoles.USER.equals(claims.role())) {
            String sid = claims.sid() == null ? UUID.randomUUID().toString() : claims.sid();
            TokenPair tokens = claims.storeReview()
                    ? new TokenPair(jwtProvider.createReviewAccessToken(claims.subjectId(), sid, "web"),
                            jwtProvider.createReviewRefreshToken(claims.subjectId(), sid, "web"))
                    : createSessionTokens(claims.subjectId(), sid, "web");
            if (claims.sid() == null) {
                sessionTokenStore.migrate(claims.subjectId(), sid, presentedRefreshToken, tokens.refreshToken());
            } else {
                sessionTokenStore.rotate(claims.subjectId(), sid, "web", presentedRefreshToken, tokens.refreshToken());
            }
            return tokens;
        }
        String newRefreshToken = jwtProvider.createRefreshToken(claims.subjectId(), claims.role());
        refreshTokenStore.rotate(claims.role(), claims.subjectId(), presentedRefreshToken, newRefreshToken);
        String newAccessToken = jwtProvider.createAccessToken(claims.subjectId(), claims.role());
        return new TokenPair(newAccessToken, newRefreshToken);
    }

    /**
     * 리프레시 쿠키로 로그아웃한다 — 유저 리프레시 토큰만 수용하고 세션(리프레시)을 폐기한다.
     * 액세스 토큰은 무상태 JWT라 만료까지 유효하다(블랙리스트는 탈퇴 소관 — auth.md §3).
     *
     * @param installationId 로그아웃한 기기의 설치 ID. 있으면 세션 폐기 후 로그아웃 이벤트로 알리고, 없으면(null) 알리지 않는다
     */
    public void logout(String presentedRefreshToken, String installationId) {
        JwtProvider.JwtClaims claims = jwtProvider.parse(presentedRefreshToken);
        if (!claims.isRefreshToken() || !AuthRoles.USER.equals(claims.role()) || claims.isApp()) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        if (claims.sid() == null) {
            refreshTokenStore.revoke(AuthRoles.USER, claims.subjectId());
            logoutEventPublisher.publish(claims.subjectId(), installationId);
            return;
        }
        String appSessionId = LogoutEventPublisher.identifiesDevice(installationId)
                ? sessionTokenStore.webSessionParent(claims.subjectId(), claims.sid()) : null;
        sessionTokenStore.revoke(claims.subjectId(), claims.sid(), "web", presentedRefreshToken);
        logoutEventPublisher.publish(claims.subjectId(), installationId, appSessionId);
    }

    /**
     * 블랙리스트에 오른 회원(현재는 탈퇴) 차단 — 탈퇴 처리 중 다른 기기에서 로그인해 받은 리프레시 토큰이 Redis에
     * 남아 있어도, 블랙리스트 TTL(리프레시 만료시간) 동안 재발급을 거부해 새 액세스 토큰이 나가지 않게 한다.
     */
    private void rejectIfBlacklisted(JwtProvider.JwtClaims claims) {
        if (AuthRoles.USER.equals(claims.role()) && tokenBlacklist.isUserBlocked(claims.subjectId())) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
    }

    private KakaoLoginResult issueMemberTokens(Long userId) {
        if (tokenBlacklist.isUserBlocked(userId)) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        String sid = UUID.randomUUID().toString();
        TokenPair tokens = createSessionTokens(userId, sid, "web");
        sessionTokenStore.save(userId, sid, "web", tokens.refreshToken());
        log.atInfo().addKeyValue("event", "auth_login").log("카카오 로그인 성공. userId={}", userId);
        return KakaoLoginResult.member(tokens);
    }

    private TokenPair createSessionTokens(Long userId, String sid, String client) {
        return new TokenPair(jwtProvider.createSessionAccessToken(userId, sid, client),
                jwtProvider.createSessionRefreshToken(userId, sid, client));
    }

    private KakaoLoginResult issueOnboardingToken(Long kakaoId) {
        String onboardingToken = jwtProvider.createOnboardingToken(kakaoId);
        onboardingTokenStore.save(kakaoId, onboardingToken);
        return KakaoLoginResult.onboardingRequired(onboardingToken);
    }

    /** 정식 토큰 쌍 — access는 Authorization 헤더, refresh는 HttpOnly 쿠키로 내린다. */
    public record TokenPair(String accessToken, String refreshToken) {
        @Override public String toString() { return "TokenPair[redacted]"; }
    }

    public record KakaoLoginResult(boolean registered, TokenPair tokens, String onboardingToken) {

        static KakaoLoginResult member(TokenPair tokens) {
            return new KakaoLoginResult(true, tokens, null);
        }

        static KakaoLoginResult onboardingRequired(String onboardingToken) {
            return new KakaoLoginResult(false, null, onboardingToken);
        }
    }
}
