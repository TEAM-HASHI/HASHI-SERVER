package org.sopt.hashi.notification.event;

import org.sopt.hashi.auth.UserLoggedOutEvent;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * 회원 로그아웃 이벤트 구독 — 로그아웃한 기기에서 그 회원의 연결을 끊어, 이전 사용자의 알림이 기기에 남지 않게 한다
 * (architecture.md §6). 연결 해제는 멱등이며, 실패한 publication은 {@code LogoutEventPublicationRecovery}가 재제출한다.
 *
 * <p>재제출이 늦어 그 사이 같은 회원이 같은 기기에 다시 로그인했다면 유효한 연결이 끊길 수 있다. 기기 등록은 앱 실행·
 * 로그인 때마다 호출되므로 다음 등록에서 다시 연결된다 — 로그아웃한 회원에게 알림이 계속 가는 쪽보다 안전한 실패다.
 */
@Component
public class UserLoggedOutListener {

    private final NotificationDeviceService deviceService;

    public UserLoggedOutListener(NotificationDeviceService deviceService) {
        this.deviceService = deviceService;
    }

    @ApplicationModuleListener
    public void on(UserLoggedOutEvent event) {
        deviceService.unlinkLoggedOutUser(event.userId(), event.installationId());
    }
}
