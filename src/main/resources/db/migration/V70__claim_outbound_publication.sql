ALTER TABLE event_publication
    ADD COLUMN delivery_token BINARY(16) NULL,
    ADD COLUMN delivery_until DATETIME(6) NULL;
