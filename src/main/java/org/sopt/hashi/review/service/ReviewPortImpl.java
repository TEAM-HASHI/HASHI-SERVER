package org.sopt.hashi.review.service;

import java.util.Collection;
import java.util.Set;
import java.util.stream.Collectors;
import org.sopt.hashi.review.ReviewPort;
import org.sopt.hashi.review.domain.Review;
import org.sopt.hashi.review.domain.ReviewRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** review 공개 포트 구현. */
@Component
class ReviewPortImpl implements ReviewPort {

    private final ReviewRepository reviewRepository;

    ReviewPortImpl(ReviewRepository reviewRepository) {
        this.reviewRepository = reviewRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> findReviewedReservationIds(Collection<Long> reservationIds) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            return Set.of();
        }
        return reviewRepository.findByReservationIdIn(reservationIds).stream()
                .map(Review::getReservationId)
                .collect(Collectors.toUnmodifiableSet());
    }
}
