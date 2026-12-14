package org.sopt.hashi.auth;

import java.util.Optional;

public interface AppSessionPort {

    AppSession logout(String refreshToken, boolean allowInactive);

    Optional<AppSession> currentAppSession();

    boolean isActive(AppSession session);

    record AppSession(Long userId, String sid) { }
}
