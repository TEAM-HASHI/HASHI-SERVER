ALTER TABLE auth_account
    MODIFY user_id BIGINT NULL,
    ADD COLUMN pending_expires_at DATETIME(6) NULL,
    ADD INDEX ix_auth_account_pending_expiry (pending_expires_at),
    ADD CONSTRAINT chk_auth_account_signup CHECK (
        (user_id IS NOT NULL AND pending_expires_at IS NULL) OR
        (user_id IS NULL AND provider = 'APPLE' AND pending_expires_at IS NOT NULL)
    );
