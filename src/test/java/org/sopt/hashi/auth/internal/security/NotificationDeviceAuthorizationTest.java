package org.sopt.hashi.auth.internal.security;

import static org.hamcrest.Matchers.hasItem;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.notification.dto.NotificationSettingsResponse;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.sopt.hashi.notification.web.AppLogoutController;
import org.sopt.hashi.notification.web.NotificationDeviceController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 기기별 알림 설정 API가 비로그인에도 열려 있고, 설치 ID 헤더와 요청 검증이 계약대로 동작하는지 확인한다. */
@WebMvcTest(
        controllers = {NotificationDeviceController.class, AppLogoutController.class},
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
class NotificationDeviceAuthorizationTest {

    private static final String DEVICE_PATH = "/api/v1/notification-devices/me";
    private static final String SETTINGS_PATH = DEVICE_PATH + "/settings";
    private static final String HEADER = "X-Installation-Id";
    private static final String INSTALLATION_ID = "11111111-1111-4111-8111-111111111111";
    private static final NotificationSettingsResponse SETTINGS =
            new NotificationSettingsResponse(true, false, null);

    @Autowired
    MockMvc mvc;

    @MockitoBean
    NotificationDeviceService deviceService;
    @MockitoBean
    OnboardingTokenStore onboardingTokenStore;
    @MockitoBean
    TokenBlacklist tokenBlacklist;

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = INSTALLATION_ID)
    void 앱_로그아웃은_기존_본문과_성공_응답을_사용한다(String installationId) throws Exception {
        for (int attempt = 0; attempt < 2; attempt++) {
            var request = post("/api/v1/auth/app/logout").contentType("application/json")
                    .content("{\"refreshToken\":\"refresh\"}");
            if (installationId != null) {
                request.header(HEADER, installationId);
            }
            mvc.perform(request)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.success").value(true))
                    .andExpect(jsonPath("$.code").value("AUTH-205"))
                    .andExpect(jsonPath("$.data").isEmpty())
                    .andExpect(header().doesNotExist("Set-Cookie"))
                    .andExpect(header().string("Cache-Control", "no-store"));
        }
        verify(deviceService, times(2)).logoutApp("refresh", installationId);
    }

    @Test
    void 비로그인_기기도_등록하고_설정을_조회하고_바꿀_수_있다() throws Exception {
        given(deviceService.register(eq(INSTALLATION_ID), any())).willReturn(SETTINGS);
        given(deviceService.getSettings(INSTALLATION_ID)).willReturn(SETTINGS);
        given(deviceService.updateSettings(eq(INSTALLATION_ID), any())).willReturn(SETTINGS);

        mvc.perform(put(DEVICE_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json").content("{\"platform\":\"IOS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.pushEnabled").value(true))
                .andExpect(jsonPath("$.data.marketingConsent").value(false));
        mvc.perform(get(SETTINGS_PATH).header(HEADER, INSTALLATION_ID))
                .andExpect(status().isOk());
        mvc.perform(put(SETTINGS_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json")
                        .content("{\"pushEnabled\":false,\"marketingConsent\":true}"))
                .andExpect(status().isOk());
    }

    @Test
    void 만료되거나_잘못된_토큰이_붙어도_비로그인_요청으로_처리한다() throws Exception {
        given(deviceService.getSettings(INSTALLATION_ID)).willReturn(SETTINGS);

        mvc.perform(get(SETTINGS_PATH).header(HEADER, INSTALLATION_ID)
                        .header("Authorization", "Bearer not-a-valid-token"))
                .andExpect(status().isOk());
    }

    @Test
    void 설정_변경에서_두_값_중_하나라도_빠지면_400을_반환한다() throws Exception {
        mvc.perform(put(SETTINGS_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json").content("{\"pushEnabled\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[?(@.field == 'marketingConsent')].reason",
                        hasItem("광고성 정보 수신 동의 여부는 필수입니다")));
        mvc.perform(put(SETTINGS_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json").content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'pushEnabled')].reason",
                        hasItem("전체 알림 여부는 필수입니다")));
        verifyNoInteractions(deviceService);
    }

    @Test
    void 알_수_없는_기기_OS나_ASCII가_아닌_푸시_토큰은_400을_반환한다() throws Exception {
        mvc.perform(put(DEVICE_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json").content("{\"platform\":\"WINDOWS\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));
        for (String token : new String[] {"토큰", "has space", " "}) {
            mvc.perform(put(DEVICE_PATH).header(HEADER, INSTALLATION_ID)
                            .contentType("application/json")
                            .content("{\"platform\":\"IOS\",\"pushToken\":\"%s\"}".formatted(token)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors[?(@.field == 'pushToken')].reason",
                            hasItem("푸시 토큰은 공백 없는 ASCII 문자여야 합니다")));
        }
        verifyNoInteractions(deviceService);
    }

    @Test
    void 기기_OS가_없거나_푸시_토큰이_너무_길면_400을_반환한다() throws Exception {
        mvc.perform(put(DEVICE_PATH).header(HEADER, INSTALLATION_ID)
                        .contentType("application/json")
                        .content("{\"pushToken\":\"%s\"}".formatted("a".repeat(513))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[?(@.field == 'platform')].reason", hasItem("기기 OS는 필수입니다")))
                .andExpect(jsonPath("$.errors[?(@.field == 'pushToken')].reason",
                        hasItem("푸시 토큰은 1자 이상 512자 이하여야 합니다")));
        verifyNoInteractions(deviceService);
    }
}
