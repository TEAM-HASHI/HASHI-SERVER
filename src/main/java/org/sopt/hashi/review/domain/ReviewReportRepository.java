package org.sopt.hashi.review.domain;

import java.util.Collection;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ReviewReportRepository extends JpaRepository<ReviewReport, Long> {

    boolean existsByReporterUserIdAndReviewId(Long reporterUserId, Long reviewId);

    /** 조회자가 신고한 리뷰 ID만 돌려준다. 리뷰 목록 한 페이지를 한 번의 쿼리로 확인한다. */
    @Query("""
            select rr.reviewId
            from ReviewReport rr
            where rr.reporterUserId = :reporterUserId
              and rr.reviewId in :reviewIds
            """)
    List<Long> findReportedReviewIds(
            @Param("reporterUserId") Long reporterUserId,
            @Param("reviewIds") Collection<Long> reviewIds
    );
}
