package org.sopt.hashi.notification.internal.push;

import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationType;

/**
 * 기기에 표시할 푸시 한 건. 푸시를 눌렀을 때 앱이 알림함에서와 같은 화면으로 이동하고 읽음 처리할 수 있도록
 * 알림 ID·유형·대상 ID를 함께 싣는다(NOTIFICATION_NEWS §4·§5.1).
 *
 * @param targetId 알림이 가리키는 대상의 ID. 대상이 없는 유형이면 null
 */
public record PushMessage(Long notificationId, NotificationType type, String title, String body, Long targetId) {

    public static PushMessage from(Notification notification) {
        return new PushMessage(notification.getId(), notification.getType(), notification.getTitle(),
                notification.getBody(), notification.getTargetId());
    }
}
