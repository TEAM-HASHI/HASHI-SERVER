package org.sopt.hashi.auth.internal.security;

import java.util.Optional;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.internal.app.AppAuthService;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.springframework.stereotype.Component;

@Component
class AppSessionPortImpl implements AppSessionPort {
    private final AppAuthService appAuth;
    private final CurrentUserProviderImpl currentUser;
    private final SessionTokenStore sessions;

    AppSessionPortImpl(AppAuthService appAuth, CurrentUserProviderImpl currentUser, SessionTokenStore sessions) {
        this.appAuth = appAuth;
        this.currentUser = currentUser;
        this.sessions = sessions;
    }

    @Override
    public AppSession logout(String refreshToken, boolean allowInactive) {
        return appAuth.logout(refreshToken, allowInactive);
    }

    @Override
    public Optional<AppSession> currentAppSession() {
        return currentUser.currentAppSession();
    }

    @Override
    public boolean isActive(AppSession session) {
        return sessions.isActiveApp(session.userId(), session.sid());
    }
}
