-- 회원 차단(#334) — 차단한 회원과 차단된 회원의 관계. 차단하면 서로의 리뷰와 리뷰 사진을 볼 수 없다.
-- 해제 기능은 없다. 같은 관계는 한 번만 저장한다.
CREATE TABLE user_block (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    blocker_user_id BIGINT NOT NULL,
    blocked_user_id BIGINT NOT NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    -- 중복 차단 방지와 "내가 차단한 회원" 조회
    CONSTRAINT uk_user_block_blocker_blocked UNIQUE (blocker_user_id, blocked_user_id),
    -- "나를 차단한 회원" 조회 — 양방향 노출 제한에 사용한다
    INDEX idx_user_block_blocked (blocked_user_id),
    CONSTRAINT fk_user_block_blocker FOREIGN KEY (blocker_user_id) REFERENCES users (id),
    CONSTRAINT fk_user_block_blocked FOREIGN KEY (blocked_user_id) REFERENCES users (id),
    CONSTRAINT ck_user_block_not_self CHECK (blocker_user_id <> blocked_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
