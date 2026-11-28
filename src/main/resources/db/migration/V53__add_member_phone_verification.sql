-- 번호를 수정·삭제하면 예전 인증 행의 연락처가 즉시 NULL이 된다. 같은 번호의 재등록은 새 ID를 받는다.
CREATE TABLE member_phone_verification (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    phone VARCHAR(20) NULL,
    verified BOOLEAN NOT NULL DEFAULT FALSE,
    CONSTRAINT uk_member_phone_verification_phone UNIQUE (phone),
    CONSTRAINT fk_member_phone_verification_phone FOREIGN KEY (phone) REFERENCES users(phone)
        ON UPDATE SET NULL ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
