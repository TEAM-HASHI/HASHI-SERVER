package org.sopt.hashi.user.collection.service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.collection.domain.SavedRestaurant;
import org.sopt.hashi.user.collection.domain.SavedRestaurantRepository;
import org.sopt.hashi.user.collection.service.CollectionMapSnapshotStore.Snapshot;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;

@Component
public class DatabaseRestaurantSaves implements MemberRestaurantSaves {
    private final SavedRestaurantRepository saved;

    DatabaseRestaurantSaves(SavedRestaurantRepository saved) {
        this.saved = saved;
    }

    @Override
    public Map<Long, List<Long>> byCollection(List<Long> collectionIds) {
        return saved.findAllByCollection_IdInOrderByIdAsc(collectionIds).stream()
                .collect(Collectors.groupingBy(row -> row.getCollection().getId(),
                        Collectors.mapping(SavedRestaurant::getRestaurantId, Collectors.toList())));
    }

    @Override
    public List<Long> ids(RestaurantCollection collection) {
        return collection.getSavedRestaurants().stream().map(SavedRestaurant::getRestaurantId).toList();
    }

    @Override
    public List<Entry> entries(RestaurantCollection collection) {
        return saved.findAllByCollection_IdOrderByIdDesc(collection.getId()).stream()
                .map(row -> new Entry(row.getId(), row.getRestaurantId(), row.getCreatedAt())).toList();
    }

    @Override
    public Set<Long> savedIds(Long userId, List<Long> ids) {
        return ids.isEmpty() ? Set.of() : Set.copyOf(saved.findSavedRestaurantIds(userId, ids));
    }

    @Override
    public List<Long> allIds(Long userId) {
        return saved.findDistinctRestaurantIdsByUserId(userId);
    }

    @Override
    public Snapshot snapshot(RestaurantCollection collection, boolean owner) {
        var ids = saved.findMapRestaurantIds(collection.getId(),
                PageRequest.of(0, RestaurantCollectionService.MAX_SAVED_RESTAURANTS_PER_COLLECTION + 1));
        return new Snapshot(collection.getId(), collection.getCollectionVersion(), List.copyOf(ids), owner);
    }

    @Override
    public long version(Snapshot snapshot, long collectionVersion) {
        return collectionVersion;
    }
}
