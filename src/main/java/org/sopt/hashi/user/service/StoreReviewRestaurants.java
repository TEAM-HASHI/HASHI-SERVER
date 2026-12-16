package org.sopt.hashi.user.service;

import java.util.List;
import org.sopt.hashi.restaurant.RestaurantPort;

/** 저장·최근 본 목록·지도는 같은 활성 식당을 사용한다. 공개 집계에 들어가는 저장 관계는 만들지 않는다. */
public final class StoreReviewRestaurants {
    private StoreReviewRestaurants() { }

    public static List<Long> ids(RestaurantPort restaurants) {
        return restaurants.findFirstActiveIds(3);
    }
}
