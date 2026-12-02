package org.sopt.hashi.notification.domain;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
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

    /** 같은 푸시 토큰을 가진 다른 기기들 — 재설치로 설치 ID가 바뀌면 옛 행에 같은 토큰이 남는다. */
    @Query("""
            SELECT d.id FROM NotificationDevice d
            WHERE d.pushToken = :pushToken AND d.installationId <> :installationId
            ORDER BY d.id
            """)
    List<Long> findOtherDeviceIdsByPushToken(@Param("pushToken") String pushToken,
                                             @Param("installationId") UUID installationId);

    /** 그 기기가 아직 이 토큰을 갖고 있을 때만 지운다 — ID를 읽은 뒤 기기가 새 토큰을 등록했으면 건드리지 않는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDevice d SET d.pushToken = NULL WHERE d.id = :id AND d.pushToken = :pushToken")
    int clearPushToken(@Param("id") Long id, @Param("pushToken") String pushToken);

    @Query("SELECT d.id FROM NotificationDevice d WHERE d.userId = :userId ORDER BY d.id")
    List<Long> findIdsByUserId(@Param("userId") Long userId);

    /** 그 기기가 아직 이 사용자에 연결돼 있을 때만 끊는다 — 그 사이 다른 사용자가 로그인했으면 건드리지 않는다. */
    @Transactional
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE NotificationDevice d SET d.userId = NULL WHERE d.id = :id AND d.userId = :userId")
    int unlinkUser(@Param("id") Long id, @Param("userId") Long userId);
}
