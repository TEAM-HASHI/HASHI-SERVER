package org.sopt.hashi.auth.internal.security;
import org.sopt.hashi.auth.internal.StoreReviewProperties;
import org.sopt.hashi.auth.internal.kakao.KakaoProperties;
import org.sopt.hashi.auth.internal.jwt.JwtProperties;

import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpMethod;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 인증 강제는 이 필터 체인이 전담한다(도메인 모듈은 인증 로직을 갖지 않는다 — auth.md §1).
 * 무상태(JWT) 세션·어드민 ROLE 요구·공개 경로(permitAll)·401/403 봉투 응답을 구성한다.
 */
@Configuration
@EnableWebSecurity
@EnableConfigurationProperties({JwtProperties.class, StoreReviewProperties.class, KakaoProperties.class, CorsProperties.class,
        org.sopt.hashi.auth.internal.kakao.KakaoAppProperties.class})
public class SecurityConfig {

    private static final String ONBOARDING_PATH = "/api/v1/users/onboarding";
    /** 닉네임·연락처·이메일 중복 확인 — 온보딩 폼(임시 토큰)과 내 정보 수정 화면(회원)이 함께 쓴다. 어드민은 제외. */
    private static final String PROFILE_AVAILABILITY_PATH = "/api/v1/users/availability";
    /** 내 인증 정보 조회 — /api/v1/auth/**(permitAll) 아래에 있지만 인증이 필요해 예외로 먼저 매칭한다. */
    static final String AUTH_ME_PATH = "/api/v1/auth/me";
    static final String WEBVIEW_CODE_PATH = "/api/v1/auth/webview/code";
    /** presigned URL 발급 — 온보딩(프로필 사진 업로드) 단계에서도 필요해 임시 권한까지 허용한다. */
    private static final String UPLOAD_PATH = "/api/v1/uploads/**";
    /** 매거진 좋아요 — /api/v1/magazines/**(permitAll) 아래에 있지만 회원 전용이라 예외로 먼저 매칭한다. */
    static final String MAGAZINE_LIKE_PATH = "/api/v1/magazines/*/likes";
    /** 상태를 가진 신규 이미지 업로드 — purpose별 세부 인가는 media Service가 담당한다. */
    static final String MEDIA_PATH = "/api/v1/media/**";
    /**
     * 식당 컬렉션 공유 열람(#216) — 공개 컬렉션의 상세·저장 식당 목록은 비로그인도 GET할 수 있다.
     * 목록(/api/v1/collections)·쓰기 메서드는 회원 전용이며 상세·목록·전체 핀 GET만 연다. 비공개 여부는 user Service가 판정한다.
     */
    static final String[] TERMS_PUBLIC_GET_PATHS = {"/api/v1/terms", "/api/v1/terms/*"};
    static final String[] NOTICE_PUBLIC_GET_PATHS = {"/api/v1/notices", "/api/v1/notices/*"};
    /**
     * 기기별 알림 수신 설정(#311) — 비로그인 기기도 설정을 등록·조회·변경한다. 요청 주체는 토큰이 아니라
     * 설치 ID 헤더로 식별하며, 로그인 사용자 연결은 notification Service가 판정한다.
     */
    static final String[] NOTIFICATION_DEVICE_PUBLIC_PATHS = {
            "/api/v1/notification-devices/me",
            "/api/v1/notification-devices/me/**"
    };
    static final String[] COLLECTION_PUBLIC_GET_PATHS = {
            "/api/v1/collections/*",
            "/api/v1/collections/*/restaurants",
            "/api/v1/collections/*/map-markers"
    };
    /** 공개 경로 단일 소스 — {@link SwaggerAuthorizationCustomizer}가 같은 목록으로 문서 자물쇠를 판정한다. */
    static final String[] PUBLIC_PATHS = {
            "/swagger-ui/**",
            "/swagger-ui.html",
            "/v3/api-docs/**",
            "/actuator/health",
            "/actuator/health/**",
            // Prometheus 스크레이핑용 — 앱 포트는 호스트 127.0.0.1 바인딩이라 외부 직접 접근이 불가하고
            // 같은 도커 네트워크의 Prometheus만 수집한다. 리버스 프록시가 /actuator를 라우팅하면 안 된다.
            "/actuator/prometheus",
            "/api/v1/auth/**",         // 로그인·재발급(후속) — 토큰 없이 접근
            // 비로그인 탐색 화면(#93) — 식당 조회(하위 리뷰 목록 포함)와 매거진 조회는 공개
            "/api/v1/restaurants/**",
            "/api/v1/magazines/**",
            // 개발용 더미데이터 생성 — 컨트롤러가 local·dev 프로필 전용이라 운영에서는 404다
            "/api/v1/dev/**"
    };

