package org.sopt.hashi.reservation.domain;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.sopt.hashi.reservation.ReservationStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReservationRepository extends JpaRepository<Reservation, Long>, ReservationLockRepository {

    /**
     * 이 실패 예약에서 만든 재요청 중 취소되지 않은 것. 실패 예약 한 건에 이런 예약은 최대 한 건이다
     * (uk_reservation_active_original). 사용자가 재요청 예약을 취소하면 비어 같은 실패 예약에서 다시 재요청할 수 있다.
     */
    default Optional<Reservation> findActiveRebook(Long originalReservationId) {
        return findFirstByOriginalReservationIdAndReservationStatusNot(originalReservationId, ReservationStatus.CANCELED);
    }

    Optional<Reservation> findFirstByOriginalReservationIdAndReservationStatusNot(Long originalReservationId,
                                                                                ReservationStatus status);

    /** 이 실패 예약에서 재요청을 한 번이라도 만들었는지(취소된 것 포함). */
    boolean existsByOriginalReservationId(Long originalReservationId);

    /**
     * 같은 재요청 흐름(원 예약 → 재요청 → 재요청 …)에서 실패 처리된 예약들의 방문 일시. 주어진 예약에서
     * original_reservation_id를 따라 처음 예약까지 거슬러 올라간다. 거절된 정확한 날짜·시간 조합만 담는다.
     */
    default List<LocalDateTime> findRejectedTimesInRebookChain(Long id) {
        List<Long> failedIds = findFailedIdsInRebookChain(id);
        return failedIds.isEmpty() ? List.of() : findReservedAtByIdIn(failedIds);
    }

    /**
     * 재요청 흐름을 원 예약 쪽으로 거슬러 올라가며 실패 상태인 예약 ID를 모은다(MySQL 8 재귀 CTE). original_reservation_id는
     * 수정 불가·FK이고 항상 더 오래된 예약을 가리켜 순환이 없다. 깊이는 cte_max_recursion_depth(기본 1000)까지다.
     */
    @Query(value = """
            with recursive chain (id, original_reservation_id, reservation_status) as (
                select id, original_reservation_id, reservation_status from reservation where id = :id
                union all
                select r.id, r.original_reservation_id, r.reservation_status
                from reservation r join chain c on r.id = c.original_reservation_id
            )
            select id from chain where reservation_status = 'FAILED'
            """, nativeQuery = true)
    List<Long> findFailedIdsInRebookChain(@Param("id") Long id);

    @Query("select distinct r.reservedAt from Reservation r where r.id in :ids order by r.reservedAt")
    List<LocalDateTime> findReservedAtByIdIn(@Param("ids") Collection<Long> ids);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id")
    Optional<Reservation> findForUpdate(@Param("id") Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Reservation r where r.id = :id and r.userId = :userId")
    Optional<Reservation> findOwnedForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    /** 여러 예약을 리뷰/목록 화면에서 일괄 enrich하기 위한 조회. */
    List<Reservation> findByIdIn(Collection<Long> reservationIds);

    /** 사용자의 방문 완료 예약을 방문 일시와 ID 기준 최신순으로 조회한다. */
    List<Reservation> findByUserIdAndReservationStatusOrderByReservedAtDescIdDesc(
            Long userId, ReservationStatus reservationStatus);

    /** 어드민 목록 — 전체 사용자 대상 상태 필터 offset 페이지(정렬은 Pageable의 Sort로 지정). */
    Page<Reservation> findByReservationStatus(ReservationStatus reservationStatus, Pageable pageable);

    /** 커서 페이지네이션 첫 페이지 — 최신(id 내림차순)부터. */
    List<Reservation> findByUserIdOrderByIdDesc(Long userId, Pageable pageable);

    /** 커서 페이지네이션 다음 페이지 — 커서(id) 이전의 예약을 최신순으로. */
    List<Reservation> findByUserIdAndIdLessThanOrderByIdDesc(Long userId, Long cursor, Pageable pageable);

    /** 상태 필터 첫 페이지. */
    List<Reservation> findByUserIdAndReservationStatusInOrderByIdDesc(
            Long userId, Collection<ReservationStatus> statuses, Pageable pageable);

    /** 상태 필터 다음 페이지. */
    List<Reservation> findByUserIdAndReservationStatusInAndIdLessThanOrderByIdDesc(
            Long userId, Collection<ReservationStatus> statuses, Long cursor, Pageable pageable);

    /** 내 예약 전체 건수 — 목록 응답 totalCount용. */
    long countByUserId(Long userId);

    /** 내 예약 상태 필터 건수 — 목록 응답 totalCount용. */
    long countByUserIdAndReservationStatusIn(Long userId, Collection<ReservationStatus> statuses);

    /** 해당 상태이고 입금 기한이 {@code after} 뒤, {@code until} 이전(포함)인 예약 — 입금 기한 임박 안내 대상. */
    @Query("""
            select r from Reservation r
            where r.reservationStatus = :status and r.paymentDeadline > :after and r.paymentDeadline <= :until
            order by r.id
            """)
    List<Reservation> findByStatusAndPaymentDeadline(@Param("status") ReservationStatus status,
                                                     @Param("after") Instant after,
                                                     @Param("until") Instant until);

    /** 해당 상태이고 방문 일시가 {@code from} 이상 {@code to} 미만인 예약 — 방문 전날·리뷰 작성 안내 대상. */
    @Query("""
            select r from Reservation r
            where r.reservationStatus = :status and r.reservedAt >= :from and r.reservedAt < :to
            order by r.id
            """)
    List<Reservation> findByStatusAndReservedAt(@Param("status") ReservationStatus status,
                                                @Param("from") LocalDateTime from,
                                                @Param("to") LocalDateTime to);

    /**
     * 이 회원의 실패한 예약 중 {@code restaurantId}를 대안 식당으로 제시했고 실패 처리 시각({@code failedAt})이
     * {@code since}보다 뒤인 예약의 ID. 최근에 실패한 것부터 준다. 대안 화면 만료 판정({@link Reservation#alternativesOpenAt})과
     * 같은 기준·경계(정각 = 만료)를 쓴다 — 수정 시각은 감사용 컬럼이라 기한 판단에 쓰지 않는다.
     */
    @Query("""
            select r.id from Reservation r
            where r.userId = :userId and r.reservationStatus = org.sopt.hashi.reservation.ReservationStatus.FAILED
              and :restaurantId member of r.alternativeRestaurantIds and r.failedAt > :since
            order by r.failedAt desc, r.id desc
            """)
    List<Long> findAlternativeSourceIds(@Param("userId") Long userId, @Param("restaurantId") Long restaurantId,
                                        @Param("since") Instant since, Pageable pageable);

    /** 탈퇴 조건 — 아직 끝나지 않은(방문 완료·취소가 아닌) 예약이 있는지. */
    boolean existsByUserIdAndReservationStatusIn(Long userId, Collection<ReservationStatus> statuses);
}
