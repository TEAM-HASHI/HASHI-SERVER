package org.sopt.hashi.auth;

import java.util.UUID;

public record AppDeviceLoggedOutEvent(Long userId, UUID installationId, String appSessionId) {
    @Override
    public String toString() {
        return "AppDeviceLoggedOutEvent[userId=" + userId + ", installationId=***, appSessionId=***]";
    }
}
