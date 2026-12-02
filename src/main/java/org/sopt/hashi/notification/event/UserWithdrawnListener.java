package org.sopt.hashi.notification.event;

import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.sopt.hashi.notification.service.NotificationService;
import org.sopt.hashi.user.UserWithdrawnEvent;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * 회원 탈퇴 이벤트 구독 — 탈퇴 트랜잭션이 커밋된 뒤 별도 트랜잭션에서 탈퇴 회원의 기기 연결을 끊고 소식 알림을 지운다
 * (architecture.md §6·§8). 둘 다 멱등이라 Event Publication Registry가 재제출해도 결과가 같다.
 *
 * <p>point 모듈에 같은 이름의 리스너가 있어 빈 이름을 따로 준다.
 */
@Component("notificationUserWithdrawnListener")
public class UserWithdrawnListener {

    private final NotificationDeviceService deviceService;
    private final NotificationService notificationService;

    public UserWithdrawnListener(NotificationDeviceService deviceService,
                                 NotificationService notificationService) {
        this.deviceService = deviceService;
        this.notificationService = notificationService;
    }

    @ApplicationModuleListener
    public void on(UserWithdrawnEvent event) {
        deviceService.unlinkWithdrawnUser(event.userId());
        notificationService.deleteWithdrawnUserNotifications(event.userId());
    }
}
