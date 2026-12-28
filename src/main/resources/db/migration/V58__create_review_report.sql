-- 리뷰 신고(#325) — 회원이 다른 회원의 리뷰를 신고한 기록. 신고 후에도 리뷰는 그대로 유지한다.
-- 신고 기록은 리뷰와 별도 aggregate라 FK 없이 ID 값으로만 보관한다(리뷰는 soft delete라 ID가 유지된다).
CREATE TABLE review_report (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    review_id BIGINT NOT NULL,
    reporter_user_id BIGINT NOT NULL,
    reason VARCHAR(40) NOT NULL,
    detail VARCHAR(1000) NULL,
    created_at DATETIME(6) NULL,
    updated_at DATETIME(6) NULL,
    -- 같은 회원은 같은 리뷰를 한 번만 신고한다. 동시 요청도 이 제약이 최종으로 막는다.
    -- 리뷰 목록의 조회자별 신고 여부는 (reporter_user_id, review_id) 순서로 읽는다.
    CONSTRAINT uk_review_report_reporter_review UNIQUE (reporter_user_id, review_id),
    -- 리뷰별 신고 내역 확인
    INDEX idx_review_report_review (review_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
