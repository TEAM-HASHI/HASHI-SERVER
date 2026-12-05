-- 기기별 알림 수신 설정(#311) — 설정은 계정이 아니라 앱이 설치된 기기 단위로 관리한다.
-- 비로그인 기기도 행을 가지므로 user_id는 NULL을 허용하고, user 모듈과 FK로 묶지 않는다(ID 참조).
CREATE TABLE notification_device (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    installation_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    user_id BIGINT NULL,
    platform VARCHAR(20) NOT NULL,
    push_token VARCHAR(512) CHARACTER SET ascii COLLATE ascii_bin NULL,
    push_enabled BOOLEAN NOT NULL DEFAULT TRUE,
    marketing_consent BOOLEAN NOT NULL DEFAULT FALSE,
    marketing_consent_changed_at DATETIME(6) NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    CONSTRAINT uk_notification_device_installation UNIQUE (installation_id),
    INDEX idx_notification_device_user (user_id),
    INDEX idx_notification_device_push_token (push_token)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
