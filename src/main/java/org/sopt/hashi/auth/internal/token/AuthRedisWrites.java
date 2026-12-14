package org.sopt.hashi.auth.internal.token;

import java.time.Duration;
import java.util.List;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
final class AuthRedisWrites {
    private static final String GUARD = """
            local role = redis.call('INFO', 'replication'):match('role:([a-z]+)')
            local owner = redis.call('INFO', 'server'):match('run_id:([a-f0-9]+)')
            if role ~= 'master' or not owner or redis.call('GET', 'dw3:gate') ~= '%s:' .. owner then
                return -3
            end
            """;
    private static final String MARK = """
            redis.call('INCR', 'dw3:sequence')
            local revision = redis.call('GET', 'dw3:sequence')
            for _, key in ipairs(KEYS) do
                if key ~= 'unused' then
                    redis.call('HSET', 'dw3:dirty', key, revision)
                end
            end
            """;
    private final String guard;
    private final String prefix;
    private final Command set;
    private final Command delete;

    AuthRedisWrites(@Value("${hashi.auth.migration.tracking:false}") boolean tracking,
                    @Value("${hashi.auth.migration.generation:#{null}}") String generation) {
        if (generation != null && !generation.matches("[1-9][0-9]*")) {
            throw new IllegalArgumentException("hashi.auth.migration.generation must be a positive integer");
        }
        guard = generation == null ? "" : GUARD.formatted(generation);
        prefix = guard + (tracking ? MARK : "");
        set = script(RedisScript.of("redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2]); return 1", Long.class));
        delete = script(RedisScript.of("return redis.call('DEL', KEYS[1])", Long.class));
    }

    Command script(RedisScript<Long> action) {
        return new Command(prefix.isEmpty() ? action : RedisScript.of(prefix + action.getScriptAsString(), Long.class));
    }

    Command untrackedScript(RedisScript<Long> action) {
        return new Command(guard.isEmpty() ? action : RedisScript.of(guard + action.getScriptAsString(), Long.class));
    }

    boolean guarded() {
        return !guard.isEmpty();
    }

    Command completeWithdrawal() {
        // Committing only retires the pending request. The blacklist entry has already been tracked.
        return untrackedScript(RedisScript.of("""
                if redis.call('HGET', 'dw3:withdrawals', ARGV[1]) ~= KEYS[1] then return 0 end
                return redis.call('HDEL', 'dw3:withdrawals', ARGV[1])
                """, Long.class));
    }

    record Command(RedisScript<Long> script) {
        long execute(RedisTemplate<String, ?> redis, List<String> keys, Object... args) {
            Long result = redis.execute(script, keys, args);
            if (result == null) {
                throw new IllegalStateException("Missing auth write result");
            }
            if (result == -3) {
                throw new BusinessException(AuthErrorCode.SESSION_WRITE_FENCED);
            }
            return result;
        }
    }

    void set(RedisTemplate<String, Object> redis, String key, String value, Duration ttl) {
        if (prefix.isEmpty()) {
            redis.opsForValue().set(key, value, ttl);
        } else {
            set.execute(redis, List.of(key), value, ttl.toMillis());
        }
    }

    void delete(RedisTemplate<String, Object> redis, String key) {
        if (prefix.isEmpty()) {
            redis.delete(key);
        } else {
            delete.execute(redis, List.of(key));
        }
    }
}
