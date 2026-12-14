package org.sopt.hashi.notification.internal.push;

import org.sopt.hashi.support.NoticePushRequestedEvent;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 공지 푸시 발송 요청 구독. 소식 알림의 푸시와 같은 이유로 고정 ID의 비동기 커밋 후 리스너로 받는다
 * (architecture.md §6의 예외, ADR 0006). 아무 기기에도 전달하지 못하고 실패하면 예외가 올라가 publication이
 * 미완료로 남고 재제출기가 다시 보낸다.
 */
class NoticePushListener {

    private final NoticePushDelivery delivery;

    NoticePushListener(NoticePushDelivery delivery) {
        this.delivery = delivery;
    }

    @Async(NotificationPushConfig.PUSH_EXECUTOR)
    @TransactionalEventListener(id = "notification-notice-push-v1")
    public void on(NoticePushRequestedEvent event) {
        delivery.deliver(event);
    }
}
