package org.sopt.hashi.auth.internal.security;

import java.util.Optional;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.internal.app.AppAuthService;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.springframework.stereotype.Component;

@Component
class AppSessionPortImpl implements AppSessionPort {
    private final AppAuthService appAuth;
    private final SessionTokenStore sessions;

    AppSessionPortImpl(AppAuthService appAuth, SessionTokenStore sessions) {
        this.appAuth = appAuth;
        this.sessions = sessions;
    }

    @Override
    public AppSession logout(String refreshToken, boolean allowInactive) {
        return appAuth.logout(refreshToken, allowInactive);
    }

    @Override
    public Optional<AppSession> currentAppSession() {
        return CurrentMember.find()
                .filter(member -> member.appSessionId() != null)
                .map(member -> new AppSession(member.userId(), member.appSessionId()));
    }

    @Override
    public boolean isActive(AppSession session) {
        return sessions.isActiveApp(session.userId(), session.sid());
    }
}
