package org.sopt.hashi.notification.dto;

import java.time.LocalDateTime;
import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationType;

/**
 * 소식 알림 한 건.
 *
 * @param type     알림 유형 — 이동할 화면은 유형과 대상의 현재 상태로 클라이언트가 정한다
 * @param title    발송 당시의 제목
 * @param body     발송 당시의 본문
 * @param targetId 알림이 가리키는 대상의 ID(예약 알림이면 예약 ID). 대상이 없는 유형이면 null
 * @param read     읽음 여부
 * @param createdAt 알림 생성 시각 — 경과 시간 표시("3분 전")는 클라이언트가 만든다
 */
public record NotificationResponse(Long notificationId, NotificationType type, String title, String body,
                                   Long targetId, boolean read, LocalDateTime createdAt) {

    public static NotificationResponse from(Notification notification) {
        return new NotificationResponse(notification.getId(), notification.getType(), notification.getTitle(),
                notification.getBody(), notification.getTargetId(), notification.isRead(),
                notification.getCreatedAt());
    }
}
