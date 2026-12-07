package org.sopt.hashi.review.web;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import jakarta.validation.constraints.Positive;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.ReviewPhotoDetailResponse;
import org.sopt.hashi.review.service.ReviewPhotoDetailService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 리뷰 사진 상세보기 API. 일반 식당과 오늘의 식당의 사진 탭·리뷰 카드가 함께 사용한다. */
@Validated
@RestController
public class ReviewPhotoDetailController {

    private final ReviewPhotoDetailService reviewPhotoDetailService;

    public ReviewPhotoDetailController(ReviewPhotoDetailService reviewPhotoDetailService) {
        this.reviewPhotoDetailService = reviewPhotoDetailService;
    }

    @Operation(summary = "리뷰 사진 상세보기", description = """
            비회원도 조회할 수 있습니다. 로그인 회원은 USER 토큰을 함께 보내야 차단 관계 작성자의 리뷰가 제외됩니다.
            사진 탭의 리뷰 사진(type=REVIEW)은 응답의 reviewId·reviewImageId를, 리뷰 카드 사진은 reviewId와
            previewImages[].reviewImageId를 사용합니다. 대표·메뉴 사진은 리뷰 정보가 없으므로 이 API를 호출하지 않고
            사진 탭 목록으로 이미지 중심 상세보기를 표시합니다.
            photos는 같은 리뷰의 사진 전체(리뷰에 등록한 순서)이며 selectedIndex 위치의 사진부터 보여줍니다.
            사진이 2장 이상이면 위치 표시(selectedIndex+1 / photos 수)를 사용합니다.
            작성자·별점·작성일·본문·키워드를 함께 내려주며 본문 더보기·접기는 앱이 처리합니다.
            없거나 삭제된 식당은 RESTAURANT-004, 다른 식당·삭제·차단 관계 작성자의 리뷰는 REVIEW-006,
            사진이 없는 리뷰나 이 리뷰에 없는 selectedReviewImageId는 REVIEW-015입니다. 이때 앱은 상세보기를 열지 않습니다.
            media 조회는 최대 한 번입니다. 이미지는 REVIEW_DETAIL 파생본이며 준비되지 않았으면 imageUrl=null로 기본 이미지를 표시합니다.
            """)
    @ApiSuccess(value = CommonSuccessCode.class, codes = {"OK"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT"})
    @ApiException(value = ReviewErrorCode.class, codes = {"RESTAURANT_NOT_FOUND", "NOT_FOUND", "REVIEW_PHOTO_NOT_FOUND"})
    @GetMapping("/api/v1/restaurants/{restaurantId}/reviews/{reviewId}/photos")
    public ResponseEntity<SuccessResponse<ReviewPhotoDetailResponse>> getReviewPhotos(
            @Positive @PathVariable Long restaurantId,
            @Positive @PathVariable Long reviewId,
            @Parameter(description = "선택한 리뷰 사진 ID. 생략하면 첫 번째 사진부터 표시")
            @Positive @RequestParam(required = false) Long selectedReviewImageId
    ) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(SuccessResponse.of(CommonSuccessCode.OK,
                        reviewPhotoDetailService.getReviewPhotos(restaurantId, reviewId, selectedReviewImageId)));
    }
}
