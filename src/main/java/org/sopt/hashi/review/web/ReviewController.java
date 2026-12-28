package org.sopt.hashi.review.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.RestaurantReviewResponse;
import org.sopt.hashi.review.service.ReviewService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Validated
@RestController
@RequestMapping("/api/v1/restaurants/{restaurantId}/reviews")
public class ReviewController {

    private final ReviewService reviewService;

    public ReviewController(ReviewService reviewService) {
        this.reviewService = reviewService;
    }

    @Operation(summary = "식당 리뷰 목록 조회", description = """
            비회원도 조회할 수 있습니다. 일반 식당과 오늘의 식당 리뷰 화면이 함께 사용합니다.
            로그인 회원은 Authorization 헤더에 USER 토큰을 함께 보내야 content[].mine과 content[].reported가 채워집니다.
            토큰이 없거나 만료·무효이면 비회원과 같이 두 값 모두 false입니다.
            mine=true인 리뷰에는 차단·신고 메뉴를 표시하지 않고, reported=true인 리뷰에서 신고하기를 선택하면
            신고 화면으로 이동하지 않고 이미 신고한 리뷰라는 토스트를 표시합니다.
            로그인 회원 토큰을 보내면 조회자가 차단했거나 조회자를 차단한 작성자의 리뷰는 목록에서 제외합니다.
            만료·무효 토큰은 비회원으로 처리되어 차단 제외도 적용되지 않으므로 토큰을 갱신한 뒤 호출하세요.
            averageRating·reviewCount·ratingDistribution은 차단과 무관한 전체 기준이므로 목록 끝은 hasNext로 판단하세요.
            응답이 조회자마다 달라 Cache-Control: no-store로 내려줍니다.
            """)
    @ApiSuccess(value = CommonSuccessCode.class, codes = {"OK"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @ApiException(value = ReviewErrorCode.class, codes = {"UNSUPPORTED_SORT", "RESTAURANT_NOT_FOUND"})
    @GetMapping
    public ResponseEntity<SuccessResponse<RestaurantReviewResponse>> getRestaurantReviews(
            @Positive @PathVariable Long restaurantId,
            @RequestParam(required = false) String sort,
            @Positive @RequestParam(required = false) Long cursor,
            @Min(1) @Max(50) @RequestParam(required = false) Integer size
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(SuccessResponse.of(CommonSuccessCode.OK,
                reviewService.getRestaurantReviews(restaurantId, sort, cursor, size)));
    }
}
