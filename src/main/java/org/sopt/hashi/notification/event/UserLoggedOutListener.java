package org.sopt.hashi.notification.event;

import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * 회원 로그아웃 이벤트 구독 — 로그아웃한 기기에서 그 회원의 연결을 끊어, 이전 사용자의 알림이 기기에 남지 않게 한다
 * (architecture.md §6). 실패한 publication은 {@code LogoutEventPublicationRecovery}가 재제출한다.
 */
@Component
public class UserLoggedOutListener {

    private final NotificationDeviceService deviceService;

    public UserLoggedOutListener(NotificationDeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @ApplicationModuleListener
    public void on(UserLoggedOutEvent event) {
        deviceService.unlinkLoggedOutUser(event.userId(), event.installationId(), event.appSessionId());
    }
}
