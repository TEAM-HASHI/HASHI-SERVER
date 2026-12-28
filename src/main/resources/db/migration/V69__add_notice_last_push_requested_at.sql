-- 같은 공지의 푸시를 짧은 간격으로 다시 보내지 않도록 마지막 푸시 발송 요청 시각을 남긴다(#375).
-- 버튼을 두 번 누르거나 운영자 두 명이 동시에 요청해도 한 번만 받아들이는 데 쓴다.
-- 한 번도 요청하지 않은 공지는 NULL이다. 컬럼을 모르는 이전 버전은 이 값을 읽거나 쓰지 않는다.
ALTER TABLE support_notice
    ADD COLUMN last_push_requested_at DATETIME(6) NULL;
