package org.sopt.hashi.support.domain;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventBannerRepository extends JpaRepository<EventBanner, Long> {

    @Query("select b from EventBanner b where b.displayOrder is not null order by b.displayOrder")
    List<EventBanner> findActiveInOrder();

    /** 활성 배너를 노출 순서대로, 이어서 비활성 배너를 최근 등록순으로 조회한다. */
    @Query(value = """
            select b from EventBanner b
            order by case when b.displayOrder is null then 1 else 0 end, b.displayOrder, b.id desc
            """, countQuery = "select count(b) from EventBanner b")
    Page<EventBanner> findAdminPage(Pageable pageable);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from EventBanner b where b.id = :id")
    Optional<EventBanner> findForUpdate(@Param("id") Long id);

    /**
     * 활성 상태·순서를 바꾸는 요청끼리 직렬화하기 위해 전체 배너를 PK 순서로 잠근다.
     * 배너는 운영자가 직접 등록하는 소수의 행이므로 전체 잠금 비용은 작다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from EventBanner b order by b.id")
    List<EventBanner> findAllForUpdate();
}
