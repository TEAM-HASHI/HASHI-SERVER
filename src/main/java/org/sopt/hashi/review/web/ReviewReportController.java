package org.sopt.hashi.review.web;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.dto.ReportReviewRequest;
import org.sopt.hashi.review.service.ReviewReportService;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.CommonSuccessCode;
import org.sopt.hashi.shared.response.SuccessResponse;
import org.sopt.hashi.shared.swagger.ApiException;
import org.sopt.hashi.shared.swagger.ApiSuccess;
import org.springframework.http.HttpStatus;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** 리뷰 신고 API. 일반 식당과 오늘의 식당 리뷰 화면이 함께 사용한다. */
@Validated
@RestController
@RequestMapping("/api/v1/reviews")
public class ReviewReportController {

    private final ReviewReportService reviewReportService;

    public ReviewReportController(ReviewReportService reviewReportService) {
        this.reviewReportService = reviewReportService;
    }

    @Operation(summary = "리뷰 신고", description = """
            로그인 회원(USER 토큰)만 다른 회원의 리뷰를 신고할 수 있습니다. 비회원은 401, 온보딩·어드민 토큰은 403입니다.
            reason은 7개 코드 중 하나가 필수이며 detail은 선택(최대 1000자)입니다.
            같은 리뷰는 한 번만 신고할 수 있고 다시 요청하면 409 REVIEW-011입니다.
            앱은 리뷰 목록의 reported=true인 리뷰에서 신고하기를 선택하면 화면 이동 없이 안내 토스트를 표시합니다.
            본인 리뷰는 403 REVIEW-010, 없거나 삭제된 리뷰는 404 REVIEW-006입니다. 신고한 리뷰는 목록에 그대로 남습니다.
            """)
    @ApiSuccess(value = CommonSuccessCode.class, codes = {"CREATED"})
    @ApiException(value = CommonErrorCode.class, codes = {"INVALID_INPUT", "UNAUTHORIZED", "FORBIDDEN"})
    @ApiException(value = ReviewErrorCode.class, codes = {"UNSUPPORTED_REPORT_REASON", "CANNOT_REPORT_OWN_REVIEW",
            "ALREADY_REPORTED", "NOT_FOUND", "REPORTER_NOT_FOUND"})
    @ResponseStatus(HttpStatus.CREATED)
    @PostMapping("/{reviewId}/reports")
    public SuccessResponse<Void> report(
            @Positive @PathVariable Long reviewId,
            @Valid @RequestBody ReportReviewRequest request
    ) {
        reviewReportService.report(reviewId, request);
        return SuccessResponse.of(CommonSuccessCode.CREATED);
    }
}
