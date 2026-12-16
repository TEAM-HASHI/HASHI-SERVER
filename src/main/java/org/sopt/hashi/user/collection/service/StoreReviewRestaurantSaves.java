package org.sopt.hashi.user.collection.service;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.collection.domain.RestaurantCollectionRepository;
import org.sopt.hashi.user.collection.dto.RestaurantCollectionResponse;
import org.sopt.hashi.user.collection.dto.SaveRestaurantRequest;
import org.sopt.hashi.user.collection.service.CollectionMapSnapshotStore.Snapshot;
import org.sopt.hashi.user.service.StoreReviewRestaurants;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
@Transactional(readOnly = true)
class StoreReviewRestaurantSaves implements MemberRestaurantSaves, RestaurantSaveCommands {
    private final ReviewSaveStore store;
    private final CurrentUserProvider user;
    private final RestaurantCollectionRepository collections;
    private final RestaurantCollectionService headers;
    private final DatabaseRestaurantSaves database;
    private final RestaurantPort restaurants;
    private final Clock clock;

    StoreReviewRestaurantSaves(ReviewSaveStore store, CurrentUserProvider user, RestaurantCollectionRepository collections,
                               RestaurantCollectionService headers, DatabaseRestaurantSaves database,
                               RestaurantPort restaurants, @Qualifier("japanClock") Clock clock) {
        this.store = store;
        this.user = user;
        this.collections = collections;
        this.headers = headers;
        this.database = database;
        this.restaurants = restaurants;
        this.clock = clock;
    }

    @Override
    public RestaurantCollectionResponse saveRestaurant(Long collectionId, SaveRestaurantRequest request) {
        var collection = owned(collectionId);
        if (!restaurants.existsActiveById(request.restaurantId())) {
            throw new BusinessException(UserErrorCode.RESTAURANT_NOT_FOUND);
        }
        return update(collection, rows -> rows.add(request.restaurantId(), LocalDateTime.now(clock)));
    }

    @Override
    public RestaurantCollectionResponse removeRestaurants(Long collectionId, List<Long> restaurantIds) {
        var targets = RestaurantCollectionService.distinctIds(restaurantIds);
        return update(owned(collectionId), rows -> rows.remove(targets));
    }

    private RestaurantCollectionResponse update(RestaurantCollection collection, UnaryOperator<ReviewSaveList> change) {
        return store.update(collection, change, next -> headers.toResponse(collection, true, next.ids()));
    }

    @Override
    public Map<Long, List<Long>> byCollection(List<Long> collectionIds) {
        var collection = primary(user.currentUserId());
        return collectionIds.contains(collection.getId()) ? Map.of(collection.getId(), store.read(collection).ids()) : Map.of();
    }

    @Override
    public List<Long> ids(RestaurantCollection collection) {
        return isPrimary(collection) ? store.read(collection).ids() : database.ids(collection);
    }

    @Override
    public List<Entry> entries(RestaurantCollection collection) {
        return isPrimary(collection) ? store.read(collection).entries() : database.entries(collection);
    }

    @Override
    public Set<Long> savedIds(Long userId, List<Long> ids) {
        var saved = Set.copyOf(allIds(userId));
        return ids.stream().filter(saved::contains).collect(Collectors.toSet());
    }

    @Override
    public List<Long> allIds(Long userId) {
        return store.read(primary(userId)).ids();
    }

    @Override
    public Snapshot snapshot(RestaurantCollection collection) {
        if (!isPrimary(collection)) {
            return database.snapshot(collection);
        }
        var list = store.read(collection);
        return new Snapshot(collection.getId(), collection.getCollectionVersion(), list.ids(), list.version());
    }

    @Override
    public long saveVersion(Long collectionId) {
        return store.version(collectionId);
    }

    private boolean isPrimary(RestaurantCollection collection) {
        return StoreReviewRestaurants.isDefaultCollection(collection, user.currentUserId());
    }

    private RestaurantCollection primary(Long userId) {
        return collections.findByUserIdAndName(userId, StoreReviewRestaurants.COLLECTION_NAME)
                .filter(collection -> StoreReviewRestaurants.isDefaultCollection(collection, userId))
                .orElseThrow(() -> new BusinessException(UserErrorCode.COLLECTION_NOT_FOUND));
    }

    private RestaurantCollection owned(Long id) {
        var collection = primary(user.currentUserId());
        if (!collection.getId().equals(id)) {
            throw new BusinessException(UserErrorCode.COLLECTION_NOT_FOUND);
        }
        return collection;
    }
}
