package org.sopt.hashi.auth.internal.security;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.sopt.hashi.notification.domain.NotificationType;
import org.sopt.hashi.notification.dto.NotificationListResponse;
import org.sopt.hashi.notification.dto.NotificationResponse;
import org.sopt.hashi.notification.dto.NotificationUnreadResponse;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.notification.web.NotificationController;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/** 소식 알림함 API가 로그인 회원에게만 열려 있고, 응답과 요청 검증이 계약대로 동작하는지 확인한다. */
@WebMvcTest(
        controllers = NotificationController.class,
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
class NotificationAuthorizationTest {

    private static final String LIST_PATH = "/api/v1/notifications";
    private static final String UNREAD_PATH = LIST_PATH + "/unread";
    private static final String READ_PATH = LIST_PATH + "/{notificationId}/read";

    @Autowired
    MockMvc mvc;
    @Autowired
    JwtProvider jwtProvider;

    @MockitoBean
    NotificationService notificationService;
    @MockitoBean
    OnboardingTokenStore onboardingTokenStore;
    @MockitoBean
    TokenBlacklist tokenBlacklist;

    @Test
    void 비로그인_사용자는_소식_알림함을_쓸_수_없다() throws Exception {
        mvc.perform(get(LIST_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(get(UNREAD_PATH)).andExpect(status().isUnauthorized());
        mvc.perform(post(READ_PATH, 1L)).andExpect(status().isUnauthorized());
        verifyNoInteractions(notificationService);
    }

    @Test
    void 온보딩_토큰과_어드민_토큰으로는_소식_알림함을_쓸_수_없다() throws Exception {
        mvc.perform(get(LIST_PATH).header("Authorization", "Bearer " + jwtProvider.createOnboardingToken(555L)))
                .andExpect(status().isForbidden());
        mvc.perform(get(LIST_PATH).header("Authorization", bearer("ROLE_ADMIN")))
                .andExpect(status().isForbidden());
        verifyNoInteractions(notificationService);
    }

    @Test
    void 로그인_회원은_알림_목록을_커서와_함께_받는다() throws Exception {
        NotificationResponse notification = new NotificationResponse(31L, NotificationType.RESERVATION_CONFIRMED,
                "예약 확정", "예약이 확정됐어요", 10L, false, LocalDateTime.of(2026, 11, 30, 15, 0));
        given(notificationService.getNotifications(40L, 10))
                .willReturn(new NotificationListResponse(List.of(notification), 31L, true));

        mvc.perform(get(LIST_PATH).param("cursor", "40").param("size", "10")
                        .header("Authorization", bearer("ROLE_USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notifications[0].notificationId").value(31))
                .andExpect(jsonPath("$.data.notifications[0].type").value("RESERVATION_CONFIRMED"))
                .andExpect(jsonPath("$.data.notifications[0].title").value("예약 확정"))
                .andExpect(jsonPath("$.data.notifications[0].body").value("예약이 확정됐어요"))
                .andExpect(jsonPath("$.data.notifications[0].targetId").value(10))
                .andExpect(jsonPath("$.data.notifications[0].read").value(false))
                .andExpect(jsonPath("$.data.notifications[0].createdAt").value("2026-11-30T15:00:00"))
                .andExpect(jsonPath("$.data.nextCursor").value(31))
                .andExpect(jsonPath("$.data.hasNext").value(true));
    }

    @Test
    void 로그인_회원은_읽지_않은_알림_여부를_조회하고_알림을_읽음_처리한다() throws Exception {
        given(notificationService.getUnreadStatus()).willReturn(new NotificationUnreadResponse(true));

        mvc.perform(get(UNREAD_PATH).header("Authorization", bearer("ROLE_USER")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.hasUnread").value(true));
        mvc.perform(post(READ_PATH, 31L).header("Authorization", bearer("ROLE_USER")))
                .andExpect(status().isOk());
        verify(notificationService).read(31L);
    }

    @Test
    void 알림_ID가_양수가_아니거나_숫자가_아니면_400을_반환한다() throws Exception {
        for (String invalid : new String[] {"0", "-1", "abc"}) {
            mvc.perform(post(READ_PATH, invalid).header("Authorization", bearer("ROLE_USER")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.code").value("COMMON-400"));
        }
        verifyNoInteractions(notificationService);
    }

    private String bearer(String role) {
        return "Bearer " + jwtProvider.createAccessToken(7L, role);
    }
}
