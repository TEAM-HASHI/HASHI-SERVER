package org.sopt.hashi.notification.event;

import org.sopt.hashi.notification.domain.NotificationContent;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.review.ReviewRewardedEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * 리뷰 보상 지급 이벤트 구독 — 리뷰 작성 트랜잭션이 커밋된 뒤 별도 트랜잭션에서 포인트 지급 알림을 보낸다
 * (architecture.md §6). 알림은 리뷰 한 건에 한 번만 만들어져 재제출돼도 결과가 같다.
 */
@Component
public class ReviewRewardedListener {

    private final NotificationService notificationService;

    public ReviewRewardedListener(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @ApplicationModuleListener
    public void on(ReviewRewardedEvent event) {
        notificationService.send(event.userId(), NotificationContent.pointRewarded(event.reviewId()));
    }
}
