-- 예약 실패 후 재요청 개편(작업 03).
-- 1) 대안 안내 유효기간(실패 처리 후 24시간)의 기준 시각을 UTC로 기록한다.
--    기존 FAILED 예약은 실패 처리 뒤 행이 바뀌지 않으므로 updated_at을 실패 시각으로 본다.
--    updated_at은 앱 JVM 기본 시간대(운영·개발 컨테이너 TZ=Asia/Seoul, UTC+9, 서머타임 없음)로 기록돼 9시간을 뺀다.
ALTER TABLE reservation
    ADD COLUMN failed_at DATETIME(6) NULL;

UPDATE reservation
SET failed_at = DATE_SUB(updated_at, INTERVAL 9 HOUR)
WHERE reservation_status = 'FAILED'
  AND failed_at IS NULL
  AND updated_at IS NOT NULL;

-- 2) 유효기간 안에 재요청 작성 화면에 진입했다는 서버 기록. 실패한 예약 한 건당 한 번만 남는다.
--    예약 행 자체를 바꾸지 않아 실패 예약의 updated_at(알림 연동이 실패 시각으로 사용)을 유지한다.
CREATE TABLE reservation_rebook_entry (
    reservation_id BIGINT      NOT NULL,
    user_id        BIGINT      NOT NULL,
    started_at     DATETIME(6) NOT NULL,
    PRIMARY KEY (reservation_id),
    CONSTRAINT fk_reservation_rebook_entry_reservation
        FOREIGN KEY (reservation_id) REFERENCES reservation (id) ON DELETE CASCADE
);

-- reservation_alternative_time(어드민 대안 시간)은 더 이상 읽거나 쓰지 않는다.
-- 이전 버전으로 되돌릴 수 있도록 이번 배포에서는 남겨 두고, 안정화 후 별도 마이그레이션에서 삭제한다(expand-contract).
