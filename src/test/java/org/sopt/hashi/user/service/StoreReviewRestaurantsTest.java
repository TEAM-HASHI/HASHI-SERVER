package org.sopt.hashi.user.service;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.sopt.hashi.user.collection.domain.CollectionColor;
import org.sopt.hashi.user.collection.domain.CollectionVisibility;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;

class StoreReviewRestaurantsTest {
    @ParameterizedTest
    @CsvSource({
            "1, 가보고 싶은 맛집, PRIVATE, true",
            "2, 가보고 싶은 맛집, PRIVATE, false",
            "1, 가보고 싶은 맛집, PUBLIC, false",
            "1, 다른 컬렉션, PRIVATE, false"
    })
    void 본인의_심사용_비공개_컬렉션만_사용한다(long owner, String name, CollectionVisibility visibility, boolean expected) {
        var collection = RestaurantCollection.create(owner, name, CollectionColor.ORANGE, null, visibility);
        assertThat(StoreReviewRestaurants.isDefaultCollection(collection, 1L)).isEqualTo(expected);
    }
}
