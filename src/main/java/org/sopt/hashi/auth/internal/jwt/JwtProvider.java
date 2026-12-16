package org.sopt.hashi.auth.internal.jwt;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.auth.internal.StoreReviewProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * JWT 발급·검증. access/refresh를 type 클레임으로 구분하고, role 클레임에 권한(ROLE_USER 등)을 담는다.
 * 임시 권한 토큰(예: 온보딩 ROLE_ONBOARDING)도 같은 구조로 확장할 수 있다.
 */
@Component
public class JwtProvider {

    public static final String TYPE_ACCESS = "access";
    public static final String TYPE_REFRESH = "refresh";
    public static final String TYPE_ONBOARDING = "onboarding";

    private static final String CLAIM_ROLE = "role";
    private static final String CLAIM_TYPE = "type";

    private final SecretKey secretKey;
    private final JwtProperties properties;

    // 이전 서버가 심사 토큰을 일반 회원으로 인식하지 않도록 서명된 role도 구분한다.
    private static final String REVIEW_ROLE = "ROLE_STORE_REVIEW";
    private final boolean reviewEnabled;

    public JwtProvider(JwtProperties properties) {
        this(properties, new StoreReviewProperties(false, null, null));
    }

    @Autowired
    public JwtProvider(JwtProperties properties, StoreReviewProperties review) {
        this.reviewEnabled = review.enabled();
        this.properties = properties;
        this.secretKey = Keys.hmacShaKeyFor(properties.secret().getBytes(StandardCharsets.UTF_8));
    }

    public String createAccessToken(Long userId, String role) {
        return createToken(userId, role, TYPE_ACCESS, properties.accessTokenTtl());
    }

    /** 리프레시도 JWT로 발급(userId 식별용). 유효성은 RefreshTokenStore의 현재 토큰 대조로 판정한다. */
    public String createRefreshToken(Long userId, String role) {
        return createToken(userId, role, TYPE_REFRESH, properties.refreshTokenTtl());
    }

    public String createSessionAccessToken(Long userId, String sid, String client) {
        return createToken(userId, AuthRoles.USER, TYPE_ACCESS, properties.accessTokenTtl(), sid, client);
    }

    public String createSessionRefreshToken(Long userId, String sid, String client) {
        return createToken(userId, AuthRoles.USER, TYPE_REFRESH, properties.refreshTokenTtl(), sid, client);
    }

    public String createReviewAccessToken(long userId, String sid, String client) {
        return createToken(userId, REVIEW_ROLE, TYPE_ACCESS, properties.accessTokenTtl(), sid, client);
    }

    public String createReviewRefreshToken(long userId, String sid, String client) {
        return createToken(userId, REVIEW_ROLE, TYPE_REFRESH, properties.refreshTokenTtl(), sid, client);
    }

    /**
     * 기존 웹 카카오 가입용 토큰. subject는 카카오 ID다.
     * 유효성은 OnboardingTokenStore의 현재 토큰 대조로 판정하고, 온보딩 API에만 접근 가능하다(ROLE_ONBOARDING).
     */
    public String createOnboardingToken(Long kakaoId) {
        return createToken(kakaoId, AuthRoles.ONBOARDING, TYPE_ONBOARDING, properties.onboardingTokenTtl());
    }

    public String createAppOnboardingToken(long actorId) {
        return createToken(actorId, AuthRoles.ONBOARDING, TYPE_ONBOARDING, properties.onboardingTokenTtl(), null, "app");
    }

    /** 서명·만료 검증 후 클레임을 파싱한다. 만료는 EXPIRED_TOKEN, 그 외 위변조·형식 오류는 INVALID_TOKEN. */
    public JwtClaims parse(String token) {
        return parse(token, false).claims();
    }

    public LogoutClaims parseForAppLogout(String token) {
        return parse(token, true);
    }

    private LogoutClaims parse(String token, boolean allowExpired) {
        try {
            try {
                Claims claims = Jwts.parser().verifyWith(secretKey).build().parseSignedClaims(token).getPayload();
                return new LogoutClaims(readClaims(claims), false);
            } catch (ExpiredJwtException e) {
                if (!allowExpired) {
                    throw new BusinessException(AuthErrorCode.EXPIRED_TOKEN, e);
                }
                Claims claims = e.getClaims();
                Date notBefore = claims.getNotBefore();
                if (notBefore != null && notBefore.after(new Date())) {
                    throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
                }
                return new LogoutClaims(readClaims(claims), true);
            }
        } catch (JwtException | IllegalArgumentException e) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN, e);
        }
    }

    private JwtClaims readClaims(Claims claims) {
        String role = claims.get(CLAIM_ROLE, String.class);
        String type = claims.get(CLAIM_TYPE, String.class);
        if (role == null || type == null) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        String sid = claims.get("sid", String.class);
        String client = claims.get("client", String.class);
        if ((sid != null && !sid.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}"))
                || (client != null && !"app".equals(client) && !"web".equals(client))
                || ("app".equals(client) && sid == null && !TYPE_ONBOARDING.equals(type))) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        long subject = Long.parseLong(claims.getSubject());
        if (TYPE_ONBOARDING.equals(type) && (!AuthRoles.ONBOARDING.equals(role) || subject == 0
                || (subject < 0 && !"app".equals(client)))) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        boolean review = REVIEW_ROLE.equals(role);
        if (review) {
            if (!reviewEnabled || subject <= 0 || sid == null || client == null) {
                throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
            }
            role = AuthRoles.USER;
        } else if (AuthRoles.USER.equals(role) && subject <= 0) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        return new JwtClaims(subject, role, type, sid, client, claims.getId(), review);
    }

    private String createToken(Long userId, String role, String type, Duration ttl) {
        return createToken(userId, role, type, ttl, null, null);
    }

    private String createToken(Long userId, String role, String type, Duration ttl, String sid, String client) {
        if (REVIEW_ROLE.equals(role) && (!reviewEnabled || userId <= 0 || sid == null || client == null)) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        Date now = new Date();
        return Jwts.builder()
                // 만료(exp)가 초 단위라 같은 초에 발급된 토큰이 동일 문자열이 될 수 있다 —
                // 회전·재사용 감지가 무력화되지 않도록 jti로 토큰별 유일성을 보장한다
                .id(UUID.randomUUID().toString())
                .subject(String.valueOf(userId))
                .claim(CLAIM_ROLE, role)
                .claim(CLAIM_TYPE, type)
                .claim("sid", sid)
                .claim("client", client)
                .issuedAt(now)
                .expiration(new Date(now.getTime() + ttl.toMillis()))
                .signWith(secretKey)
                .compact();
    }

    /** access/refresh의 subject는 회원 ID이고, 가입 토큰의 subject는 OnboardingPrincipal의 actorId다. */
    public record JwtClaims(Long subjectId, String role, String type, String sid, String client, String tokenId,
                            boolean storeReview) {

        public JwtClaims(Long subjectId, String role, String type, String sid, String client) {
            this(subjectId, role, type, sid, client, null, false);
        }

        public JwtClaims(Long subjectId, String role, String type) {
            this(subjectId, role, type, null, null);
        }

        public boolean isApp() {
            return "app".equals(client);
        }

        public boolean isAccessToken() {
            return TYPE_ACCESS.equals(type);
        }

        public boolean isRefreshToken() {
            return TYPE_REFRESH.equals(type);
        }

        public boolean isOnboardingToken() {
            return TYPE_ONBOARDING.equals(type);
        }
    }

    public record LogoutClaims(JwtClaims claims, boolean expired) { }
}
