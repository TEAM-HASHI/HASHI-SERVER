package org.sopt.hashi.notification.internal.push;

import org.sopt.hashi.notification.internal.event.NotificationPushRequestedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 푸시 발송 요청 구독. 제공자 호출이 DB 트랜잭션과 알림을 만든 스레드를 점유하지 않도록, 일반 모듈 리스너 대신
 * 고정 ID의 비동기 커밋 후 리스너로 받는다(architecture.md §6의 예외, ADR 0006). 발송에 실패하면 예외가 올라가
 * publication이 미완료로 남고 재제출기가 다시 보낸다.
 */
class NotificationPushListener {

    private final NotificationPushDelivery delivery;

    NotificationPushListener(NotificationPushDelivery delivery) {
        this.delivery = delivery;
    }

    @Async(NotificationPushConfig.PUSH_EXECUTOR)
    @TransactionalEventListener(id = "notification-push-v1")
    public void on(NotificationPushRequestedEvent event) {
        delivery.deliver(event.notificationId());
    }
}
