-- 마이페이지 이벤트 배너. display_order가 있으면 활성 배너이고 그 값이 노출 순서다.
-- 유일 제약과 범위 제약으로 활성 배너가 5개를 넘거나 같은 순서를 두 배너가 쓰는 상태를 DB에서 막는다.
CREATE TABLE support_event_banner (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    image_asset_id CHAR(36) NOT NULL,
    link_url VARCHAR(2000) NULL,
    display_order INT NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    UNIQUE KEY uk_support_event_banner_asset (image_asset_id),
    UNIQUE KEY uk_support_event_banner_order (display_order),
    CONSTRAINT ck_support_event_banner_order CHECK (display_order BETWEEN 1 AND 5)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
