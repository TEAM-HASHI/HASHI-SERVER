package org.sopt.hashi.review.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.ErrorCode;
import org.sopt.hashi.user.UserPort;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class ReviewAuthorBlockServiceTest {

    private static final long VIEWER_ID = 7L;
    private static final long AUTHOR_ID = 3L;
    private static final long RESTAURANT_ID = 20L;
    private static final long REVIEW_ID = 100L;

    @Mock private ReviewRepository reviewRepository;
    @Mock private UserPort userPort;
    @Mock private CurrentUserProvider currentUserProvider;

    private ReviewAuthorBlockService service;

    @BeforeEach
    void setUp() {
        service = new ReviewAuthorBlockService(reviewRepository, userPort, currentUserProvider);
        given(currentUserProvider.currentUserId()).willReturn(VIEWER_ID);
    }

    @Test
    void 리뷰_작성자를_차단하고_같은_식당에서_숨길_리뷰를_돌려준다() {
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));
        given(userPort.blockUser(VIEWER_ID, AUTHOR_ID)).willReturn(true);
        given(reviewRepository.findActiveIdsByRestaurantIdAndUserId(RESTAURANT_ID, AUTHOR_ID))
                .willReturn(List.of(REVIEW_ID, 40L));

        var response = service.blockAuthor(REVIEW_ID);

        assertThat(response.hiddenReviewIds()).containsExactly(REVIEW_ID, 40L);
    }

    @Test
    void 본인_리뷰에서는_차단할_수_없다() {
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(VIEWER_ID)));

        assertError(() -> service.blockAuthor(REVIEW_ID), ReviewErrorCode.CANNOT_BLOCK_SELF);
        verifyNoInteractions(userPort);
    }

    @Test
    void 없거나_삭제된_리뷰는_404다() {
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.empty());

        assertError(() -> service.blockAuthor(REVIEW_ID), ReviewErrorCode.NOT_FOUND);
        verifyNoInteractions(userPort);
    }

    @Test
    void 탈퇴한_회원은_차단할_수_없다() {
        given(reviewRepository.findByIdAndDeletedFalse(REVIEW_ID)).willReturn(Optional.of(review(AUTHOR_ID)));
        given(userPort.blockUser(VIEWER_ID, AUTHOR_ID)).willReturn(false);

        assertError(() -> service.blockAuthor(REVIEW_ID), ReviewErrorCode.BLOCKER_NOT_FOUND);
    }

    private Review review(long authorId) {
        Review review = Review.create(1L, RESTAURANT_ID, authorId, 4, "리뷰 내용입니다.");
        ReflectionTestUtils.setField(review, "id", REVIEW_ID);
        return review;
    }

    private void assertError(Runnable call, ErrorCode expected) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(BusinessException.class, exception ->
                assertThat(exception.getErrorCode()).isEqualTo(expected));
    }
}
