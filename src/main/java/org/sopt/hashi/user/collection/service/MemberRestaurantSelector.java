package org.sopt.hashi.user.collection.service;

import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.user.recent.service.RecentRestaurantHistory;
import org.sopt.hashi.user.recent.service.RecentRestaurantService;
import org.sopt.hashi.user.recent.service.StoreReviewRecentHistory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.ScopedProxyMode;
import org.springframework.web.context.annotation.RequestScope;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class MemberRestaurantSelector {
    private final CurrentUserProvider user;

    MemberRestaurantSelector(CurrentUserProvider user) {
        this.user = user;
    }

    private <T> T select(T regular, T review) {
        return user.isStoreReview() ? review : regular;
    }

    @Bean
    @Primary
    @RequestScope(proxyMode = ScopedProxyMode.INTERFACES)
    MemberRestaurantSaves memberRestaurantSaves(DatabaseRestaurantSaves regular,
                                               StoreReviewRestaurantSaves review) {
        return select(regular, review);
    }

    @Bean
    @Primary
    @RequestScope(proxyMode = ScopedProxyMode.INTERFACES)
    RestaurantSaveCommands restaurantSaveCommands(RestaurantCollectionService regular,
                                                  StoreReviewRestaurantSaves review) {
        return select(regular, review);
    }

    @Bean
    @Primary
    @RequestScope(proxyMode = ScopedProxyMode.INTERFACES)
    RecentRestaurantHistory recentRestaurantHistory(RecentRestaurantService regular,
                                                     StoreReviewRecentHistory review) {
        return select(regular, review);
    }
}
