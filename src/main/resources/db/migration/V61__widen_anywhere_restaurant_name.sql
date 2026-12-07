-- 어디든 예약 식당명 입력 제한을 기획(최대 200자)에 맞춘다(작업 08).
-- utf8mb4 VARCHAR(100)과 VARCHAR(200)은 모두 길이 접두 2바이트라 MySQL 8은 테이블 복사 없이(INPLACE) 늘린다.
-- 식당 주소(VARCHAR(255))는 과거 200자 초과 데이터를 보존하기 위해 줄이지 않는다. 새 입력은 요청 검증에서 200자로 제한한다.
ALTER TABLE reservation
    MODIFY COLUMN restaurant_name VARCHAR(200) NULL,
    ALGORITHM = INPLACE, LOCK = NONE;
