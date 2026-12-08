package org.sopt.hashi.support.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.sopt.hashi.support.NoticeSummaryInfo;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NoticeRepository extends JpaRepository<Notice, Long> {
    Optional<Notice> findByIdAndDeletedFalseAndPublishedAtIsNotNull(Long id);
    Optional<Notice> findByIdAndDeletedFalse(Long id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from Notice n where n.id = :id and n.deleted = false")
    Optional<Notice> findForUpdate(@Param("id") Long id);

    @Query("""
            select new org.sopt.hashi.support.NoticeSummaryInfo(
                n.id, n.type, n.title, n.publishedAt, coalesce(n.modifiedAfterPublicationAt, n.publishedAt),
                n.createdAt, n.updatedAt)
            from Notice n where n.deleted = false and n.publishedAt is not null
            and (:before is null or n.publishedAt < :before
                or (n.publishedAt = :before and n.id < :id))
            order by n.publishedAt desc, n.id desc
            """)
    List<NoticeSummaryInfo> findPublished(@Param("before") LocalDateTime before, @Param("id") Long id, Limit limit);

    @Query(value = """
            select new org.sopt.hashi.support.NoticeSummaryInfo(
                n.id, n.type, n.title, n.publishedAt, coalesce(n.modifiedAfterPublicationAt, n.publishedAt),
                n.createdAt, n.updatedAt)
            from Notice n where n.deleted = false order by n.id desc
            """, countQuery = "select count(n) from Notice n where n.deleted = false")
    Page<NoticeSummaryInfo> findAdminPage(Pageable pageable);

    /** 회원이 상세를 본 공지 ID. 목록 한 페이지의 ID만 넘긴다. */
    @Query(value = """
            select notice_id from support_notice_read
            where user_id = :userId and notice_id in (:noticeIds)
            """, nativeQuery = true)
    List<Long> findReadNoticeIds(@Param("userId") Long userId, @Param("noticeIds") Collection<Long> noticeIds);

    /** 회원의 공지 읽음을 기록한다. 이미 읽었으면 처음 읽은 시각을 유지한다(동시 요청에도 한 행). */
    @Modifying
    @Query(value = """
            insert into support_notice_read (user_id, notice_id, read_at)
            values (:userId, :noticeId, :readAt)
            on duplicate key update notice_id = notice_id
            """, nativeQuery = true)
    void markRead(@Param("userId") Long userId, @Param("noticeId") Long noticeId,
                  @Param("readAt") LocalDateTime readAt);
}
