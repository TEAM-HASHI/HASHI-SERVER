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

-- 2) 유효기간 안에 재요청 작성 화면에 진입했다는 서버 기록과 그때 발급한 작성 증명(token). 실패한 예약 한 건당 하나다.
--    유효기간이 지나면 증명을 다시 내주지 않고, 만료 뒤 제출은 이 증명을 가진 요청만 받는다.
--    예약 행 자체를 바꾸지 않아 실패 예약의 수정 시각을 건드리지 않는다.
CREATE TABLE reservation_rebook_entry (
    reservation_id BIGINT      NOT NULL,
    user_id        BIGINT      NOT NULL,
    started_at     DATETIME(6) NOT NULL,
    token          VARCHAR(36) NOT NULL,
    PRIMARY KEY (reservation_id),
    CONSTRAINT fk_reservation_rebook_entry_reservation
        FOREIGN KEY (reservation_id) REFERENCES reservation (id) ON DELETE CASCADE
);

-- reservation_alternative_time(어드민 대안 시간)은 더 이상 읽거나 쓰지 않는다.
-- 이전 버전으로 되돌릴 수 있도록 이번 배포에서는 남겨 두고, 안정화 후 별도 마이그레이션에서 삭제한다(expand-contract).

-- 3) 재요청은 실패 예약 한 건당 취소되지 않은 것 하나만 둔다(uk_reservation_original 대체).
--    사용자가 재요청 예약을 취소하면 같은 실패 예약에서 다시 재요청할 수 있다. 취소는 되돌릴 수 없는 상태라 취소된 행이
--    다시 유일성 검사에 들어오지 않는다. FK(fk_reservation_original)는 일반 인덱스로 받친다.
ALTER TABLE reservation
    ADD COLUMN active_original_reservation_id BIGINT
        GENERATED ALWAYS AS (CASE WHEN reservation_status <> 'CANCELED' THEN original_reservation_id END) VIRTUAL,
    ADD INDEX idx_reservation_original (original_reservation_id),
    ADD UNIQUE INDEX uk_reservation_active_original (active_original_reservation_id);

ALTER TABLE reservation
    DROP INDEX uk_reservation_original;