    @Bean
    public SecurityFilterChain filterChain(HttpSecurity http,
                                           JwtAuthenticationFilter jwtAuthenticationFilter,
                                           JwtAuthenticationEntryPoint authenticationEntryPoint,
                                           JwtAccessDeniedHandler accessDeniedHandler) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(StoreReviewAccess::denied).denyAll()
                        // permitAll(/api/v1/auth/**)보다 먼저 매칭해야 무인증 통과를 막는다.
                        // 클라 진입 라우팅용 상태 조회라 온보딩 임시 토큰도 허용한다(auth.md §4의 명시적 예외) —
                        // 응답은 subjectId·role이며, 온보딩만 subject(kakaoId)를 노출하지 않아 subjectId가 null이다.
                        .requestMatchers(AUTH_ME_PATH).hasAnyRole("USER", "ADMIN", "ONBOARDING")
                        .requestMatchers(WEBVIEW_CODE_PATH).hasRole("USER")
                        // 매거진 조회는 공개지만 좋아요는 회원만 — permitAll(/api/v1/magazines/**)보다 먼저 매칭한다.
                        .requestMatchers(MAGAZINE_LIKE_PATH).hasRole("USER")
                        .requestMatchers(PUBLIC_PATHS).permitAll()
                        .requestMatchers(NOTIFICATION_DEVICE_PUBLIC_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, COLLECTION_PUBLIC_GET_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, NOTICE_PUBLIC_GET_PATHS).permitAll()
                        .requestMatchers(HttpMethod.GET, TERMS_PUBLIC_GET_PATHS).permitAll()
                        .requestMatchers(ONBOARDING_PATH, ONBOARDING_PATH + "/invite-code/validate",
                                ONBOARDING_PATH + "/phone/challenges", ONBOARDING_PATH + "/phone/confirm").hasRole("ONBOARDING")
                        .requestMatchers(PROFILE_AVAILABILITY_PATH).hasAnyRole("USER", "ONBOARDING")
                        .requestMatchers(UPLOAD_PATH).hasAnyRole("USER", "ADMIN", "ONBOARDING")
                        .requestMatchers(MEDIA_PATH).hasAnyRole("USER", "ADMIN", "ONBOARDING")
                        .requestMatchers("/api/v1/admin/**").hasRole("ADMIN")
                        // 역할을 명시해 온보딩 임시 권한(ROLE_ONBOARDING)의 일반 API 접근을 차단하고(auth.md §4),
                        // 어드민 토큰도 일반 사용자 API를 호출하지 못하게 한다(adminId가 userId로 오인되는 것 방지 —
                        // 어드민은 /api/v1/admin/** 진입점으로만 행동한다, architecture.md §9)
                        .anyRequest().hasRole("USER"))
                .exceptionHandling(handling -> handling
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)
                .build();
    }

    /** 어드민 ID/PW 검증용 단방향 해시. BCrypt는 솔트 내장·연산 비용 조절로 무차별 대입을 어렵게 한다. */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 리프레시 쿠키(HttpOnly) 전송을 위해 allowCredentials를 켠다.
     * 고정 도메인은 allowed-origins에 정확히 나열하고, 동적 Preview 도메인만 제한된 allowed-origin-patterns로 허용한다.
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource(CorsProperties corsProperties) {
        CorsConfiguration configuration = corsProperties.createCorsConfiguration();

        // 프론트엔드 도메인 허용
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("*"));
        // 교차 출처에서 프론트가 응답의 액세스 토큰(Authorization 헤더)을 읽을 수 있게 노출한다.
        configuration.setExposedHeaders(List.of(HttpHeaders.AUTHORIZATION));
        configuration.setAllowCredentials(true);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }
}
