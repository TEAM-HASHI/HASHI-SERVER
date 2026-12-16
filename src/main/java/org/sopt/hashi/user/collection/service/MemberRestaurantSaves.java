package org.sopt.hashi.user.collection.service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.collection.service.CollectionMapSnapshotStore.Snapshot;

public interface MemberRestaurantSaves {
    record Entry(long savedId, Long restaurantId, LocalDateTime savedAt) { }

    Map<Long, List<Long>> byCollection(List<Long> collectionIds);
    List<Long> ids(RestaurantCollection collection);
    List<Entry> entries(RestaurantCollection collection);
    Set<Long> savedIds(Long userId, List<Long> ids);
    List<Long> allIds(Long userId);
    Snapshot snapshot(RestaurantCollection collection, boolean owner);
    long version(Snapshot snapshot, long collectionVersion);
}
