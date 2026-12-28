package org.sopt.hashi.review.web;

import static org.mockito.BDDMockito.given;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.BlockReviewAuthorResponse;
import org.sopt.hashi.review.service.ReviewAuthorBlockService;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.ComponentScan.Filter;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(
        controllers = ReviewAuthorBlockController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ReviewAuthorBlockControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private ReviewAuthorBlockService reviewAuthorBlockService;

    @Test
    void 차단하면_현재_목록에서_숨길_리뷰_ID를_반환한다() throws Exception {
        given(reviewAuthorBlockService.blockAuthor(10L)).willReturn(new BlockReviewAuthorResponse(List.of(10L, 4L)));

        mockMvc.perform(post("/api/v1/reviews/{reviewId}/author-blocks", 10L))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value("COMMON-200"))
                .andExpect(jsonPath("$.data.hiddenReviewIds[0]").value(10))
                .andExpect(jsonPath("$.data.hiddenReviewIds[1]").value(4));
    }

    @Test
    void 본인_리뷰는_403과_전용_코드를_반환한다() throws Exception {
        given(reviewAuthorBlockService.blockAuthor(10L))
                .willThrow(new BusinessException(ReviewErrorCode.CANNOT_BLOCK_SELF));

        mockMvc.perform(post("/api/v1/reviews/{reviewId}/author-blocks", 10L))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value("REVIEW-013"));
    }

    @Test
    void 리뷰_ID가_양수가_아니면_400이다() throws Exception {
        mockMvc.perform(post("/api/v1/reviews/{reviewId}/author-blocks", 0L))
                .andExpect(status().isBadRequest());
    }
}
