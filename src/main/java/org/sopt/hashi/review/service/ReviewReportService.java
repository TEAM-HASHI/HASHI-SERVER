package org.sopt.hashi.review.service;

import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewReport;
import org.sopt.hashi.review.domain.ReviewReportReason;
import org.sopt.hashi.review.domain.ReviewReportRepository;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.ReportReviewRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 리뷰 신고 접수. 신고는 기록만 남기고 리뷰 노출 상태는 바꾸지 않는다(별도 심사 시스템은 범위 밖).
 * 같은 회원·리뷰 조합은 사전 확인 후 DB 유니크 제약으로 한 번 더 막는다.
 */
@Service
public class ReviewReportService {

    private final ReviewRepository reviewRepository;
    private final ReviewReportRepository reviewReportRepository;
    private final UserPort userPort;
    private final CurrentUserProvider currentUserProvider;

    public ReviewReportService(
            ReviewRepository reviewRepository,
            ReviewReportRepository reviewReportRepository,
            UserPort userPort,
            CurrentUserProvider currentUserProvider
    ) {
        this.reviewRepository = reviewRepository;
        this.reviewReportRepository = reviewReportRepository;
        this.userPort = userPort;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional
    public void report(Long reviewId, ReportReviewRequest request) {
        Long reporterId = currentUserProvider.currentUserId();
        ReviewReportReason reason = ReviewReportReason.fromCode(request.reason())
                .orElseThrow(() -> new BusinessException(ReviewErrorCode.UNSUPPORTED_REPORT_REASON));
        // 회원 소유 데이터를 새로 만드는 쓰기 — 탈퇴와의 순서를 강제하고 같은 회원의 동시 신고를 직렬화한다.
        if (!userPort.lockActiveUser(reporterId)) {
            throw new BusinessException(ReviewErrorCode.REPORTER_NOT_FOUND);
        }
        Review review = reviewRepository.findByIdAndDeletedFalse(reviewId)
                .orElseThrow(() -> new BusinessException(ReviewErrorCode.NOT_FOUND));
        if (review.writtenBy(reporterId)) {
            throw new BusinessException(ReviewErrorCode.CANNOT_REPORT_OWN_REVIEW);
        }
        if (reviewReportRepository.existsByReporterUserIdAndReviewId(reporterId, reviewId)) {
            throw new BusinessException(ReviewErrorCode.ALREADY_REPORTED);
        }
        try {
            reviewReportRepository.saveAndFlush(ReviewReport.create(reviewId, reporterId, reason, request.detail()));
        } catch (DataIntegrityViolationException exception) {
            throw new BusinessException(ReviewErrorCode.ALREADY_REPORTED, exception);
        }
    }
}
