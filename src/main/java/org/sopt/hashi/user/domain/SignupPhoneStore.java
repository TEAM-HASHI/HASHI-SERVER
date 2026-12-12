package org.sopt.hashi.user.domain;

import java.time.Duration;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.user.code.UserErrorCode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class SignupPhoneStore {
    private final JdbcTemplate db;
    private final long proofSeconds;

    /**
     * 확인에 성공한 인증은 온보딩 토큰 수명만큼 보관한다. 실제 사용 가능 여부는 같은 온보딩 토큰(세션)이 유효한지로 정해지므로
     * 이 값은 세션을 연장하지 않고, 세션보다 먼저 사라지지 않게 하는 상한이다.
     * 회원의 번호 변경 인증에는 세션이 없어 이 값이 곧 확인 후 프로필 저장까지 허용하는 시간이다.
     * 온보딩 토큰 수명을 바꾸면 번호 변경의 저장 가능 시간도 함께 바뀐다.
     */
    public SignupPhoneStore(JdbcTemplate db, @Value("${jwt.onboarding-token-ttl:30m}") Duration proofTtl) {
        this.db = db;
        this.proofSeconds = proofTtl.toSeconds();
    }

    @Transactional
    public void issue(byte[] actorBucket, byte[] session, byte[] phone, String id) {
        limit(actorBucket);
        db.update("""
                INSERT INTO signup_phone_challenge(session_digest,phone_digest,challenge_id,expires_at)
                VALUES (?,?,?,UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE) AS fresh
                ON DUPLICATE KEY UPDATE phone_digest=fresh.phone_digest, challenge_id=fresh.challenge_id,
                    expires_at=fresh.expires_at, attempts=0, verified=FALSE
                """, session, phone, id);
    }

    private void limit(byte[] bucket) {
        db.update("""
                INSERT INTO signup_phone_rate_limit(bucket,expires_at,hits)
                VALUES (?,UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE,1)
                ON DUPLICATE KEY UPDATE hits=IF(expires_at<=UTC_TIMESTAMP(6),1,hits+1),
                    expires_at=IF(expires_at<=UTC_TIMESTAMP(6),UTC_TIMESTAMP(6) + INTERVAL 5 MINUTE,expires_at)
                """, bucket);
        int hits = db.queryForObject("SELECT hits FROM signup_phone_rate_limit WHERE bucket=?", Integer.class, bucket);
        if (hits > 3) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_LIMIT);
        }
    }

    /** 외부 조회 전에 시도 횟수를 커밋해 실패·동시 요청도 한도에 포함한다. */
    @Transactional
    public boolean beginCheck(byte[] session, byte[] phone, String id) {
        var states = db.query("""
                SELECT verified, attempts FROM signup_phone_challenge
                WHERE session_digest=? AND phone_digest=? AND challenge_id=? AND expires_at>UTC_TIMESTAMP(6)
                FOR UPDATE
                """, (rs, n) -> new State(rs.getBoolean(1), rs.getInt(2)), session, phone, id);
        if (states.isEmpty()) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED);
        }
        var state = states.getFirst();
        if (state.verified()) {
            return false;
        }
        if (state.attempts() >= 5) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_LIMIT);
        }
        db.update("UPDATE signup_phone_challenge SET attempts=attempts+1 WHERE session_digest=?", session);
        return true;
    }
    private record State(boolean verified, int attempts) {}

    /** 발급 후 5분 안에 확인한 요청만 인증한다. 인증한 뒤에는 같은 세션의 가입 완료까지 쓸 수 있게 보관 기한을 늘린다. */
    public void markVerified(byte[] session, byte[] phone, String id) {
        int rows = db.update("""
                UPDATE signup_phone_challenge SET verified=TRUE, expires_at=UTC_TIMESTAMP(6) + INTERVAL ? SECOND
                WHERE session_digest=? AND phone_digest=? AND challenge_id=? AND expires_at>UTC_TIMESTAMP(6)
                """, proofSeconds, session, phone, id);
        if (rows == 0) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED);
        }
    }

    /** 확인 여부와 관계없이 이 세션의 인증 요청을 지운다. 없으면 아무 일도 하지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void discard(byte[] session) {
        db.update("DELETE FROM signup_phone_challenge WHERE session_digest=?", session);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void consume(byte[] session, byte[] phone) {
        int rows = db.update("""
                DELETE FROM signup_phone_challenge WHERE session_digest=? AND phone_digest=?
                    AND verified=TRUE AND expires_at>UTC_TIMESTAMP(6)
                """, session, phone);
        if (rows == 0) {
            throw new BusinessException(UserErrorCode.PHONE_PROOF_REQUIRED);
        }
    }

    /** 이미 지급한 번호는 건너뛴다. 보상을 받은 회원이 탈퇴한 지 90일이 지난 번호만 다시 지급한다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claimReward(byte[] phone, long userId) {
        try {
            db.update("INSERT INTO invite_rewarded_phone(phone_digest,user_id) VALUES (?,?)", phone, userId);
            return true;
        } catch (DuplicateKeyException alreadyRewarded) {
            return db.update("""
                    UPDATE invite_rewarded_phone SET user_id=?, withdrawn_at=NULL
                    WHERE phone_digest=? AND withdrawn_at<UTC_TIMESTAMP(6) - INTERVAL 90 DAY
                    """, userId, phone) == 1;
        }
    }

    /** 보상을 받은 회원이 탈퇴하면 회원 ID를 지우고 재지급 제한 기간의 시작 시각을 남긴다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void releaseOnWithdrawal(long userId) {
        db.update("UPDATE invite_rewarded_phone SET user_id=NULL, withdrawn_at=UTC_TIMESTAMP(6) WHERE user_id=?", userId);
    }

    public void purgeExpired() {
        db.update("DELETE FROM member_phone_verification WHERE phone IS NULL ORDER BY id LIMIT 1000");
        db.update("DELETE FROM signup_phone_challenge WHERE expires_at<=UTC_TIMESTAMP(6) ORDER BY expires_at LIMIT 1000");
        db.update("DELETE FROM signup_phone_rate_limit WHERE expires_at<=UTC_TIMESTAMP(6) ORDER BY expires_at LIMIT 1000");
        db.update("""
                DELETE FROM invite_rewarded_phone WHERE withdrawn_at<UTC_TIMESTAMP(6) - INTERVAL 90 DAY
                ORDER BY withdrawn_at LIMIT 1000
                """);
    }
}
