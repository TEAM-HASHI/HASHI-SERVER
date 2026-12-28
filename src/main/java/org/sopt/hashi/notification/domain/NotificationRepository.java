package org.sopt.hashi.notification.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface NotificationRepository extends JpaRepository<Notification, Long> {

    /**
     * 같은 회원·같은 사건 키의 알림이 없을 때만 만든다. 이벤트 재처리로 같은 사건이 다시 와도 unique 제약 위반 없이
     * 한 건만 남도록 INSERT IGNORE를 쓴다. 1이면 새로 만든 것이고 0이면 이미 있던 것이다.
     */
    @Modifying
    @Query(value = """
            INSERT IGNORE INTO notification
                (user_id, type, title, body, target_id, dedup_key, created_at, updated_at)
            VALUES (:userId, :type, :title, :body, :targetId, :dedupKey, :now, :now)
            """, nativeQuery = true)
    int insertIfAbsent(@Param("userId") Long userId,
                       @Param("type") String type,
                       @Param("title") String title,
                       @Param("body") String body,
                       @Param("targetId") Long targetId,
                       @Param("dedupKey") String dedupKey,
                       @Param("now") LocalDateTime now);

    Optional<Notification> findByUserIdAndDedupKey(Long userId, String dedupKey);

    List<Notification> findByUserIdOrderByIdDesc(Long userId, Pageable pageable);

    List<Notification> findByUserIdAndIdLessThanOrderByIdDesc(Long userId, Long cursor, Pageable pageable);

    boolean existsByUserIdAndReadAtIsNull(Long userId);

    boolean existsByIdAndUserId(Long id, Long userId);

    /** 본인의 안 읽은 알림일 때만 읽음으로 바꾼다. 이미 읽은 알림은 처음 읽은 시각을 유지한다. */
    @Modifying
    @Query("""
            UPDATE Notification n SET n.readAt = :now
            WHERE n.id = :id AND n.userId = :userId AND n.readAt IS NULL
            """)
    int markRead(@Param("id") Long id, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    /**
     * 이 알림의 푸시 발송을 맡는다. 아무도 맡지 않았을 때만 1을 돌려주므로, 같은 발송 요청이 다시 제출돼
     * 겹쳐 실행돼도 한쪽만 보낸다.
     */
    @Transactional
    @Modifying
    @Query("UPDATE Notification n SET n.pushSentAt = :now WHERE n.id = :id AND n.pushSentAt IS NULL")
    int claimPush(@Param("id") Long id, @Param("now") LocalDateTime now);

    /** 발송에 실패해 다시 시도할 수 있도록 맡은 표시를 푼다. */
    @Transactional
    @Modifying
    @Query("UPDATE Notification n SET n.pushSentAt = NULL WHERE n.id = :id")
    int releasePush(@Param("id") Long id);

    /**
     * 지울 알림의 ID를 앞에서 읽은 마지막 ID 다음부터 읽는다. 지운 결과가 조회에 보이는지에 기대지 않고 앞으로만
     * 나아가므로, 다른 트랜잭션이 먼저 지운 행이 스냅샷에 계속 보여도 같은 묶음을 되풀이하지 않는다.
     */
    @Query("SELECT n.id FROM Notification n WHERE n.userId = :userId AND n.id > :afterId ORDER BY n.id")
    List<Long> findIdsByUserIdAfter(@Param("userId") Long userId, @Param("afterId") Long afterId,
                                    Pageable pageable);

    @Query("SELECT n.id FROM Notification n WHERE n.createdAt < :cutoff AND n.id > :afterId ORDER BY n.id")
    List<Long> findIdsCreatedBeforeAfter(@Param("cutoff") LocalDateTime cutoff, @Param("afterId") Long afterId,
                                         Pageable pageable);
}
