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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.sopt.hashi.BaseTimeEntity;

/**
 * 회원에게 보낸 소식 알림 한 건. 제목·본문은 발송 당시 내용을 그대로 보관하고, 이후 정보가 바뀌면 고치지 않고
 * 새 알림으로 안내한다(NOTIFICATION_NEWS §5.1).
 *
 * <p>새 알림의 값은 {@link #create}가 검증하고, 행은 {@link NotificationRepository#insertIfAbsent}로만 만든다. 읽음 처리와
 * 발송 표시도 조건부 UPDATE로 하므로 값을 바꾸는 메서드를 두지 않는다.
 *
 * <p>회원(userId)과 알림이 가리키는 대상(targetId, 예약 등)은 타 모듈 소유라 FK 없이 ID 값으로만 보관한다
 * (architecture.md §5). 대상이 없는 유형은 targetId가 null이다.
 */
@Getter
@Entity
@Table(name = "notification")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Notification extends BaseTimeEntity {

    public static final int TITLE_MAX_LENGTH = 100;
    public static final int BODY_MAX_LENGTH = 500;
    public static final int DEDUP_KEY_MAX_LENGTH = 100;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Long userId;

    @Enumerated(EnumType.STRING)
    @Column(name = "type", length = 40, nullable = false, updatable = false)
    private NotificationType type;

    @Column(name = "title", length = TITLE_MAX_LENGTH, nullable = false, updatable = false)
    private String title;

    @Column(name = "body", length = BODY_MAX_LENGTH, nullable = false, updatable = false)
    private String body;

    @Column(name = "target_id", updatable = false)
    private Long targetId;

    /** 알림을 만든 사건의 식별자 — 같은 회원·같은 키의 알림은 한 건만 생긴다. */
    @Column(name = "dedup_key", length = DEDUP_KEY_MAX_LENGTH, nullable = false, updatable = false)
    private String dedupKey;

    /** 읽은 시각 — 읽지 않았으면 null. */
    @Column(name = "read_at")
    private LocalDateTime readAt;

    /** 푸시 발송을 맡은 시각 — 푸시를 보내지 않는 유형이거나 아직 발송 전이면 null. */
    @Column(name = "push_sent_at")
    private LocalDateTime pushSentAt;

    private Notification(Long userId, NotificationType type, String title, String body,
                         Long targetId, String dedupKey) {
        if (userId == null || type == null) {
            throw new IllegalArgumentException("알림의 수신 회원과 유형은 필수다");
        }
        requireText(title, TITLE_MAX_LENGTH, "제목");
        requireText(body, BODY_MAX_LENGTH, "본문");
        requireText(dedupKey, DEDUP_KEY_MAX_LENGTH, "사건 키");
        boolean isPrintableAscii = dedupKey.chars().allMatch(ch -> ch >= 0x21 && ch <= 0x7E);
        if (!isPrintableAscii) {
            throw new IllegalArgumentException("알림의 사건 키는 공백 없는 ASCII 문자여야 한다");
        }
        this.userId = userId;
        this.type = type;
        this.title = title;
        this.body = body;
        this.targetId = targetId;
        this.dedupKey = dedupKey;
    }

    /**
     * 새로 보낼 소식 알림. 제목·본문은 {@link NotificationContent}가 발송 시점의 정보로 완성한 값이다. 여기서 값을 검증하고, 저장은
     * {@link NotificationRepository#insertIfAbsent}가 이 값으로 한다 — 이 객체를 영속화하지는 않는다.
     *
     * @param targetId 알림이 가리키는 대상의 ID(예약 등). 대상이 없는 유형이면 null
     * @param dedupKey 알림을 만든 사건의 식별자. 같은 회원에게 같은 키로 다시 보내면 알림을 새로 만들지 않는다
     */
    public static Notification create(Long userId, NotificationType type, String title, String body,
                                      Long targetId, String dedupKey) {
        return new Notification(userId, type, title, body, targetId, dedupKey);
    }

    public boolean isRead() {
        return readAt != null;
    }

    private static void requireText(String value, int maxLength, String name) {
        if (value == null || value.isBlank() || value.length() > maxLength) {
            throw new IllegalArgumentException("알림의 " + name + "은(는) 1~" + maxLength + "자여야 한다");
        }
    }
}
