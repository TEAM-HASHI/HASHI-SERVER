package org.sopt.hashi.auth.internal.token;

import java.util.List;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
public class StoreReviewLoginAttempts {
    private final StringRedisTemplate redis;
    private final AuthRedisWrites.Command attempts;

    StoreReviewLoginAttempts(StringRedisTemplate redis, AuthRedisWrites writes) {
        this.redis = redis;
        // 전환 중 쓰기 차단은 따르되 일시적인 요청 횟수를 세션 이관 대상으로 기록하지 않는다.
        this.attempts = writes.untrackedScript(RedisScript.of("""
                local n = redis.call('INCR', KEYS[1])
                if n == 1 then redis.call('EXPIRE', KEYS[1], 60) end
                return n
                """, Long.class));
    }

    public void check(String address) {
        String key = "auth:review:attempts:" + SessionTokenStore.digest(address);
        if (attempts.execute(redis, List.of(key)) > 10) {
            throw new BusinessException(AuthErrorCode.REVIEW_LOGIN_RATE_LIMITED);
        }
    }
}
