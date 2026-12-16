package org.sopt.hashi.user.collection.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.sopt.hashi.shared.error.CommonErrorCode;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.sopt.hashi.user.service.StoreReviewRestaurants;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "hashi.auth.review.enabled", havingValue = "true")
class ReviewSaveStore {
    // 앱과 WebView가 동시에 변경하면 이전 값을 확인한 뒤 재시도한다. 최초 변경의 만료 시각은 유지한다.
    private static final RedisScript<Long> UPDATE = RedisScript.of("""
            local old = redis.call('GET', KEYS[1])
            if (old or '') ~= ARGV[1] then return 0 end
            if old then redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
            else redis.call('SET', KEYS[1], ARGV[2], 'EX', 86400) end
            return 1
            """, Long.class);

    private final AppSessionPort sessions;
    private final RestaurantPort restaurants;
    private final StringRedisTemplate redis;
    private final ObjectMapper mapper;

    ReviewSaveStore(AppSessionPort sessions, RestaurantPort restaurants, StringRedisTemplate redis, ObjectMapper mapper) {
        this.sessions = sessions;
        this.restaurants = restaurants;
        this.redis = redis;
        this.mapper = mapper;
    }

    ReviewSaveList read(RestaurantCollection collection) {
        return decode(collection, redis.opsForValue().get(key(collection.getId())));
    }

    long version(Long collectionId) {
        var value = redis.opsForValue().get(key(collectionId));
        return value == null ? 0 : parse(value).version();
    }

    <T> T update(RestaurantCollection collection, UnaryOperator<ReviewSaveList> change,
                 Function<ReviewSaveList, T> prepareResponse) {
        String key = key(collection.getId());
        for (int attempt = 0; attempt < 3; attempt++) {
            String old = redis.opsForValue().get(key);
            var next = change.apply(decode(collection, old));
            // 응답 조회가 실패하면 쓰지 않는다. 경합 시 새 목록으로 다시 계산하므로 조회만 허용한다.
            T response = prepareResponse.apply(next);
            try {
                if (Long.valueOf(1).equals(redis.execute(UPDATE, List.of(key), old == null ? "" : old,
                        mapper.writeValueAsString(next)))) {
                    return response;
                }
            } catch (JsonProcessingException e) {
                throw new BusinessException(CommonErrorCode.INTERNAL);
            }
        }
        throw new BusinessException(CommonErrorCode.CONFLICT);
    }

    private String key(Long collectionId) {
        return "review:saves:" + sessions.requireStoreReviewScope() + ":" + collectionId;
    }

    private ReviewSaveList decode(RestaurantCollection collection, String value) {
        return value == null ? ReviewSaveList.samples(StoreReviewRestaurants.ids(restaurants), collection.getCreatedAt())
                : parse(value);
    }

    private ReviewSaveList parse(String value) {
        try {
            return mapper.readValue(value, ReviewSaveList.class);
        } catch (JsonProcessingException e) {
            throw new BusinessException(CommonErrorCode.INTERNAL);
        }
    }
}
