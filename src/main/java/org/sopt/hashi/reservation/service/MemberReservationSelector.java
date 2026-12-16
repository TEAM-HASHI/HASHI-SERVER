package org.sopt.hashi.reservation.service;

import java.util.Optional;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.web.context.annotation.RequestScope;

@Configuration(proxyBeanMethods = false)
class MemberReservationSelector {
    @Bean
    @Primary
    @RequestScope(proxyMode = ScopedProxyMode.INTERFACES)
    MemberReservations memberReservations(CurrentUserProvider user, ReservationService regular,
                                          Optional<StoreReviewReservations> review) {
        if (user.isStoreReview()) {
            return review.orElseThrow(() -> new BusinessException(ReservationErrorCode.REVIEW_UNAVAILABLE));
        }
        return regular;
    }
}
