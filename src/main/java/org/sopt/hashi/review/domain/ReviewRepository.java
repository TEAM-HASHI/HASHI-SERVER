package org.sopt.hashi.review.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewRepository extends JpaRepository<Review, Long> {

    /** 회원 ID는 1부터 시작하므로 제외 대상이 없을 때 IN 목록을 채우는 값으로 쓴다. */
    List<Long> NO_EXCLUDED_USER = List.of(0L);

    static Collection<Long> excludedUsersOrNone(Collection<Long> userIds) {
        return userIds == null || userIds.isEmpty() ? NO_EXCLUDED_USER : userIds;
    }

    boolean existsByReservationId(Long reservationId);

    Optional<Review> findByReservationId(Long reservationId);

    List<Review> findByReservationIdIn(Collection<Long> reservationIds);

    Optional<Review> findByIdAndUserIdAndDeletedFalse(Long reviewId, Long userId);

    Optional<Review> findByIdAndDeletedFalse(Long reviewId);

    @Query("""
            select r.id
            from Review r
            where r.restaurantId = :restaurantId
              and r.userId = :userId
              and r.deleted = false
            order by r.id desc
            """)
    List<Long> findActiveIdsByRestaurantIdAndUserId(
            @Param("restaurantId") Long restaurantId,
            @Param("userId") Long userId
    );

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            select r
            from Review r
            where r.id = :reviewId
              and r.userId = :userId
              and r.deleted = false
            """)
    Optional<Review> findOwnedActiveForUpdate(
            @Param("reviewId") Long reviewId,
            @Param("userId") Long userId
    );

    long countByUserIdAndDeletedFalse(Long userId);

    List<Review> findByUserIdAndDeletedFalseOrderByIdDesc(Long userId, Pageable pageable);

    List<Review> findByUserIdAndDeletedFalseAndIdLessThanOrderByIdDesc(
            Long userId, Long cursor, Pageable pageable);

    Optional<Review> findByIdAndRestaurantIdAndDeletedFalse(Long id, Long restaurantId);

    long countByRestaurantIdAndDeletedFalse(Long restaurantId);

    @Query("""
            select avg(r.rating.value)
            from Review r
            where r.restaurantId = :restaurantId
              and r.deleted = false
            """)
    Double averageRatingByRestaurantId(@Param("restaurantId") Long restaurantId);

    @Query("""
            select r.rating.value as rating, count(r) as count
            from Review r
            where r.restaurantId = :restaurantId
              and r.deleted = false
            group by r.rating.value
            """)
    List<RatingCount> countByRating(@Param("restaurantId") Long restaurantId);

    /**
     * 공개 리뷰 목록 페이지. excludedUserIds는 조회자와 차단 관계인 작성자이며 페이지 조회 전에 제외한다.
     * 빈 IN 목록을 피하려고 제외 대상이 없으면 존재하지 않는 ID(0) 하나를 넘긴다({@link #NO_EXCLUDED_USER}).
     */
    @Query("""
            select r
            from Review r
            where r.restaurantId = :restaurantId
              and r.deleted = false
              and r.userId not in :excludedUserIds
              and (:cursorCreatedAt is null
                   or r.createdAt < :cursorCreatedAt
                   or (r.createdAt = :cursorCreatedAt and r.id < :cursorId))
            order by r.createdAt desc, r.id desc
            """)
    List<Review> findLatestPage(
            @Param("restaurantId") Long restaurantId,
            @Param("excludedUserIds") Collection<Long> excludedUserIds,
            @Param("cursorCreatedAt") LocalDateTime cursorCreatedAt,
            @Param("cursorId") Long cursorId,
            Pageable pageable
    );

    @Query("""
            select r
            from Review r
            where r.restaurantId = :restaurantId
              and r.deleted = false
              and r.userId not in :excludedUserIds
              and (:cursorRating is null
                   or r.rating.value < :cursorRating
                   or (r.rating.value = :cursorRating and r.id < :cursorId))
            order by r.rating.value desc, r.id desc
            """)
    List<Review> findRatingHighPage(
            @Param("restaurantId") Long restaurantId,
            @Param("excludedUserIds") Collection<Long> excludedUserIds,
            @Param("cursorRating") Integer cursorRating,
            @Param("cursorId") Long cursorId,
            Pageable pageable
    );

    @Query("""
            select r
            from Review r
            where r.restaurantId = :restaurantId
              and r.deleted = false
              and r.userId not in :excludedUserIds
              and (:cursorRating is null
                   or r.rating.value > :cursorRating
                   or (r.rating.value = :cursorRating and r.id < :cursorId))
            order by r.rating.value asc, r.id desc
            """)
    List<Review> findRatingLowPage(
            @Param("restaurantId") Long restaurantId,
            @Param("excludedUserIds") Collection<Long> excludedUserIds,
            @Param("cursorRating") Integer cursorRating,
            @Param("cursorId") Long cursorId,
            Pageable pageable
    );

    interface RatingCount {

        Integer getRating();

        Long getCount();
    }
}
