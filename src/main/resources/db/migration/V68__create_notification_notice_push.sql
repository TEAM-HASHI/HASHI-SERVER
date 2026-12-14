-- 공지 푸시 발송 기록(#375) — 운영자의 발송 요청 한 건을 한 번만 보내기 위한 표시다.
-- 같은 요청이 다시 전달돼도 request_id 유일 제약으로 한쪽만 발송을 맡는다(ADR 0006).
-- support 모듈과 FK로 묶지 않고 공지는 ID 값으로만 둔다.
CREATE TABLE notification_notice_push (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    request_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    notice_id BIGINT NOT NULL,
    advertising TINYINT(1) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT uk_notification_notice_push_request UNIQUE (request_id),
    INDEX idx_notification_notice_push_notice (notice_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
