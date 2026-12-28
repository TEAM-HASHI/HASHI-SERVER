-- 서비스 공지 유형(공지·이벤트·업데이트)과 계정별 읽음 상태(#346, NOTIFICATION_NOTICE §4.1).
-- 1) 이미 등록된 공지는 '공지' 유형으로 둔다. 기본값은 이전 버전으로 되돌렸을 때의 등록도 받기 위해 남긴다.
ALTER TABLE support_notice
    ADD COLUMN notice_type VARCHAR(20) NOT NULL DEFAULT 'NOTICE';

-- 2) 로그인 회원이 공지 상세를 처음 본 시각. 회원당 공지 한 건에 한 행이며 다시 봐도 처음 시각을 유지한다.
--    회원 테이블은 다른 모듈 소유라 FK를 두지 않는다. 삭제된 공지는 목록에 나오지 않아 읽음 행을 지우지 않는다.
CREATE TABLE support_notice_read (
    user_id   BIGINT      NOT NULL,
    notice_id BIGINT      NOT NULL,
    read_at   DATETIME(6) NOT NULL,
    PRIMARY KEY (user_id, notice_id),
    CONSTRAINT fk_support_notice_read_notice FOREIGN KEY (notice_id) REFERENCES support_notice (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
