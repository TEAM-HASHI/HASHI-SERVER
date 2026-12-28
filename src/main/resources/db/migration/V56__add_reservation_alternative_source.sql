-- 실패한 예약에서 대안으로 제시한 식당에 새로 낸 예약이면, 그 실패한 예약을 가리킨다.
-- original_reservation_id(대안 시간 재예약, 원 예약당 1건)와 달리 한 실패 예약에 여러 건이 연결될 수 있다.
ALTER TABLE reservation
    ADD COLUMN alternative_source_reservation_id BIGINT NULL,
    ADD CONSTRAINT fk_reservation_alternative_source
        FOREIGN KEY (alternative_source_reservation_id) REFERENCES reservation (id);
