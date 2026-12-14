package org.sopt.hashi.auth.internal.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Collections;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.jwt.JwtProvider;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.token.OnboardingTokenStore;
import org.sopt.hashi.auth.internal.token.TokenBlacklist;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;



@WebMvcTest(
        controllers = {org.sopt.hashi.support.web.NoticeController.class, org.sopt.hashi.admin.web.AdminNoticeController.class},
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
class NoticeAuthorizationTest {

    private static final String NOTICE_PATH = "/api/v1/notices/1";
    private static final String ADMIN_PATH = "/api/v1/admin/notices/1";

    @Autowired
    MockMvc mvc;

    @Autowired JwtProvider jwtProvider;
    @MockitoBean org.sopt.hashi.support.service.NoticeService noticeService;
    @MockitoBean org.sopt.hashi.admin.service.AdminNoticeService adminNoticeService;
    @MockitoBean
    OnboardingTokenStore onboardingTokenStore;
    @MockitoBean
    TokenBlacklist tokenBlacklist;

    @Test
    @DisplayName("비회원은 공지 상세를 조회한다")
    void 비회원_공개조회() throws Exception {
        org.mockito.Mockito.when(noticeService.detail(1L)).thenReturn(new org.sopt.hashi.support.NoticeInfo(
                1L, org.sopt.hashi.support.NoticeType.EVENT, "공지", java.util.List.of(), "PUBLISHED", null, null,
                java.util.List.of(), null, null));
        mvc.perform(get(NOTICE_PATH))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.noticeId").value(1))
                .andExpect(jsonPath("$.data.type").value("EVENT"))
                .andExpect(jsonPath("$.data.title").value("공지"));
    }

    @Test
    @DisplayName("비회원의 보호 API 접근은 계속 차단한다")
    void 비회원_관리요청차단() throws Exception {
        mvc.perform(get(ADMIN_PATH))
                .andExpect(status().isUnauthorized());
    }


    @Test
    void 회원은_관리API에_접근하지_못하고_ADMIN은_허용한다() throws Exception {
        mvc.perform(get(ADMIN_PATH).header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_USER")))
                .andExpect(status().isForbidden());
        mvc.perform(get(ADMIN_PATH).header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN")))
                .andExpect(status().isOk());
    }

    @Test
    void 공지_푸시_발송은_ADMIN만_요청할_수_있고_본문과_광고성_여부가_없으면_400이다() throws Exception {
        String push = "/api/v1/admin/notices/1/push";
        String body = "{\"body\":\"지금 확인해 보세요\",\"advertising\":true}";
        String admin = "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN");

        mvc.perform(post(push).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(push).header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_USER"))
                        .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post(push).header("Authorization", admin).contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                        .content("{\"body\":\" \"}"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(adminNoticeService);

        mvc.perform(post(push).header("Authorization", admin).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.code").value("ADMIN-222"));
        org.mockito.Mockito.verify(adminNoticeService)
                .sendPush(1L, new org.sopt.hashi.support.NoticePushCommand("지금 확인해 보세요", true));
    }

    @Test
    void 관리자_목록은_page_size와_전체건수를_반환한다() throws Exception {
        org.mockito.Mockito.when(adminNoticeService.list(1, 20)).thenReturn(
                new org.sopt.hashi.admin.dto.AdminNoticeListResponse(java.util.List.of(
                        new org.sopt.hashi.admin.dto.AdminNoticeSummaryResponse(1L,
                                org.sopt.hashi.support.NoticeType.UPDATE, "공지", "DRAFT", null, null, null, null)),
                        1, 20, 22, 2));
        mvc.perform(get("/api/v1/admin/notices").param("page", "1").param("size", "20")
                .header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.totalCount").value(22))
                .andExpect(jsonPath("$.data.totalPages").value(2))
                .andExpect(jsonPath("$.data.notices[0].noticeId").value(1))
                .andExpect(jsonPath("$.data.notices[0].type").value("UPDATE"))
                .andExpect(jsonPath("$.data.notices[0].body").doesNotExist())
                .andExpect(jsonPath("$.data.notices[0].images").doesNotExist());
        org.mockito.Mockito.verify(adminNoticeService).list(1, 20);
    }

    @Test
    void 공개허용은_GET에만_적용한다() throws Exception {
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/api/v1/notices/1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void 관리자_입력검증은_필드오류와_400을_반환한다() throws Exception {
        mvc.perform(post("/api/v1/admin/notices")
                .header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN"))
                .contentType("application/json").content("{\"title\":\"\",\"body\":[],\"imageAssetIds\":null}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')].reason", hasItem("제목은 필수입니다")))
                .andExpect(jsonPath("$.errors[?(@.field == 'body')].reason", hasItem("본문은 필수입니다")))
                .andExpect(jsonPath("$.errors[?(@.field == 'imageAssetIds')].reason", hasItem("이미지 목록은 필수입니다")));
        verifyNoInteractions(adminNoticeService);
    }

    @Test
    void 관리자_입력의_길이와_개수_위반은_한국어_필드오류를_반환한다() throws Exception {
        String images = String.join(",", Collections.nCopies(11, "\"00000000-0000-4000-8000-000000000001\""));

        mvc.perform(post("/api/v1/admin/notices")
                .header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN"))
                .contentType("application/json").content("""
                        {"title":"%s","body":[{"type":"PARAGRAPH","items":[[{"text":"본문"}]]}],
                        "imageAssetIds":[%s]}
                        """.formatted("가".repeat(101), images)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[?(@.field == 'title')].reason", hasItem("제목은 100자 이하여야 합니다")))
                .andExpect(jsonPath("$.errors[?(@.field == 'imageAssetIds')].reason", hasItem("이미지는 10개 이하여야 합니다")));
        verifyNoInteractions(adminNoticeService);
    }

    @Test
    void 관리자_입력의_null_이미지ID는_한국어_필드오류를_반환한다() throws Exception {
        mvc.perform(post("/api/v1/admin/notices")
                .header("Authorization", "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN"))
                .contentType("application/json").content("""
                        {"title":"공지","body":[{"type":"PARAGRAPH","items":[[{"text":"본문"}]]}],
                        "imageAssetIds":[null]}
                        """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"))
                .andExpect(jsonPath("$.errors[?(@.field == 'imageAssetIds[0]')].reason",
                        hasItem("이미지 ID는 비어 있을 수 없습니다")));
        verifyNoInteractions(adminNoticeService);
    }

    @Test
    void 공개상세에서_초안은_404봉투를_반환한다() throws Exception {
        org.mockito.Mockito.when(noticeService.detail(1L)).thenThrow(
                new org.sopt.hashi.shared.error.BusinessException(
                        org.sopt.hashi.support.code.SupportErrorCode.NOTICE_NOT_FOUND));
        mvc.perform(get(NOTICE_PATH)).andExpect(status().isNotFound())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("SUPPORT-001"));
    }
    @Test
    void 잘못된_날짜cursor도_공개GET에서_400봉투로_반환한다() throws Exception {
        org.mockito.Mockito.when(noticeService.list("YmFkfDE")).thenAnswer(invocation ->
                org.sopt.hashi.support.domain.NoticeCursor.parse(invocation.getArgument(0)));
        mvc.perform(get("/api/v1/notices").param("cursor", "YmFkfDE"))
                .andExpect(status().isBadRequest())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.code").value("SUPPORT-003"));
    }

    @Test
    void 공개목록은_유형과_읽음여부를_내려준다() throws Exception {
        org.mockito.Mockito.when(noticeService.list(null)).thenReturn(
                new org.sopt.hashi.support.dto.NoticeListResponse(java.util.List.of(
                        new org.sopt.hashi.support.dto.NoticeListResponse.Item(2L,
                                org.sopt.hashi.support.NoticeType.EVENT, "이벤트", null, true),
                        new org.sopt.hashi.support.dto.NoticeListResponse.Item(1L,
                                org.sopt.hashi.support.NoticeType.NOTICE, "공지", null, false)), null, false));
        mvc.perform(get("/api/v1/notices"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.notices[0].type").value("EVENT"))
                .andExpect(jsonPath("$.data.notices[0].read").value(true))
                .andExpect(jsonPath("$.data.notices[1].type").value("NOTICE"))
                .andExpect(jsonPath("$.data.notices[1].read").value(false));
    }

    @Test
    void 관리자_등록은_유형을_받고_알수없는_유형은_400이다() throws Exception {
        String admin = "Bearer " + jwtProvider.createAccessToken(1L, "ROLE_ADMIN");
        String body = """
                {"type":"%s","title":"공지","body":[{"type":"PARAGRAPH","items":[[{"text":"본문"}]]}],
                "imageAssetIds":[]}
                """;
        mvc.perform(post("/api/v1/admin/notices").header("Authorization", admin)
                .contentType("application/json").content(body.formatted("EVENT")));
        org.mockito.Mockito.verify(adminNoticeService).create(org.mockito.ArgumentMatchers.argThat(
                command -> command.type() == org.sopt.hashi.support.NoticeType.EVENT));

        mvc.perform(post("/api/v1/admin/notices").header("Authorization", admin)
                .contentType("application/json").content(body.formatted("PROMOTION")))
                .andExpect(status().isBadRequest());
        org.mockito.Mockito.verifyNoMoreInteractions(adminNoticeService);
    }

    @Autowired org.sopt.hashi.auth.CurrentUserProvider currentUserProvider;

    /** 공개 상세 요청이 서비스에 닿는 시점에 읽음 기록 대상(로그인 회원)으로 보이는지 확인한다. */
    private Boolean seenAsMember(String authorization) throws Exception {
        java.util.concurrent.atomic.AtomicReference<Boolean> seen = new java.util.concurrent.atomic.AtomicReference<>();
        org.mockito.Mockito.when(noticeService.detail(1L)).thenAnswer(invocation -> {
            seen.set(currentUserProvider.isAuthenticatedUser());
            return new org.sopt.hashi.support.NoticeInfo(1L, org.sopt.hashi.support.NoticeType.NOTICE, "공지",
                    java.util.List.of(), "PUBLISHED", null, null, java.util.List.of(), null, null);
        });
        var request = get(NOTICE_PATH);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        mvc.perform(request).andExpect(status().isOk());
        return seen.get();
    }

    @Test
    void 공개상세의_읽음_기록_대상은_유효한_회원_토큰뿐이다() throws Exception {
        assertThat(seenAsMember("Bearer " + jwtProvider.createAccessToken(7L, "ROLE_USER"))).isTrue();
        assertThat(seenAsMember(null)).isFalse();
        assertThat(seenAsMember("Bearer " + jwtProvider.createAccessToken(7L, "ROLE_ADMIN"))).isFalse();
        assertThat(seenAsMember("Bearer not-a-token")).isFalse();
    }
}
