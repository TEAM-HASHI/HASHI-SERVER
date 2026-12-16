package org.sopt.hashi.user.collection.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.domain.Pageable;

/** 저장 식당 조회 전용 — 쓰기는 애그리거트 루트({@link RestaurantCollection})를 통해서만 한다. */
public interface SavedRestaurantRepository extends JpaRepository<SavedRestaurant, Long> {

    /** 여러 컬렉션의 저장 식당을 저장 순서로 한 번에 읽는다 — 목록의 저장 수·커버 계산용(N+1 방지). */
    List<SavedRestaurant> findAllByCollection_IdInOrderByIdAsc(Collection<Long> collectionIds);

    /** 컬렉션 상세의 저장 식당 — 최신 저장 순. */
    List<SavedRestaurant> findAllByCollection_IdOrderByIdDesc(Long collectionId);

    /** 양수 회원 번호만 집계해 심사용 샘플을 제외하고 같은 소유자의 여러 저장은 한 번만 센다. */
    @Query("select s.restaurantId as restaurantId, count(distinct s.collection.userId) as saveCount "
            + "from SavedRestaurant s where s.restaurantId in :ids and s.collection.userId > 0 group by s.restaurantId")
    List<SaveCount> countOwnersByRestaurantIds(@Param("ids") Collection<Long> ids);

    @Query("select distinct s.restaurantId from SavedRestaurant s "
            + "where s.collection.userId = :userId and s.restaurantId in :ids")
    List<Long> findSavedRestaurantIds(@Param("userId") Long userId, @Param("ids") Collection<Long> ids);

    /** 회원이 하나 이상의 컬렉션에 저장한 식당 ID — 여러 컬렉션에 저장해도 한 번만 센다(#259). */
    @Query("select distinct s.restaurantId from SavedRestaurant s where s.collection.userId = :userId")
    List<Long> findDistinctRestaurantIdsByUserId(@Param("userId") Long userId);

    @Query("select s.restaurantId from SavedRestaurant s where s.collection.id = :collectionId order by s.restaurantId")
    List<Long> findMapRestaurantIds(@Param("collectionId") Long collectionId, Pageable pageable);

    interface SaveCount {
        Long getRestaurantId();
        long getSaveCount();
    }
}
