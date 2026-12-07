package org.sopt.hashi.review.service;

import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.review.code.ReviewErrorCode;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.sopt.hashi.review.dto.BlockReviewAuthorResponse;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.UserPort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 리뷰 카드에서 작성자를 차단한다. 리뷰 목록은 작성자 회원 ID를 노출하지 않으므로 리뷰 ID로 작성자를 찾는다.
 * 차단 관계는 user 모듈이 소유하고, 이미 차단한 작성자를 다시 요청해도 성공으로 응답한다.
 */
@Service
public class ReviewAuthorBlockService {

    private final ReviewRepository reviewRepository;
    private final UserPort userPort;
    private final CurrentUserProvider currentUserProvider;

    public ReviewAuthorBlockService(
            ReviewRepository reviewRepository,
            UserPort userPort,
            CurrentUserProvider currentUserProvider
    ) {
        this.reviewRepository = reviewRepository;
        this.userPort = userPort;
        this.currentUserProvider = currentUserProvider;
    }

    @Transactional
    public BlockReviewAuthorResponse blockAuthor(Long reviewId) {
        Long blockerId = currentUserProvider.currentUserId();
        Review review = reviewRepository.findByIdAndDeletedFalse(reviewId)
                .orElseThrow(() -> new BusinessException(ReviewErrorCode.NOT_FOUND));
        if (review.writtenBy(blockerId)) {
            throw new BusinessException(ReviewErrorCode.CANNOT_BLOCK_SELF);
        }
        if (!userPort.blockUser(blockerId, review.getUserId())) {
            throw new BusinessException(ReviewErrorCode.BLOCKER_NOT_FOUND);
        }
        return new BlockReviewAuthorResponse(reviewRepository.findActiveIdsByRestaurantIdAndUserId(
                review.getRestaurantId(), review.getUserId()));
    }
}
