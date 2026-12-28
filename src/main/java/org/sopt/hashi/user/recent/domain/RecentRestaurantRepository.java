package org.sopt.hashi.user.recent.domain;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RecentRestaurantRepository extends JpaRepository<RecentRestaurant, Long> {
    List<RecentRestaurant> findByUserId(Long userId);

    @Modifying
    @Query("delete from RecentRestaurant r where r.userId = :userId")
    void deleteByUserId(@Param("userId") Long userId);

    @Modifying
    @Query("delete from RecentRestaurant r where r.userId = :userId and r.restaurantId = :restaurantId")
    void deleteByUserIdAndRestaurantId(@Param("userId") Long userId, @Param("restaurantId") Long restaurantId);
}
