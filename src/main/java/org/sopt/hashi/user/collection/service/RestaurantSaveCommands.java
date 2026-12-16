package org.sopt.hashi.user.collection.service;

import java.util.List;
import org.sopt.hashi.user.collection.dto.RestaurantCollectionResponse;
import org.sopt.hashi.user.collection.dto.SaveRestaurantRequest;

public interface RestaurantSaveCommands {
    RestaurantCollectionResponse saveRestaurant(Long collectionId, SaveRestaurantRequest request);
    RestaurantCollectionResponse removeRestaurants(Long collectionId, List<Long> restaurantIds);
}
