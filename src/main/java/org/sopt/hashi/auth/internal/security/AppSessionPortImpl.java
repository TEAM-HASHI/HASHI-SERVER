package org.sopt.hashi.auth.internal.security;

import java.util.Optional;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.internal.jwt.MemberPrincipal;
import org.sopt.hashi.auth.internal.token.SessionTokenStore;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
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
    public String requireStoreReviewScope() {
        var member = CurrentMember.find().filter(MemberPrincipal::storeReview)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHORIZED));
        String parent = member.appSessionId();
        if (parent == null && member.reviewWebSessionId() != null) {
            parent = sessions.webSessionParent(member.userId(), member.reviewWebSessionId());
        }
        if (parent == null || !sessions.isActiveApp(member.userId(), parent)) {
            throw new BusinessException(CommonErrorCode.UNAUTHORIZED);
        }
        return SessionTokenStore.digest(member.userId() + ":" + parent);
    }

    @Override
    public boolean isActive(AppSession session) {
        return sessions.isActiveApp(session.userId(), session.sid());
    }
}
