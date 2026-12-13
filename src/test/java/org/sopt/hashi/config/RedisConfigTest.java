package org.sopt.hashi.config;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.data.redis.RedisProperties;

class RedisConfigTest {

    @Test
    void TLS_번들의_호스트와_인증을_URL로_덮어쓸_수_없다() {
        var properties = new RedisProperties();
        properties.getSsl().setBundle("redis");
        properties.setUrl("redis://other.example.invalid:6379");

        assertThatThrownBy(() -> new RedisConfig().lettuceSocketOptionsCustomizer(properties))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("SPRING_DATA_REDIS_URL")
                .hasMessageNotContaining("other.example.invalid");
    }
}
