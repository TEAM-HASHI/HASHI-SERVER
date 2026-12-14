package org.sopt.hashi.notification.domain;

import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * 쓰기는 모두 PK로 한 행씩 고친다(탈퇴 정리만 한 트랜잭션에서 여러 행을 ID 오름차순으로 고친다). 보조 인덱스(푸시 토큰·사용자)를 조건으로 여러 행을 한 번에 고치면 인덱스 →
 * 행 순서로 잠그는데, PK로 고치는 다른 요청은 행 → 인덱스 순서로 잠가 같은 기기에 요청이 겹칠 때 데드락이 난다.
 * 대상 ID를 잠금 없이 먼저 읽고(ID 오름차순) PK로 고치면 잠금 순서가 하나로 맞는다.
 */
public interface NotificationDeviceRepository extends JpaRepository<NotificationDevice, Long> {

    Optional<NotificationDevice> findByInstallationId(UUID installationId);

    @Query("SELECT d.id FROM NotificationDevice d WHERE d.installationId = :installationId")
    Optional<Long> findIdByInstallationId(@Param("installationId") UUID installationId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT d FROM NotificationDevice d WHERE d.id = :id")
    Optional<NotificationDevice> findByIdForUpdate(@Param("id") Long id);

    boolean existsByInstallationId(UUID installationId);

    /**
     * 기기 행이 없을 때만 초기값으로 만든다. 같은 설치 ID의 등록 요청이 동시에 와도 unique 제약 위반 없이
     * 한 행만 생기도록 조회 후 저장 대신 INSERT IGNORE를 쓴다.
     *
     * <p>호출하는 쪽은 트랜잭션 밖에서 불러 이 문장만 따로 커밋해야 한다. 행이 이미 있으면 InnoDB가 중복 검사에서
     * unique 인덱스에 공유 락을 걸고 트랜잭션이 끝날 때까지 쥐는데, 그대로 같은 트랜잭션에서 그 행을 UPDATE하면
     * 같은 기기의 동시 요청끼리 서로의 공유 락을 기다리다 데드락이 난다.
     */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query(value = """
            INSERT IGNORE INTO notification_device
                (installation_id, platform, push_enabled, marketing_consent, created_at, updated_at)
            VALUES (:installationId, :platform, :pushEnabled, :marketingConsent, :now, :now)
            """, nativeQuery = true)
    int insertIfAbsent(@Param("installationId") String installationId,
                       @Param("platform") String platform,
                       @Param("pushEnabled") boolean pushEnabled,
                       @Param("marketingConsent") boolean marketingConsent,
                       @Param("now") LocalDateTime now);

    @Query(value = "SELECT UTC_TIMESTAMP(6)", nativeQuery = true)
    LocalDateTime currentDatabaseTime();

    @Query("""
            SELECT d.id AS id, d.pushTokenRegisteredAt AS registeredAt FROM NotificationDevice d
            WHERE d.pushToken = :pushToken
            ORDER BY d.pushTokenRegisteredAt DESC, d.id DESC
            """)
    List<PushTokenOwner> findPushTokenOwners(@Param("pushToken") String pushToken);

    interface PushTokenOwner {
        Long getId();
        LocalDateTime getRegisteredAt();
    }

    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE NotificationDevice d SET d.pushToken = NULL, d.pushTokenRegisteredAt = NULL
            WHERE d.id = :id AND d.pushToken = :pushToken
              AND (d.pushTokenRegisteredAt IS NULL OR d.pushTokenRegisteredAt < :registeredAt
                   OR (d.pushTokenRegisteredAt = :registeredAt AND d.id < :registrantId))
            """)
    int clearOlderPushToken(@Param("id") Long id, @Param("pushToken") String pushToken,
                            @Param("registeredAt") LocalDateTime registeredAt, @Param("registrantId") Long registrantId);

    /** 그 기기가 아직 이 토큰을 갖고 있을 때만 지운다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDevice d SET d.pushToken = NULL, d.pushTokenRegisteredAt = NULL WHERE d.id = :id AND d.pushToken = :pushToken")
    int clearPushToken(@Param("id") Long id, @Param("pushToken") String pushToken);

    /**
     * 회원에게 푸시를 보낼 토큰 — 전체 알림을 켠 기기만 고르고 같은 토큰은 한 번만 낸다.
     *
     * <p>같은 토큰이 더 최근에 갱신된 다른 기기 행에도 있으면 그 토큰은 뺀다. 재설치 직후 옛 행의 토큰 정리가
     * 새 등록과 겹치면 두 행에 같은 토큰이 잠시 남는데, 그대로 보내면 옛 행에 연결된 회원의 알림이 지금 그 토큰을
     * 쓰는 다른 회원의 기기로 간다.
     */
    @Query("""
            SELECT DISTINCT d.pushToken FROM NotificationDevice d
            WHERE d.userId = :userId AND d.pushEnabled = true AND d.pushToken IS NOT NULL
              AND NOT EXISTS (
                  SELECT 1 FROM NotificationDevice newer
                  WHERE newer.pushToken = d.pushToken
                    AND ((newer.pushTokenRegisteredAt IS NOT NULL
                          AND (d.pushTokenRegisteredAt IS NULL
                               OR newer.pushTokenRegisteredAt > d.pushTokenRegisteredAt
                               OR (newer.pushTokenRegisteredAt = d.pushTokenRegisteredAt AND newer.id > d.id)))
                         OR (newer.pushTokenRegisteredAt IS NULL AND d.pushTokenRegisteredAt IS NULL
                             AND (newer.updatedAt > d.updatedAt
                                  OR (newer.updatedAt = d.updatedAt AND newer.id > d.id)))))
            """)
    List<String> findPushTargetTokensByUserId(@Param("userId") Long userId);

    /**
     * 공지 푸시를 보낼 기기를 기기 ID 순으로 한 묶음 읽는다 — 로그인 여부와 관계없이 전체 알림을 켠 기기가 대상이고,
     * 광고성 푸시면 그중 광고성 정보 수신에 동의한 기기만 고른다(NOTIFICATION_NOTICE §4.3, NOTIFICATION_SETTINGS §4.3).
     *
     * <p>같은 토큰이 더 최근에 갱신된 다른 기기 행에도 있으면 옛 행은 뺀다 — 그 토큰의 수신 설정은 지금 쓰는 기기의
     * 것이어야 한다.
     *
     * @param afterDeviceId 이 ID보다 큰 기기부터 읽는다. 처음이면 0
     */
    @Query("""
            SELECT new org.sopt.hashi.notification.domain.NoticePushTarget(d.id, d.pushToken)
            FROM NotificationDevice d
            WHERE d.id > :afterDeviceId AND d.pushEnabled = true AND d.pushToken IS NOT NULL
              AND (:consentedOnly = false OR d.marketingConsent = true)
              AND NOT EXISTS (
                  SELECT 1 FROM NotificationDevice newer
                  WHERE newer.pushToken = d.pushToken AND newer.updatedAt > d.updatedAt)
            ORDER BY d.id
            """)
    List<NoticePushTarget> findNoticePushTargets(@Param("afterDeviceId") Long afterDeviceId,
                                                 @Param("consentedOnly") boolean consentedOnly,
                                                 Limit limit);

    @Query("SELECT d.id FROM NotificationDevice d WHERE d.pushToken = :pushToken ORDER BY d.id")
    List<Long> findIdsByPushToken(@Param("pushToken") String pushToken);

    @Query("SELECT d.id FROM NotificationDevice d WHERE d.userId = :userId ORDER BY d.id")
    List<Long> findIdsByUserId(@Param("userId") Long userId);

    /** 그 기기가 아직 이 사용자에 연결돼 있을 때만 끊는다 — 그 사이 다른 사용자가 로그인했으면 건드리지 않는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDevice d SET d.userId = NULL, d.appSessionId = NULL WHERE d.id = :id AND d.userId = :userId")
    int unlinkUser(@Param("id") Long id, @Param("userId") Long userId);
}
