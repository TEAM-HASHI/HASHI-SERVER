package org.sopt.hashi.notification.domain;

import java.time.LocalDateTime;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface NoticePushDispatchRepository extends JpaRepository<NoticePushDispatch, Long> {

    /**
     * 이 발송 요청을 맡는다. 아무도 맡지 않았을 때만 1을 돌려주므로, 같은 요청이 다시 제출돼 겹쳐 실행돼도
     * 한쪽만 보낸다.
     */
    @Transactional
    @Modifying
    @Query(value = """
            INSERT IGNORE INTO notification_notice_push (request_id, notice_id, advertising, created_at)
            VALUES (:requestId, :noticeId, :advertising, :now)
            """, nativeQuery = true)
    int claim(@Param("requestId") String requestId,
              @Param("noticeId") Long noticeId,
              @Param("advertising") boolean advertising,
              @Param("now") LocalDateTime now);

    /** 아무 기기에도 전달하지 못해 다시 시도할 수 있도록 맡은 표시를 지운다. */
    @Transactional
    @Modifying
    @Query("DELETE FROM NoticePushDispatch d WHERE d.requestId = :requestId")
    int release(@Param("requestId") String requestId);
}
