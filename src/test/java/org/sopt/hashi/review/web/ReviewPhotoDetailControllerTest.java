package org.sopt.hashi.review.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.internal.onboarding.OnboardingJwtIssuer;
import org.sopt.hashi.auth.internal.security.JwtAuthenticationFilter;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse.PhotoResponse;
import org.sopt.hashi.review.service.ReviewPhotoDetailService;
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
        controllers = ReviewPhotoDetailController.class,
        excludeFilters = @Filter(
                type = FilterType.ASSIGNABLE_TYPE,
                classes = {OnboardingJwtIssuer.class, JwtAuthenticationFilter.class}))
@AutoConfigureMockMvc(addFilters = false)
@Import(GlobalExceptionHandler.class)
class ReviewPhotoDetailControllerTest {

    @Autowired private MockMvc mockMvc;
    @MockitoBean private ReviewPhotoDetailService service;

    @Test
    void 선택한_사진_위치와_리뷰_정보를_반환한다() throws Exception {
        given(service.getReviewPhotos(1L, 55L, 502L)).willReturn(new ReviewPhotoDetailResponse(
                55L, 1L, "하루", null, null, 5, "본문", List.of("친절해요"),
                LocalDateTime.of(2026, 11, 1, 12, 0), 1,
                List.of(new PhotoResponse(501L, 0, "https://cdn.test/a.jpg", null),
                        new PhotoResponse(502L, 1, null, null))));

        mockMvc.perform(get("/api/v1/restaurants/{restaurantId}/reviews/{reviewId}/photos", 1L, 55L)
                        .param("selectedReviewImageId", "502"))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.reviewerNickname").value("하루"))
                .andExpect(jsonPath("$.data.reviewerProfileImageUrl").doesNotExist())
                .andExpect(jsonPath("$.data.selectedIndex").value(1))
                .andExpect(jsonPath("$.data.photos[1].reviewImageId").value(502))
                .andExpect(jsonPath("$.data.photos[1].imageUrl").isEmpty())
                .andExpect(jsonPath("$.data.keywords[0]").value("친절해요"));
    }

    @Test
    void 사진이_없거나_선택한_사진이_다르면_REVIEW_015다() throws Exception {
        given(service.getReviewPhotos(1L, 55L, null))
                .willThrow(new BusinessException(ReviewErrorCode.REVIEW_PHOTO_NOT_FOUND));

        mockMvc.perform(get("/api/v1/restaurants/{restaurantId}/reviews/{reviewId}/photos", 1L, 55L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("REVIEW-015"));
    }

    @Test
    void 잘못된_ID는_400이다() throws Exception {
        mockMvc.perform(get("/api/v1/restaurants/{restaurantId}/reviews/{reviewId}/photos", 1L, 0L))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/restaurants/{restaurantId}/reviews/{reviewId}/photos", 1L, 55L)
                        .param("selectedReviewImageId", "-1"))
                .andExpect(status().isBadRequest());
        verifyNoInteractions(service);
    }
}
