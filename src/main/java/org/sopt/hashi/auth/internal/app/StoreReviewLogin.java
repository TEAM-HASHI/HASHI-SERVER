package org.sopt.hashi.auth.internal.app;

import java.nio.charset.StandardCharsets;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.StoreReviewProperties;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewLogin {
    private final String loginId;
    private final String passwordHash;
    private final PasswordEncoder encoder;
    private final StoreReviewProvisioner account;
    private final AppAuthService sessions;

    StoreReviewLogin(StoreReviewProperties properties, PasswordEncoder encoder,
                     StoreReviewProvisioner account, AppAuthService sessions) {
        this.loginId = properties.loginId();
        this.passwordHash = properties.passwordHash();
        this.encoder = encoder;
        this.account = account;
        this.sessions = sessions;
    }

    AppAuthService.AppLoginResponse login(String id, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(password, passwordHash) || !loginId.equals(id)) {
            throw new BusinessException(AuthErrorCode.INVALID_CREDENTIALS);
        }
        long userId;
        try {
            userId = account.prepare(true);
        } catch (DataIntegrityViolationException conflict) {
            // 동시 최초 가입의 승자가 커밋한 연결만 새 트랜잭션에서 읽는다. 프로필 일치로 대체하지 않는다.
            userId = account.prepare(false);
        }
        return new AppAuthService.AppLoginResponse(true, sessions.startReviewSession(userId), null);
    }
}
