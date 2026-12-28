package org.sopt.hashi.user.recent.web;

import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.CookieUtil;
import org.sopt.hashi.auth.internal.security.JwtAccessDeniedHandler;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationEntryPoint;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.auth.internal.security.OriginValidator;
import org.sopt.hashi.auth.internal.security.SecurityConfig;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.sopt.hashi.user.recent.service.RecentRestaurantService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@WebMvcTest(controllers = RecentRestaurantController.class,
        excludeFilters = @Filter(type = FilterType.ASSIGNABLE_TYPE, classes = OnboardingJwtIssuer.class))
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtProvider.class,
        CookieUtil.class, OriginValidator.class, JwtAuthenticationEntryPoint.class, JwtAccessDeniedHandler.class,
        GlobalExceptionHandler.class})
@TestPropertySource(properties = {
        "jwt.secret=test-secret-key-must-be-at-least-32-bytes-long",
        "jwt.access-token-ttl=30m", "jwt.refresh-token-ttl=14d", "jwt.onboarding-token-ttl=30m",
        "kakao.client-id=test-client-id", "kakao.redirect-uri=https://app.hashi.test/callback",
        "hashi.cors.allowed-origins=https://app.hashi.test",
        "springdoc.api-docs.enabled=false", "springdoc.swagger-ui.enabled=false"
})
class RecentRestaurantControllerTest {
    private static final String PATH = "/api/v1/users/me/recent-restaurants";

    @Autowired private MockMvc mvc;
    @Autowired private JwtProvider jwtProvider;
    @MockitoBean private RecentRestaurantService service;
    @MockitoBean private OnboardingTokenStore onboardingTokenStore;
    @MockitoBean private TokenBlacklist tokenBlacklist;

    @Test
    void 개별_삭제는_식당_ID로_내_이력을_지운다() throws Exception {
        mvc.perform(as("ROLE_USER", delete(PATH + "/7")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("COMMON-200"));

        verify(service).delete(7L);
    }

    @Test
    void 전체_삭제는_컬렉션_경로로_내_이력을_모두_지운다() throws Exception {
        mvc.perform(as("ROLE_USER", delete(PATH)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("COMMON-200"));

        verify(service).deleteAll();
    }

    @Test
    void 양수가_아니거나_숫자가_아닌_식당_ID는_400으로_거부한다() throws Exception {
        mvc.perform(as("ROLE_USER", delete(PATH + "/0")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));
        mvc.perform(as("ROLE_USER", delete(PATH + "/abc")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));

        verifyNoInteractions(service);
    }

    @Test
    void 비회원과_관리자_온보딩_토큰은_삭제할_수_없다() throws Exception {
        String onboarding = "Bearer " + jwtProvider.createOnboardingToken(555L);
        for (String path : new String[] {PATH, PATH + "/7"}) {
            mvc.perform(delete(path)).andExpect(status().isUnauthorized());
            mvc.perform(as("ROLE_ADMIN", delete(path))).andExpect(status().isForbidden());
            mvc.perform(delete(path).header("Authorization", onboarding)).andExpect(status().isForbidden());
        }

        verifyNoInteractions(service);
    }

    private MockHttpServletRequestBuilder as(String role, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, role));
    }
}
