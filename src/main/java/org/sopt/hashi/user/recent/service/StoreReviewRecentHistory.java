package org.sopt.hashi.user.recent.service;

import java.util.List;
import java.util.Set;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.collection.service.MemberRestaurantSaves;
import org.sopt.hashi.user.recent.dto.RecentRestaurantListResponse;
import org.sopt.hashi.user.service.StoreReviewRestaurants;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
public class StoreReviewRecentHistory implements RecentRestaurantHistory {
    private final RestaurantPort restaurants;
    private final MemberRestaurantSaves saves;
    private final CurrentUserProvider currentUser;

    StoreReviewRecentHistory(RestaurantPort restaurants, MemberRestaurantSaves saves, CurrentUserProvider currentUser) {
        this.restaurants = restaurants;
        this.saves = saves;
        this.currentUser = currentUser;
    }

    @Override
    public void recordDetail(Long userId, Long restaurantId) {
        // 공유 심사 회원의 방문 이력에는 기록하지 않는다.
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RecentRestaurantListResponse list(String cursor) {
        Long userId = currentUser.currentUserId();
        if (RecentRestaurantService.decode(cursor) != null) {
            return new RecentRestaurantListResponse(List.of(), null, false);
        }
        List<Long> ids = StoreReviewRestaurants.ids(restaurants);
        Set<Long> saved = saves.savedIds(userId, ids);
        var cards = restaurants.findActiveDetails(ids).stream()
                .map(card -> RecentRestaurantListResponse.Card.of(card, saved.contains(card.id()))).toList();
        return new RecentRestaurantListResponse(cards, null, false);
    }
}
