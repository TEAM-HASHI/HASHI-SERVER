package org.sopt.hashi.auth.internal.security;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.AuthRoles;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.review.service.ReviewReportService;
import org.sopt.hashi.review.service.ReviewService;
import org.sopt.hashi.review.service.ReviewAuthorBlockService;
import org.sopt.hashi.review.web.ReviewAuthorBlockController;
import org.sopt.hashi.review.web.ReviewController;
import org.sopt.hashi.review.web.ReviewReportController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 리뷰 신고·작성자 차단은 정식 회원만, 리뷰 목록은 비회원도 호출할 수 있는지 실제 인가 규칙으로 검증한다. */
@WebMvcTest(
        controllers = {ReviewReportController.class, ReviewAuthorBlockController.class, ReviewController.class},
        excludeFilters = @Filter(type = FilterType.ASSIGNABLE_TYPE, classes = OnboardingJwtIssuer.class))
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtProvider.class,
        CookieUtil.class, OriginValidator.class,
        JwtAuthenticationEntryPoint.class, JwtAccessDeniedHandler.class})
@TestPropertySource(properties = {
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "jwt.access-token-ttl=30m",
        "jwt.refresh-token-ttl=14d",
        "jwt.onboarding-token-ttl=30m",
        "kakao.client-id=test-client-id",
        "kakao.redirect-uri=https://app.hashi.com/callback",
        "hashi.cors.allowed-origins=https://app.hashi.com",
        "springdoc.api-docs.enabled=false",
        "springdoc.swagger-ui.enabled=false"
})
class ReviewActionAuthorizationTest {

    private static final String REPORT_PATH = "/api/v1/reviews/1/reports";

    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwtProvider;
    @MockitoBean ReviewReportService reviewReportService;
    @MockitoBean ReviewService reviewService;
    @MockitoBean ReviewAuthorBlockService reviewAuthorBlockService;
    @MockitoBean OnboardingTokenStore onboardingTokenStore;
    @MockitoBean TokenBlacklist tokenBlacklist;

    @Test
    @DisplayName("비회원은 리뷰를 신고할 수 없다")
    void guestCannotReport() throws Exception {
        mvc.perform(report()).andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("온보딩·어드민 토큰은 리뷰를 신고할 수 없다")
    void onboardingAndAdminCannotReport() throws Exception {
        mvc.perform(report().header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createOnboardingToken(555L)))
                .andExpect(status().isForbidden());
        mvc.perform(report().header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createAccessToken(1L, AuthRoles.ADMIN)))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("정식 회원은 리뷰를 신고할 수 있다")
    void memberCanReport() throws Exception {
        mvc.perform(report().header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createAccessToken(7L, AuthRoles.USER)))
                .andExpect(status().isCreated());
    }

    @Test
    @DisplayName("리뷰 목록은 비회원도 계속 조회할 수 있다")
    void guestCanReadReviews() throws Exception {
        mvc.perform(get("/api/v1/restaurants/1/reviews")).andExpect(status().isOk());
    }

    @Test
    @DisplayName("작성자 차단은 정식 회원만 할 수 있다")
    void onlyMemberCanBlockAuthor() throws Exception {
        String path = "/api/v1/reviews/1/author-blocks";
        mvc.perform(post(path)).andExpect(status().isUnauthorized());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createOnboardingToken(555L)))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createAccessToken(1L, AuthRoles.ADMIN)))
                .andExpect(status().isForbidden());
        mvc.perform(post(path).header(HttpHeaders.AUTHORIZATION,
                        "Bearer " + jwtProvider.createAccessToken(7L, AuthRoles.USER)))
                .andExpect(status().isOk());
    }

    private MockHttpServletRequestBuilder report() {
        return post(REPORT_PATH).contentType(MediaType.APPLICATION_JSON).content("{\"reason\":\"PAID_REVIEW\"}");
    }
}
