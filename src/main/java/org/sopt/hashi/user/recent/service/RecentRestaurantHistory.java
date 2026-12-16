package org.sopt.hashi.user.recent.service;

import org.sopt.hashi.user.recent.dto.RecentRestaurantListResponse;

public interface RecentRestaurantHistory {
    void recordDetail(Long userId, Long restaurantId);

    RecentRestaurantListResponse list(String cursor);
}
