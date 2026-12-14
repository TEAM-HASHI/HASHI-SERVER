package org.sopt.hashi.notification.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.LocalDateTime;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.sopt.hashi.BaseTimeEntity;

/**
 * 앱이 설치된 기기 1대의 알림 수신 상태. 설정은 계정이 아니라 기기 단위로 관리한다 — 같은 계정으로 여러 기기에
 * 로그인해도 기기마다 값이 다를 수 있고, 비로그인 기기도 설정을 가진다(NOTIFICATION_SETTINGS §4.2).
 *
 * <p>기기는 클라이언트가 최초 실행 시 만든 설치 ID로 구분한다. 푸시 토큰은 발급 주체가 바꿀 수 있고 알림 권한을
 * 거부하면 없을 수도 있어 식별자로 쓰지 않고 기기에 딸린 값으로만 보관한다.
 *
 * <p>사용자(userId)는 타 모듈 소유라 FK 없이 ID 값으로만 보관한다(architecture.md §5). 비로그인 기기는 null이다.
 *
 * <p>바뀐 컬럼만 UPDATE한다({@code @DynamicUpdate}). 기기 등록(토큰 갱신)·설정 변경·로그아웃 연결 해제가 같은 행을
 * 거의 동시에 고칠 수 있는데, 전체 컬럼을 덮어쓰면 늦게 커밋한 쪽이 읽어 둔 옛 값으로 다른 요청의 변경을 되돌린다.
 */
@Getter
@Entity
@DynamicUpdate
@Table(name = "notification_device")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class NotificationDevice extends BaseTimeEntity {

    /** 앱 내 전체 알림의 초기 상태 — 기기 권한 결과와 무관하게 ON으로 시작한다(§4.1). */
    public static final boolean DEFAULT_PUSH_ENABLED = true;

    /** 광고성 정보 수신 동의의 초기 상태 — 명시적으로 동의하기 전에는 발송 대상이 아니다(§4.3). */
    public static final boolean DEFAULT_MARKETING_CONSENT = false;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "installation_id", length = 36, nullable = false, unique = true, updatable = false)
    private UUID installationId;

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "app_session_id", length = 36)
    private String appSessionId;

    @Enumerated(EnumType.STRING)
    @Column(name = "platform", length = 20, nullable = false)
    private NotificationPlatform platform;

    @Column(name = "push_token", length = 512)
    private String pushToken;

    @Column(name = "push_token_registered_at")
    private LocalDateTime pushTokenRegisteredAt;

    /** 앱 내 전체 알림 — OFF면 예약·공지·광고성 푸시를 모두 보내지 않는다. 휴대폰 OS 알림 권한과는 별개다. */
    @Column(name = "push_enabled", nullable = false)
    private boolean pushEnabled = DEFAULT_PUSH_ENABLED;

    /** 광고성 정보 수신 동의 — 전체 알림과 독립적으로 유지·변경된다. */
    @Column(name = "marketing_consent", nullable = false)
    private boolean marketingConsent = DEFAULT_MARKETING_CONSENT;

    /** 광고성 수신 동의·철회가 마지막으로 바뀐 시각 — 한 번도 바꾸지 않았으면 null. */
    @Column(name = "marketing_consent_changed_at")
    private LocalDateTime marketingConsentChangedAt;

    /** 앱 업데이트·OS 변경 등으로 달라질 수 있는 기기 정보를 최신 값으로 맞춘다. */
    public void changePlatform(NotificationPlatform platform) {
        this.platform = platform;
    }

    public void registerPushToken(String pushToken, LocalDateTime registeredAt) {
        this.pushToken = pushToken;
        this.pushTokenRegisteredAt = registeredAt;
    }

    public void linkUser(Long userId, String appSessionId) {
        this.userId = userId;
        this.appSessionId = appSessionId;
    }

    public boolean isLinkedTo(Long userId, String appSessionId) {
        return userId.equals(this.userId) && (this.appSessionId == null || this.appSessionId.equals(appSessionId));
    }

    public void changePushEnabled(boolean pushEnabled) {
        this.pushEnabled = pushEnabled;
    }

    /** 값이 실제로 바뀔 때만 변경 시각을 기록한다 — 같은 값을 다시 보내도 동의·철회 시점이 밀리지 않는다. */
    public void changeMarketingConsent(boolean marketingConsent, LocalDateTime now) {
        if (this.marketingConsent == marketingConsent) {
            return;
        }
        this.marketingConsent = marketingConsent;
        this.marketingConsentChangedAt = now;
    }
}
