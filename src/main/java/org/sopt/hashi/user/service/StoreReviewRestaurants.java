package org.sopt.hashi.user.service;

import java.util.List;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;

/** 저장·최근 본 목록·지도는 같은 활성 식당을 사용한다. 공개 집계에 들어가는 저장 관계는 만들지 않는다. */
public final class StoreReviewRestaurants {
    public static final String COLLECTION_NAME = "가보고 싶은 맛집";

    private StoreReviewRestaurants() { }

    public static boolean isDefaultCollection(RestaurantCollection collection, Long userId) {
        return collection.isOwnedBy(userId) && !collection.isPublic() && COLLECTION_NAME.equals(collection.getName());
    }

    public static List<Long> ids(RestaurantPort restaurants) {
        return restaurants.findFirstActiveIds(3);
    }
}
