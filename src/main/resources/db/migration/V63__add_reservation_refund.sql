-- 어드민이 환불 완료 처리한 예약의 실제 환불 금액과 처리 시각(UTC). 처리하지 않은 예약은 둘 다 NULL이다.
ALTER TABLE reservation
    ADD COLUMN refunded_amount DECIMAL(15, 2) NULL,
    ADD COLUMN refunded_at DATETIME(6) NULL;
