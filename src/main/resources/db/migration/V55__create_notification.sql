-- 소식 알림(#316) — 회원에게 보낸 알림 한 건. 내용은 발송 당시 값을 그대로 보관한다.
-- user 모듈과 FK로 묶지 않고(ID 참조), 알림이 가리키는 대상(예약 등)도 ID 값으로만 둔다.
CREATE TABLE notification (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    type VARCHAR(40) NOT NULL,
    title VARCHAR(100) NOT NULL,
    body VARCHAR(500) NOT NULL,
    target_id BIGINT NULL,
    dedup_key VARCHAR(100) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    read_at DATETIME(6) NULL,
    -- 푸시 발송을 맡은 시각 — 같은 알림의 푸시를 한 번만 보내기 위한 표시(ADR 0006)
    push_sent_at DATETIME(6) NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    -- 같은 사건을 두 번 처리해도 알림은 한 건만 생긴다
    CONSTRAINT uk_notification_user_dedup UNIQUE (user_id, dedup_key),
    -- 알림함 목록(회원별 최신순) — InnoDB 보조 인덱스 끝에 PK가 붙어 (user_id, id) 순으로 읽는다
    INDEX idx_notification_user (user_id),
    -- 안 읽은 알림 존재 여부
    INDEX idx_notification_user_read (user_id, read_at),
    -- 보관 기간이 지난 알림 삭제
    INDEX idx_notification_created_at (created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
