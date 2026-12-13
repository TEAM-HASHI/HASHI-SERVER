package org.sopt.hashi.auth.internal.token;

import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/** 이전 원본에서만 Lua로 쓰기 전에 변경 가능한 키를 기록한다. 단일 Redis DB 전용이다. */
record AuthRedisWrites(boolean tracking) {
    static final String TRACKING = "${hashi.auth.migration.tracking:false}";
    private static final String MARK = """
            redis.call('INCR', 'dw3:sequence')
            local revision = redis.call('GET', 'dw3:sequence')
            for _, key in ipairs(KEYS) do
                if key ~= 'unused' then
                    redis.call('HSET', 'dw3:dirty', key, revision)
                end
            end
            """;
    private static final RedisScript<Long> SET = RedisScript.of(
            MARK + "redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2]); return 1", Long.class);
    private static final RedisScript<Long> DELETE = RedisScript.of(
            MARK + "return redis.call('DEL', KEYS[1])", Long.class);

    RedisScript<Long> script(RedisScript<Long> action) {
        return tracking ? RedisScript.of(MARK + action.getScriptAsString(), Long.class) : action;
    }

    void set(RedisTemplate<String, Object> redis, String key, String value, Duration ttl) {
        if (tracking) {
            redis.execute(SET, List.of(key), value, ttl.toMillis());
        } else {
            redis.opsForValue().set(key, value, ttl);
        }
    }

    void delete(RedisTemplate<String, Object> redis, String key) {
        if (tracking) {
            redis.execute(DELETE, List.of(key));
        } else {
            redis.delete(key);
        }
    }
}
