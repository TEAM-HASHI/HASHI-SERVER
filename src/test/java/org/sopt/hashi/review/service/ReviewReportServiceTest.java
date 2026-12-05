package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import java.sql.SQLException;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewReport;
import org.sopt.hashi.review.domain.ReviewReportReason;
import org.sopt.hashi.review.domain.ReviewReportRepository;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.ReportReviewRequest;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.shared.error.ErrorCode;
import org.sopt.hashi.user.UserPort;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReviewReportServiceTest {

    private static final long REPORTER_ID = 7L;
    private static final long AUTHOR_ID = 3L;
    private static final long REVIEW_ID = 100L;

    @Mock private ReviewRepository reviewRepository;
    @Mock private ReviewReportRepository reviewReportRepository;
    @Mock private UserPort userPort;
    @Mock private CurrentUserProvider currentUserProvider;

    private ReviewReportService service;

    @BeforeEach
    void setUp() {
        service = new ReviewReportService(reviewRepository, reviewReportRepository, userPort, currentUserProvider);
    }

    @Test
    void 다른_회원의_리뷰를_사유와_상세_내용으로_신고한다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));

        service.report(REVIEW_ID, new ReportReviewRequest("OBSCENE_OR_ABUSIVE", "욕설이 있어요"));

        ArgumentCaptor<ReviewReport> saved = ArgumentCaptor.forClass(ReviewReport.class);
        verify(reviewReportRepository).saveAndFlush(saved.capture());
        assertThat(saved.getValue().getReviewId()).isEqualTo(REVIEW_ID);
        assertThat(saved.getValue().getReporterUserId()).isEqualTo(REPORTER_ID);
        assertThat(saved.getValue().getReason()).isEqualTo(ReviewReportReason.OBSCENE_OR_ABUSIVE);
        assertThat(saved.getValue().getDetail()).isEqualTo("욕설이 있어요");
    }

    @Test
    void 지원하지_않는_사유는_회원_잠금_전에_거절한다() {
        given(currentUserProvider.currentUserId()).willReturn(REPORTER_ID);

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("ETC", null)),
                ReviewErrorCode.UNSUPPORTED_REPORT_REASON);
        verifyNoInteractions(userPort, reviewRepository, reviewReportRepository);
    }

    @Test
    void 비회원은_신고할_수_없다() {
        given(currentUserProvider.currentUserId())
                .willThrow(new BusinessException(CommonErrorCode.UNAUTHORIZED));

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                CommonErrorCode.UNAUTHORIZED);
        verifyNoInteractions(reviewReportRepository);
    }

    @Test
    void 탈퇴한_회원은_신고할_수_없다() {
        given(currentUserProvider.currentUserId()).willReturn(REPORTER_ID);
        given(userPort.lockActiveUser(REPORTER_ID)).willReturn(false);

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                ReviewErrorCode.REPORTER_NOT_FOUND);
        verifyNoInteractions(reviewReportRepository);
    }

    @Test
    void 없거나_삭제된_리뷰는_신고할_수_없다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.empty());

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                ReviewErrorCode.NOT_FOUND);
        verifyNoInteractions(reviewReportRepository);
    }

    @Test
    void 본인_리뷰는_신고할_수_없다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(REPORTER_ID)));

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                ReviewErrorCode.CANNOT_REPORT_OWN_REVIEW);
        verifyNoInteractions(reviewReportRepository);
    }

    @Test
    void 이미_신고한_리뷰는_다시_저장하지_않는다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));
        given(reviewReportRepository.existsByReporterUserIdAndReviewId(REPORTER_ID, REVIEW_ID)).willReturn(true);

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                ReviewErrorCode.ALREADY_REPORTED);
        verify(reviewReportRepository, never()).saveAndFlush(any());
    }

    @Test
    void 사전_확인_뒤_유니크_제약에_걸리면_이미_신고함으로_변환한다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));
        given(reviewReportRepository.saveAndFlush(any())).willThrow(new DataIntegrityViolationException("duplicate",
                new SQLException("Duplicate entry", "23000", 1062)));

        assertError(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)),
                ReviewErrorCode.ALREADY_REPORTED);
    }

    @Test
    void 유니크_충돌이_아닌_무결성_오류는_이미_신고함으로_숨기지_않는다() {
        givenReporter();
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));
        DataIntegrityViolationException dataTooLong = new DataIntegrityViolationException("too long",
                new SQLException("Data too long", "22001", 1406));
        given(reviewReportRepository.saveAndFlush(any())).willThrow(dataTooLong);

        assertThatThrownBy(() -> service.report(REVIEW_ID, new ReportReviewRequest("PAID_REVIEW", null)))
                .isSameAs(dataTooLong);
    }

    private void givenReporter() {
        given(currentUserProvider.currentUserId()).willReturn(REPORTER_ID);
        given(userPort.lockActiveUser(REPORTER_ID)).willReturn(true);
    }

    private Review review(long authorId) {
        Review review = Review.create(1L, 1L, authorId, 4, "리뷰 내용입니다.");
        ReflectionTestUtils.setField(review, "id", REVIEW_ID);
        return review;
    }

    private void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(expected));
    }
}
