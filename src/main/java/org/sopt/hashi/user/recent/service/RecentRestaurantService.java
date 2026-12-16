package org.sopt.hashi.user.recent.service;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.user.code.UserErrorCode;
import org.sopt.hashi.user.collection.domain.SavedRestaurantRepository;
import org.sopt.hashi.user.domain.UserRepository;
import org.sopt.hashi.user.recent.domain.RecentRestaurant;
import org.sopt.hashi.user.recent.domain.RecentRestaurant.Position;
import org.sopt.hashi.user.recent.domain.RecentRestaurantRepository;
import org.sopt.hashi.user.recent.dto.RecentRestaurantListResponse;
import org.sopt.hashi.user.recent.dto.RecentRestaurantRequest;
import org.sopt.hashi.user.recent.dto.RecentRestaurantRequest.Visit;
import org.sopt.hashi.user.service.StoreReviewRestaurants;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RecentRestaurantService {
    private static final int HISTORY_LIMIT = 50;
    private static final int PAGE_SIZE = 10;
    private static final long CLOCK_SKEW_SECONDS = 300;
    private static final Comparator<RecentRestaurant> NEWEST_FIRST = Comparator.comparing(RecentRestaurant::position);

    private final RecentRestaurantRepository history;
    private final UserRepository users;
    private final RestaurantPort restaurants;
    private final SavedRestaurantRepository saves;
    private final CurrentUserProvider currentUser;
    private final Clock clock;

    RecentRestaurantService(RecentRestaurantRepository history, UserRepository users, RestaurantPort restaurants,
                            SavedRestaurantRepository saves, CurrentUserProvider currentUser,
                            @Qualifier("japanClock") Clock clock) {
        this.history = history;
        this.users = users;
        this.restaurants = restaurants;
        this.saves = saves;
        this.currentUser = currentUser;
        this.clock = clock;
    }

    @Transactional
    public void recordDetail(Long userId, Long restaurantId) {
        if (currentUser.isStoreReview()) {
            return;
        }
        // 탈퇴 직후의 상세 요청도 공개 조회 자체는 성공시키고 이력만 생략한다.
        if (users.findByIdForUpdate(userId).isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        LocalDateTime viewedAt = utcTime(now, now);
        List<RecentRestaurant> existing = history.findByUserId(userId);
        // 같은 마이크로초에 상세 요청이 겹쳐도 마지막 요청이 목록의 맨 앞에 온다.
        LocalDateTime latest = existing.stream().map(RecentRestaurant::getViewedAt)
                .filter(java.util.Objects::nonNull).max(LocalDateTime::compareTo).orElse(null);
        if (latest != null && !viewedAt.isAfter(latest)) {
            now = latest.plus(1, ChronoUnit.MICROS).toInstant(ZoneOffset.UTC);
        }
        mergeLocked(userId, existing, List.of(new Visit(restaurantId, now)), now);
    }

    @Transactional
    public void merge(RecentRestaurantRequest request) {
        Long userId = lockCurrentUser();
        mergeLocked(userId, history.findByUserId(userId), request.visits(), clock.instant());
    }

    /** 내 이력에서 식당 하나를 지운다. 이미 없는 식당이어도 성공으로 처리해 재시도를 허용한다. */
    @Transactional
    public void delete(Long restaurantId) {
        history.deleteByUserIdAndRestaurantId(lockCurrentUser(), restaurantId);
    }

    /** 첫 페이지뿐 아니라 계정에 남은 이력 전체를 지운다. 식당, 저장 컬렉션, 다른 회원 이력은 그대로 둔다. */
    @Transactional
    public void deleteAll() {
        history.deleteByUserId(lockCurrentUser());
    }

    // 상세 기록, 기기 이력 병합, 삭제가 같은 회원 행 잠금을 먼저 잡아 순서대로 실행되게 한다.
    private Long lockCurrentUser() {
        Long userId = currentUser.currentUserId();
        users.findByIdForUpdate(userId).orElseThrow(() -> new BusinessException(UserErrorCode.NOT_FOUND));
        return userId;
    }

    private void mergeLocked(Long userId, List<RecentRestaurant> existing, List<Visit> visits, Instant now) {
        Map<Long, RecentRestaurant> byId = existing.stream().collect(Collectors.toMap(
                RecentRestaurant::getRestaurantId, Function.identity()));
        Set<Long> candidateIds = new HashSet<>(byId.keySet());
        visits.forEach(visit -> candidateIds.add(visit.restaurantId()));
        Set<Long> activeIds = Set.copyOf(restaurants.findActiveIds(candidateIds));
        for (Visit visit : visits) {
            LocalDateTime time = utcTime(visit.viewedAt(), now);
            if (activeIds.contains(visit.restaurantId())) {
                RecentRestaurant row = byId.computeIfAbsent(visit.restaurantId(),
                        id -> history.save(new RecentRestaurant(userId, id, time)));
                row.keepLatest(time);
            }
        }
        List<RecentRestaurant> remove = new ArrayList<>();
        List<RecentRestaurant> activeRows = new ArrayList<>();
        for (RecentRestaurant row : byId.values()) {
            if (activeIds.contains(row.getRestaurantId())) {
                activeRows.add(row);
            } else {
                remove.add(row);
            }
        }
        activeRows.sort(NEWEST_FIRST);
        remove.addAll(activeRows.subList(Math.min(HISTORY_LIMIT, activeRows.size()), activeRows.size()));
        if (!remove.isEmpty()) {
            history.deleteAllInBatch(remove);
        }
    }

    private static LocalDateTime utcTime(Instant time, Instant now) {
        if (time == null) {
            return null;
        }
        if (time.isBefore(Instant.EPOCH) || time.isAfter(now.plusSeconds(CLOCK_SKEW_SECONDS))) {
            // 범위 밖의 기기 시각도 식당은 남기되 최근 순위를 올리는 데 사용하지 않는다.
            return null;
        }
        return LocalDateTime.ofInstant(time.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public RecentRestaurantListResponse list(String cursor) {
        Long userId = currentUser.currentUserId();
        Position after = decode(cursor);
        if (currentUser.isStoreReview()) {
            if (after != null) {
                return new RecentRestaurantListResponse(List.of(), null, false);
            }
            var samples = restaurants.findActiveDetails(StoreReviewRestaurants.ids(restaurants)).stream()
                    .map(card -> RecentRestaurantListResponse.Card.of(card, true)).toList();
            return new RecentRestaurantListResponse(samples, null, false);
        }
        List<RecentRestaurant> rows = history.findByUserId(userId).stream()
                .filter(row -> after == null || row.position().compareTo(after) > 0)
                .sorted(NEWEST_FIRST).toList();
        Set<Long> activeIds = Set.copyOf(restaurants.findActiveIds(
                rows.stream().map(RecentRestaurant::getRestaurantId).toList()));
        List<RecentRestaurant> page = rows.stream().filter(row -> activeIds.contains(row.getRestaurantId()))
                .limit(PAGE_SIZE + 1).toList();
        boolean hasNext = page.size() > PAGE_SIZE;
        if (hasNext) {
            page = page.subList(0, PAGE_SIZE);
        }
        if (page.isEmpty()) {
            return new RecentRestaurantListResponse(List.of(), null, false);
        }
        List<Long> ids = page.stream().map(RecentRestaurant::getRestaurantId).toList();
        Set<Long> saved = Set.copyOf(saves.findSavedRestaurantIds(userId, ids));
        List<RecentRestaurantListResponse.Card> cards = restaurants.findActiveDetails(ids).stream()
                .map(card -> RecentRestaurantListResponse.Card.of(card, saved.contains(card.id()))).toList();
        return new RecentRestaurantListResponse(cards, hasNext ? encode(page.getLast().position()) : null, hasNext);
    }

    private static String encode(Position position) {
        return (position.time() == null ? "legacy" : position.time().toString()) + "/" + position.id();
    }

    private static Position decode(String cursor) {
        if (cursor == null) {
            return null;
        }
        String[] parts = cursor.split("/", -1);
        if (parts.length == 2) {
            try {
                long id = Long.parseLong(parts[1]);
                if (id > 0) {
                    return new Position(parts[0].equals("legacy") ? null : LocalDateTime.parse(parts[0]), id);
                }
            } catch (DateTimeException | NumberFormatException ignored) {
                // 다른 요청 파라미터와 같은 400 응답을 사용한다.
            }
        }
        throw new BusinessException(CommonErrorCode.INVALID_INPUT);
    }
}
