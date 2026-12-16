package org.sopt.hashi.auth.internal.token;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.List;
import org.sopt.hashi.auth.code.AuthErrorCode;
import org.sopt.hashi.auth.internal.jwt.JwtProperties;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** 세션 회전·앱 그룹 폐기·코드 교환을 Redis 안에서 원자적으로 처리한다. */
@Component
public class SessionTokenStore {
    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>();
    private static final RedisScript<Long> ACTIVE_APP = RedisScript.of("""
            if redis.call('EXISTS', KEYS[2]) == 1 then return 0 end
            local encoded = redis.call('HGET', KEYS[1], ARGV[1])
            if not encoded then return 0 end
            local session = cjson.decode(encoded)
            if session.client == 'app' and session.expires > tonumber(redis.call('TIME')[1]) then return 1 end
            return 0
            """, Long.class);
    static {
        SCRIPT.setLocation(new ClassPathResource("auth/session.lua"));
        SCRIPT.setResultType(Long.class);
    }
    private final StringRedisTemplate redis;
    private final RedisTemplate<String, Object> legacyRedis;
    private final JwtProperties properties;
    private final AuthRedisWrites.Command sessionScript;
    private final AuthRedisWrites.Command activeApp;
    private final ObjectMapper mapper;

    public SessionTokenStore(StringRedisTemplate redis, RedisTemplate<String, Object> legacyRedis,
                             JwtProperties properties, ObjectMapper mapper, boolean trackMigration) {
        this(redis, legacyRedis, properties, mapper, new AuthRedisWrites(trackMigration, null));
    }

    @Autowired
    SessionTokenStore(StringRedisTemplate redis, RedisTemplate<String, Object> legacyRedis,
                      JwtProperties properties, ObjectMapper mapper, AuthRedisWrites writes) {
        this.redis = redis;
        this.legacyRedis = legacyRedis;
        this.properties = properties;
        this.sessionScript = writes.script(SCRIPT);
        this.activeApp = writes.untrackedScript(ACTIVE_APP);
        this.mapper = mapper;
    }

    public void save(Long userId, String sid, String client, String refresh) {
        execute(userId, "unused", "save", sid, client, digest(refresh), "");
    }

    public void rotate(Long userId, String sid, String client, String presented, String replacement) {
        execute(userId, "unused", "rotate", sid, client, digest(presented), digest(replacement));
    }

    public void migrate(Long userId, String sid, String presented, String replacement) {
        @SuppressWarnings("unchecked")
        var serializer = (org.springframework.data.redis.serializer.RedisSerializer<Object>) legacyRedis.getValueSerializer();
        String serialized = new String(serializer.serialize(presented), StandardCharsets.UTF_8);
        execute(userId, "auth:refresh:ROLE_USER:" + userId, "migrate", sid, "web", "",
                digest(replacement), serialized);
    }

    public void revoke(Long userId, String sid, String client, String presented) {
        execute(userId, "unused", "revoke", sid, client, digest(presented), "");
    }

    public String webSessionParent(Long userId, String sid) {
        String encoded = redis.<String, String>opsForHash().get(sessionKey(userId), sid);
        if (encoded == null) {
            return null;
        }
        try {
            var session = mapper.readTree(encoded);
            String parent = session.path("parent").asText("");
            return "web".equals(session.path("client").asText()) && !parent.isEmpty() ? parent : null;
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("웹 세션 역직렬화 실패", e);
        }
    }

    public void revokeAppForDevice(Long userId, String sid, String presented, boolean expired) {
        execute(userId, "unused", "revokeAppForDevice", sid, "app", digest(presented), "", Boolean.toString(expired));
    }

    public boolean isActiveApp(Long userId, String sid) {
        return activeApp.execute(redis, sessionKeys(userId, "unused"), sid) == 1;
    }

    public void revokeAll(Long userId) {
        execute(userId, "unused", "revokeAll", "", "", "", "");
    }

