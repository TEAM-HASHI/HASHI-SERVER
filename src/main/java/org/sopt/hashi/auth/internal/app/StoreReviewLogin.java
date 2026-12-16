package org.sopt.hashi.auth.internal.app;

import java.nio.charset.StandardCharsets;
import org.sopt.hashi.auth.StoreReviewAccount;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class StoreReviewLogin {
    private final String loginId;
    private final String passwordHash;
    private final PasswordEncoder encoder;
    private final StoreReviewAccount account;
    private final AppAuthService sessions;

    StoreReviewLogin(@Value("${hashi.auth.review.login-id}") String loginId,
                     @Value("${hashi.auth.review.password-hash}") String passwordHash,
                     PasswordEncoder encoder, StoreReviewAccount account, AppAuthService sessions) {
        if (loginId.isBlank() || loginId.length() > 64 || !loginId.equals(loginId.strip())
                || !passwordHash.matches("[$]2[aby][$]1[0-4][$][./A-Za-z0-9]{53}")) {
            throw new IllegalArgumentException("심사 로그인 ID와 BCrypt 해시 설정을 확인해 주세요.");
        }
        this.loginId = loginId;
        this.passwordHash = passwordHash;
        this.encoder = encoder;
        this.account = account;
        this.sessions = sessions;
    }

    AppAuthService.AppLoginResponse login(String id, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72
                || !encoder.matches(password, passwordHash) || !loginId.equals(id)) {
            throw new BusinessException(AuthErrorCode.INVALID_CREDENTIALS);
        }
        if (!account.prepare()) {
            throw new BusinessException(AuthErrorCode.APP_AUTH_UNAVAILABLE);
        }
        return new AppAuthService.AppLoginResponse(true, sessions.startSession(StoreReviewAccount.USER_ID), null);
    }
}
