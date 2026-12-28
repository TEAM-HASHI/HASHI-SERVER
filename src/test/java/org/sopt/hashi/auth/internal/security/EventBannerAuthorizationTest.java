package org.sopt.hashi.auth.internal.security;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.admin.dto.AdminActiveEventBannersResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerListResponse;
import org.sopt.hashi.admin.dto.AdminEventBannerResponse;
import org.sopt.hashi.admin.service.AdminEventBannerService;
import org.sopt.hashi.admin.web.AdminEventBannerController;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.support.EventBannerCommand;
import org.sopt.hashi.support.code.SupportErrorCode;
import org.sopt.hashi.support.dto.EventBannerListResponse;
import org.sopt.hashi.support.service.EventBannerService;
import org.sopt.hashi.support.web.EventBannerController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 이벤트 배너 API의 접근 권한과 HTTP 요청·응답 계약. */
@WebMvcTest(
        controllers = {EventBannerController.class, AdminEventBannerController.class},
        excludeFilters = @Filter(type = FilterType.ASSIGNABLE_TYPE, classes = OnboardingJwtIssuer.class))
@Import({SecurityConfig.class, JwtAuthenticationFilter.class, JwtProvider.class,
        CookieUtil.class, OriginValidator.class, CurrentUserProviderImpl.class,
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
class EventBannerAuthorizationTest {
    private static final String APP_PATH = "/api/v1/event-banners";
    private static final String ADMIN_PATH = "/api/v1/admin/event-banners";
    private static final UUID IMAGE = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired MockMvc mvc;
    @Autowired JwtProvider jwtProvider;
    @MockitoBean EventBannerService eventBannerService;
    @MockitoBean AdminEventBannerService adminEventBannerService;
    @MockitoBean OnboardingTokenStore onboardingTokenStore;
    @MockitoBean TokenBlacklist tokenBlacklist;

    @Test
    void 앱_목록은_로그인_회원만_조회하고_관리_API는_ADMIN만_호출한다() throws Exception {
        given(eventBannerService.list()).willReturn(new EventBannerListResponse(List.of()));
        given(adminEventBannerService.list(0, 20)).willReturn(new AdminEventBannerListResponse(List.of(), 0, 20, 0, 0));

        mvc.perform(get(APP_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(APP_PATH).header("Authorization", user())).andExpect(status().isOk());
        mvc.perform(get(APP_PATH).header("Authorization", admin())).andExpect(status().isForbidden());

        mvc.perform(get(ADMIN_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN_PATH).header("Authorization", user())).andExpect(status().isForbidden());
        mvc.perform(post(ADMIN_PATH).header("Authorization", user())
                .contentType("application/json").content("{\"imageAssetId\":\"" + IMAGE + "\"}")).andExpect(status().isForbidden());
        mvc.perform(put(ADMIN_PATH + "/1").header("Authorization", user())
                .contentType("application/json").content("{\"imageAssetId\":\"" + IMAGE + "\"}")).andExpect(status().isForbidden());
        mvc.perform(put(ADMIN_PATH + "/1/activation").header("Authorization", user())).andExpect(status().isForbidden());
        mvc.perform(delete(ADMIN_PATH + "/1/activation").header("Authorization", user())).andExpect(status().isForbidden());
        mvc.perform(put(ADMIN_PATH + "/active-order").header("Authorization", user())
                .contentType("application/json").content("{\"bannerIds\":[1]}")).andExpect(status().isForbidden());
        mvc.perform(delete(ADMIN_PATH + "/1/activation")).andExpect(status().isUnauthorized());
        verifyNoInteractions(adminEventBannerService);
        mvc.perform(get(ADMIN_PATH).header("Authorization", admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(0))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalCount").value(0));
    }

    @Test
    void 앱_목록은_순서대로_이미지와_이동_주소를_내려주고_주소가_없으면_null이다() throws Exception {
        given(eventBannerService.list()).willReturn(new EventBannerListResponse(List.of(
                new EventBannerListResponse.Item(3L, "https://cdn.hashi.test/3.webp", null, "https://hashi.example/event"),
                new EventBannerListResponse.Item(1L, "https://cdn.hashi.test/1.webp", null, null))));

        mvc.perform(get(APP_PATH).header("Authorization", user()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("SUPPORT-210"))
                .andExpect(jsonPath("$.data.banners.length()").value(2))
                .andExpect(jsonPath("$.data.banners[0].bannerId").value(3))
                .andExpect(jsonPath("$.data.banners[0].imageUrl").value("https://cdn.hashi.test/3.webp"))
                .andExpect(jsonPath("$.data.banners[0].linkUrl").value("https://hashi.example/event"))
                .andExpect(jsonPath("$.data.banners[1].bannerId").value(1))
                .andExpect(jsonPath("$.data.banners[1].linkUrl").value(org.hamcrest.Matchers.nullValue()));
    }

    @Test
    void 관리자_요청은_등록_201과_입력_오류_400과_없는_배너_404와_규칙_위반_409를_응답_봉투로_전달한다() throws Exception {
        given(adminEventBannerService.create(new EventBannerCommand(IMAGE, null)))
                .willReturn(new AdminEventBannerResponse(9L, IMAGE, null, null, null, false, null, null, null));
        given(adminEventBannerService.reorder(List.of(2L, 1L))).willReturn(new AdminActiveEventBannersResponse(List.of()));
        given(adminEventBannerService.deactivate(9L))
                .willThrow(new BusinessException(SupportErrorCode.LAST_ACTIVE_EVENT_BANNER));
        given(adminEventBannerService.activate(9L))
                .willThrow(new BusinessException(SupportErrorCode.EVENT_BANNER_ACTIVE_LIMIT));

        mvc.perform(post(ADMIN_PATH).header("Authorization", admin())
                        .contentType("application/json").content("{\"imageAssetId\":\"" + IMAGE + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("ADMIN-217"))
                .andExpect(jsonPath("$.data.bannerId").value(9))
                .andExpect(jsonPath("$.data.active").value(false))
                .andExpect(jsonPath("$.data.displayOrder").value(org.hamcrest.Matchers.nullValue()));
        mvc.perform(put(ADMIN_PATH + "/active-order").header("Authorization", admin())
                        .contentType("application/json").content("{\"bannerIds\":[2,1]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("ADMIN-221"));
        verify(adminEventBannerService).reorder(List.of(2L, 1L));
        mvc.perform(put(ADMIN_PATH + "/active-order").header("Authorization", admin())
                        .contentType("application/json").content("{\"bannerIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[?(@.field == 'bannerIds')].reason", hasItem("배너 순서 목록은 필수입니다")));
        given(adminEventBannerService.update(404L, new EventBannerCommand(IMAGE, "https://hashi.example/a")))
                .willThrow(new BusinessException(SupportErrorCode.EVENT_BANNER_NOT_FOUND));
        mvc.perform(put(ADMIN_PATH + "/404").header("Authorization", admin()).contentType("application/json")
                        .content("{\"imageAssetId\":\"" + IMAGE + "\",\"linkUrl\":\"https://hashi.example/a\"}"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("SUPPORT-008"));
        mvc.perform(delete(ADMIN_PATH + "/9/activation").header("Authorization", admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT-011"));
        mvc.perform(put(ADMIN_PATH + "/9/activation").header("Authorization", admin()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("SUPPORT-010"));
    }

    private String user() {
        return "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_USER");
    }

    private String admin() {
        return "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN");
    }
}
