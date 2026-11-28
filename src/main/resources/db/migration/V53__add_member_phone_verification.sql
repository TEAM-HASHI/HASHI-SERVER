ALTER TABLE users
    ADD COLUMN phone_verified BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN phone_revision BIGINT NOT NULL DEFAULT 0;

-- 이전 버전의 서버가 연락처를 수정해도 기존 인증과 진행 중인 요청을 무효화한다.
CREATE TRIGGER users_phone_changed BEFORE UPDATE ON users FOR EACH ROW
SET NEW.phone_revision = OLD.phone_revision + (NEW.phone <> OLD.phone),
    NEW.phone_verified = IF(NEW.phone <> OLD.phone, FALSE, NEW.phone_verified);
