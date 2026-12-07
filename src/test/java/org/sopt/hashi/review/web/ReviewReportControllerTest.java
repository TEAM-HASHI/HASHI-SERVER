package org.sopt.hashi.review.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.ReportReviewRequest;
import org.sopt.hashi.review.service.ReviewReportService;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
        controllers = ReviewReportController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ReviewReportControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private ReviewReportService reviewReportService;

    @Test
    void 신고가_접수되면_201을_반환한다() throws Exception {
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/reports", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"PAID_REVIEW\",\"detail\":\"대가성 리뷰예요\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.code").value("COMMON-201"));

        verify(reviewReportService).report(eq(10L), eq(new ReportReviewRequest("PAID_REVIEW", "대가성 리뷰예요")));
    }

    @Test
    void 상세_내용은_1000자까지_허용한다() throws Exception {
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/reports", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"PAID_REVIEW\",\"detail\":\"" + "가".repeat(1000) + "\"}"))
                .andExpect(status().isCreated());
    }

    @Test
    void 상세_내용이_1000자를_넘으면_400이다() throws Exception {
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/reports", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"PAID_REVIEW\",\"detail\":\"" + "가".repeat(1001) + "\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));
        verifyNoInteractions(reviewReportService);
    }

    @Test
    void 사유가_없으면_400이다() throws Exception {
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/reports", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"detail\":\"사유 없음\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("COMMON-400"));
        verifyNoInteractions(reviewReportService);
    }

    @Test
    void 이미_신고한_리뷰는_409와_전용_코드를_반환한다() throws Exception {
        willThrow(new BusinessException(ReviewErrorCode.ALREADY_REPORTED))
                .given(reviewReportService).report(eq(10L), any());

        mockMvc.perform(post("/api/v1/reviews/{reviewId}/reports", 10L)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"PAID_REVIEW\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("REVIEW-011"));
    }
}
