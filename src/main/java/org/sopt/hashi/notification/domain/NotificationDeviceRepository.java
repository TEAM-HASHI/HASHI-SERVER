package org.sopt.hashi.notification.domain;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface NotificationDeviceRepository extends JpaRepository<NotificationDevice, Long> {

    Optional<NotificationDevice> findByInstallationId(UUID installationId);

    /**
     * 기기 행이 없을 때만 초기값으로 만든다. 같은 설치 ID의 등록 요청이 동시에 와도 unique 제약 위반 없이
     * 한 행만 생기도록 조회 후 저장 대신 INSERT IGNORE를 쓴다.
     */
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

    /** 한 푸시 토큰은 한 기기에만 둔다 — 재설치로 설치 ID가 바뀐 옛 행에 같은 토큰이 남으면 푸시가 중복 발송된다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            UPDATE NotificationDevice d
            SET d.pushToken = NULL
            WHERE d.pushToken = :pushToken AND d.installationId <> :installationId
            """)
    int clearPushTokenFromOtherDevices(@Param("pushToken") String pushToken,
                                       @Param("installationId") UUID installationId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDevice d SET d.userId = NULL WHERE d.userId = :userId")
    int unlinkAllByUserId(@Param("userId") Long userId);
}
