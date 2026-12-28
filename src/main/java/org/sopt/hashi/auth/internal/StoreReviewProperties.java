package org.sopt.hashi.auth.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "hashi.auth.review")
public record StoreReviewProperties(boolean enabled, String loginId, String passwordHash) {
    public StoreReviewProperties {
        if (enabled && (loginId == null || loginId.isBlank() || loginId.length() > 64
                || !loginId.equals(loginId.strip()) || passwordHash == null
                || !passwordHash.matches("[$]2[aby][$]1[0-4][$][./A-Za-z0-9]{53}"))) {
            throw new IllegalArgumentException("심사 로그인 ID와 BCrypt 해시 설정을 확인해 주세요.");
        }
    }

    @Override
    public String toString() {
        return "StoreReviewProperties[enabled=" + enabled + "]";
    }
}
