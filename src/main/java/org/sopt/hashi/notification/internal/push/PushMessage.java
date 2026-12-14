package org.sopt.hashi.notification.internal.push;

import org.sopt.hashi.notification.domain.Notification;
import org.sopt.hashi.notification.domain.NotificationType;

/**
 * 기기에 표시할 푸시 한 건. 푸시를 눌렀을 때 앱이 이동할 화면을 정할 수 있도록 유형과 대상 ID를 함께 싣는다.
 *
 * <p>소식 알림의 푸시는 알림함에서와 같은 화면으로 이동하고 읽음 처리할 수 있도록 알림 ID도 싣는다
 * (NOTIFICATION_NEWS §4·§5.1). 공지 푸시는 알림함에 저장하지 않아 알림 ID가 없고, 대상 ID가 공지 ID다
 * (NOTIFICATION_NOTICE §4.3).
 *
 * @param notificationId 소식 알림 ID. 알림함에 없는 푸시(공지)면 null
 * @param type           소식 알림이면 {@link NotificationType}의 이름, 공지 푸시면 {@link #SERVICE_NOTICE}
 * @param targetId       알림이 가리키는 대상의 ID. 대상이 없는 유형이면 null
 */
public record PushMessage(Long notificationId, String type, String title, String body, Long targetId) {

    /** 공지 푸시의 유형 값 — 소식 알림 유형과 겹치지 않는다. 앱은 대상 ID의 공지 상세로 이동한다. */
    public static final String SERVICE_NOTICE = "SERVICE_NOTICE";

    public static PushMessage from(Notification notification) {
        return new PushMessage(notification.getId(), notification.getType().name(), notification.getTitle(),
                notification.getBody(), notification.getTargetId());
    }

    public static PushMessage ofNotice(long noticeId, String title, String body) {
        return new PushMessage(null, SERVICE_NOTICE, title, body, noticeId);
    }
}
