ALTER TABLE notification_device
    ADD COLUMN app_session_id VARCHAR(36) CHARACTER SET ascii COLLATE ascii_bin NULL,
    ADD COLUMN push_token_registered_at DATETIME(6) NULL;
