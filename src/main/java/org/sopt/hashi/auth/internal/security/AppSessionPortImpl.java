package org.sopt.hashi.auth.internal.security;

import java.util.Optional;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.springframework.stereotype.Component;

@Component
class AppSessionPortImpl implements AppSessionPort {
    private final SessionTokenStore sessions;

    AppSessionPortImpl(SessionTokenStore sessions) {
        this.sessions = sessions;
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
