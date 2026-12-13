package org.sopt.hashi.restaurant.migration;

import java.util.concurrent.Executor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@EnableAsync
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty(name = "hashi.batch.enabled", matchIfMissing = true)
@EnableConfigurationProperties(RestaurantMediaBackfillProperties.class)
public class RestaurantMediaBackfillConfiguration {

    static final String EXECUTOR = "restaurantMediaBackfillExecutor";

    @Bean(name = EXECUTOR)
    @ConditionalOnProperty(
            prefix = "hashi.restaurant.media-backfill",
            name = "enabled",
            havingValue = "true"
    )
    public Executor restaurantMediaBackfillExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(0);
        executor.setThreadNamePrefix("restaurant-media-backfill-");
        // 종료 시 현재 작업을 중단해도 lease와 멱등 prepare를 통해 같은 run-id로 재개한다.
        executor.setWaitForTasksToCompleteOnShutdown(false);
        executor.setAwaitTerminationSeconds(30);
        executor.setStrictEarlyShutdown(true);
        return executor;
    }
}
