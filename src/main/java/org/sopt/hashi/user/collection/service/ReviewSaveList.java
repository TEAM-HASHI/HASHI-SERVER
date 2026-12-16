package org.sopt.hashi.user.collection.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.collection.service.MemberRestaurantSaves.Entry;

record ReviewSaveList(long version, long lastSavedId, List<Entry> entries) {
    ReviewSaveList {
        entries = List.copyOf(entries);
    }

    static ReviewSaveList samples(List<Long> ids, LocalDateTime createdAt) {
        var rows = new ArrayList<Entry>();
        for (long id : ids) {
            rows.add(new Entry(rows.size() + 1L, id, createdAt));
        }
        return new ReviewSaveList(0, rows.size(), rows);
    }

    List<Long> ids() {
        return entries.stream().map(Entry::restaurantId).toList();
    }

    ReviewSaveList add(Long restaurantId, LocalDateTime savedAt) {
        if (ids().contains(restaurantId)) {
            throw new BusinessException(UserErrorCode.RESTAURANT_ALREADY_SAVED);
        }
        if (entries.size() >= RestaurantCollectionService.MAX_SAVED_RESTAURANTS_PER_COLLECTION) {
            throw new BusinessException(UserErrorCode.SAVED_RESTAURANT_LIMIT_EXCEEDED);
        }
        var next = new ArrayList<>(entries);
        long id = lastSavedId + 1;
        next.add(new Entry(id, restaurantId, savedAt));
        return new ReviewSaveList(version + 1, id, next);
    }

    ReviewSaveList remove(Set<Long> targets) {
        var remaining = entries.stream().filter(row -> !targets.contains(row.restaurantId())).toList();
        if (entries.size() - remaining.size() != targets.size()) {
            throw new BusinessException(UserErrorCode.RESTAURANT_NOT_SAVED);
        }
        return new ReviewSaveList(version + 1, lastSavedId, remaining);
    }
}