    public void issueCode(Long userId, String parent, String code, String challenge) {
        issueCode(userId, parent, code, challenge, false);
    }

    public void issueCode(Long userId, String parent, String code, String challenge, boolean storeReview) {
        String hash = digest(code);
        try {
            String value = mapper.writeValueAsString(new BridgeCode(userId.toString(), parent, challenge, storeReview));
            execute(userId, codeKey(hash, storeReview), "issue", parent, "app", "", "", hash, value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("인증 코드 직렬화 실패");
        }
    }

    public BridgeCode findCode(String code) {
        String hash = digest(code);
        String value = redis.opsForValue().get(codeKey(hash, false));
        boolean storeReview = value == null;
        if (storeReview) {
            value = redis.opsForValue().get(codeKey(hash, true));
        }
        if (value == null) {
            throw new BusinessException(AuthErrorCode.INVALID_WEBVIEW_CODE);
        }
        try {
            BridgeCode bridge = mapper.readValue(value, BridgeCode.class);
            if (bridge.storeReview() != storeReview) {
                throw new BusinessException(AuthErrorCode.INVALID_WEBVIEW_CODE);
            }
            return bridge;
        } catch (JsonProcessingException e) {
            throw new BusinessException(AuthErrorCode.INVALID_WEBVIEW_CODE);
        }
    }

    public void exchange(BridgeCode bridge, String code, String verifier, String sid, String refresh) {
        String hash = digest(code);
        try {
            execute(Long.valueOf(bridge.userId()), codeKey(hash, bridge.storeReview()), "exchange", bridge.parent(), "app", "",
                    digest(refresh), hash, digest(verifier), bridge.userId(), sid);
        } catch (BusinessException e) {
            if (e.getErrorCode() == AuthErrorCode.SESSION_WRITE_FENCED) {
                throw e;
            }
            throw new BusinessException(AuthErrorCode.INVALID_WEBVIEW_CODE);
        }
    }

    private void execute(Long userId, String thirdKey, String operation, String sid, String client,
                         String token, String replacement, String... extra) {
        var arguments = new java.util.ArrayList<String>(List.of(operation, sid, client, token, replacement,
                Long.toString(properties.refreshTokenTtl().toSeconds())));
        arguments.addAll(List.of(extra));
        long result = sessionScript.execute(redis, sessionKeys(userId, thirdKey), arguments.toArray());
        if (result == 1) {
            return;
        }
        if (result == -1) {
            throw new BusinessException(AuthErrorCode.TOKEN_REUSE_DETECTED);
        }
        if (result == -2) {
            throw new BusinessException(AuthErrorCode.SESSION_LIMIT_EXCEEDED);
        }
        if (result == 0) {
            throw new BusinessException(AuthErrorCode.REFRESH_TOKEN_NOT_FOUND);
        }
        if (result == -4) {
            throw new BusinessException(AuthErrorCode.INVALID_TOKEN);
        }
        if (result == -5) {
            throw new BusinessException(AuthErrorCode.EXPIRED_TOKEN);
        }
        throw new IllegalStateException("Unexpected session operation result");
    }

    private static List<String> sessionKeys(Long userId, String thirdKey) {
        return List.of(sessionKey(userId), "auth:blacklist:user:" + userId, thirdKey);
    }

    private static String sessionKey(Long userId) {
        return "auth:sessions:ROLE_USER:" + userId;
    }

    public static String digest(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding().encodeToString(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    // 심사 권한을 모르는 이전 교환기가 코드를 읽거나 기존 웹 세션을 교체할 수 없게 한다.
    private static String codeKey(String hash, boolean storeReview) {
        return (storeReview ? "auth:review:webview:code:" : "auth:webview:code:") + hash;
    }

    public record BridgeCode(String userId, String parent, String challenge,
                             @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean storeReview) {
        public BridgeCode(String userId, String parent, String challenge) {
            this(userId, parent, challenge, false);
        }
    }
}
