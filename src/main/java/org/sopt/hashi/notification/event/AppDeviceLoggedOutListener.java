package org.sopt.hashi.notification.event;

import org.sopt.hashi.auth.AppDeviceLoggedOutEvent;
import org.sopt.hashi.notification.service.NotificationDeviceService;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
class AppDeviceLoggedOutListener {

    private final NotificationDeviceService devices;

    AppDeviceLoggedOutListener(NotificationDeviceService devices) {
        this.devices = devices;
    }

    @EventListener
    void on(AppDeviceLoggedOutEvent event) {
        devices.unlinkLoggedOutApp(event.userId(), event.installationId(), event.appSessionId());
    }
}
