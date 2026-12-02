CREATE TABLE signup_phone_challenge (
    session_digest BINARY(32) PRIMARY KEY,
    phone_digest BINARY(32) NOT NULL,
    challenge_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    verified BOOLEAN NOT NULL DEFAULT FALSE,
    INDEX ix_signup_challenge_expiry (expires_at)
);

CREATE TABLE signup_phone_rate_limit (
    bucket BINARY(32) PRIMARY KEY,
    expires_at DATETIME(6) NOT NULL,
    hits INT NOT NULL,
    INDEX ix_signup_rate_expiry (expires_at)
);

-- 지급한 번호의 중복 판별값을 보관한다. 회원 ID는 탈퇴 시각을 남기는 데만 쓰고 탈퇴하면 지운다.
-- 보상을 받은 회원이 탈퇴한 지 90일이 지난 행은 다시 지급할 수 있고 정리 작업이 삭제한다.
CREATE TABLE invite_rewarded_phone (
    phone_digest BINARY(32) PRIMARY KEY,
    user_id BIGINT NULL,
    withdrawn_at DATETIME(6) NULL,
    INDEX ix_invite_rewarded_user (user_id),
    INDEX ix_invite_rewarded_withdrawn (withdrawn_at)
);
