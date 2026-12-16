package org.sopt.hashi.user.collection.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.user.collection.domain.RestaurantCollection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class ReviewSaveStoreRedisTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Test
    void 응답_준비_실패는_목록을_바꾸지_않고_재시도해도_최초_만료를_유지한다() {
        var connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        try {
            var redis = new StringRedisTemplate(connection);
            var sessions = mock(AppSessionPort.class);
            when(sessions.requireStoreReviewScope()).thenReturn("review");
            var collection = mock(RestaurantCollection.class);
            when(collection.getId()).thenReturn(1L);
            var restaurants = mock(RestaurantPort.class);
            when(restaurants.findFirstActiveIds(3)).thenReturn(List.of(901L));
            var store = new ReviewSaveStore(sessions, restaurants, redis, new ObjectMapper().findAndRegisterModules());
            var key = "review:saves:review:1";
            store.update(collection, list -> list.remove(Set.of(901L)), ReviewSaveList::ids);
            assertThat(redis.getExpire(key)).isBetween(86000L, 86400L);
            redis.expire(key, Duration.ofMinutes(5));

            var now = LocalDateTime.now();
            assertThatThrownBy(() -> store.update(collection, list -> list.add(902L, now), next -> {
                throw new IllegalStateException("카드 조회 실패");
            })).isInstanceOf(IllegalStateException.class);
            assertThat(store.read(collection).ids()).isEmpty();
            assertThat(store.version(1L)).isOne();

            var ids = store.update(collection, list -> list.add(902L, now), ReviewSaveList::ids);
            assertThat(ids).containsExactly(902L);
            assertThat(redis.getExpire(key)).isBetween(1L, 300L);
        } finally {
            connection.destroy();
        }
    }
}
