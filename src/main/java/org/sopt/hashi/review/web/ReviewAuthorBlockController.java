package org.sopt.hashi.review.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.constraints.Positive;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.BlockReviewAuthorResponse;
import org.sopt.hashi.review.service.ReviewAuthorBlockService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 리뷰 작성자 차단 API. 일반 식당과 오늘의 식당 리뷰 화면이 함께 사용한다. */
@Validated
@RestController
@RequestMapping("/api/v1/reviews")
public class ReviewAuthorBlockController {

    private final ReviewAuthorBlockService reviewAuthorBlockService;

    public ReviewAuthorBlockController(ReviewAuthorBlockService reviewAuthorBlockService) {
        this.reviewAuthorBlockService = reviewAuthorBlockService;
    }

    @Operation(summary = "리뷰 작성자 차단", description = """
            로그인 회원(USER 토큰)만 다른 회원의 리뷰 작성자를 차단할 수 있습니다. 비회원은 401, 온보딩·어드민 토큰은 403입니다.
            차단하면 서로의 리뷰와 리뷰 사진이 리뷰 목록·사진 탭·리뷰 사진 상세에서 보이지 않습니다. 해제 기능은 없습니다.
            이미 차단한 작성자를 다시 요청해도 200입니다. 성공하면 앱은 응답의 hiddenReviewIds(같은 식당에서 그 작성자가 쓴
            리뷰)를 현재 목록에서 모두 제거합니다. 작성자 회원 ID는 노출하지 않습니다.
            본인 리뷰는 403 REVIEW-013, 없거나 삭제된 리뷰는 404 REVIEW-006입니다.
            평점·리뷰 수 집계는 차단과 무관하게 전체 기준을 유지합니다.
            """)
    @ApiSuccess(value = CommonSuccessCode.class, codes = {"OK"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = ReviewErrorCode.class, codes = {"CANNOT_BLOCK_SELF", "NOT_FOUND", "BLOCKER_NOT_FOUND"})
    @PostMapping("/{reviewId}/author-blocks")
    public SuccessResponse<BlockReviewAuthorResponse> blockAuthor(@Positive @PathVariable Long reviewId) {
        return SuccessResponse.of(CommonSuccessCode.OK, reviewAuthorBlockService.blockAuthor(reviewId));
    }
}
