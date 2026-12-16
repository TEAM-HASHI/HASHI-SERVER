package org.sopt.hashi.reservation.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.sopt.hashi.auth.AppSessionPort;
import org.sopt.hashi.auth.CurrentUserProvider;
import org.sopt.hashi.media.MediaPort;
import org.sopt.hashi.reservation.ReservationStatus;
import org.sopt.hashi.reservation.code.ReservationErrorCode;
import org.sopt.hashi.reservation.dto.CreateAnywhereReservationRequest;
import org.sopt.hashi.restaurant.RestaurantPort;
import org.sopt.hashi.shared.error.BusinessException;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@Testcontainers
class StoreReviewReservationsRedisTest {
    @Container
    static final GenericContainer<?> REDIS = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    @Test
    void 동시_취소는_한번만_성공하고_세션별_한도와_만료가_있다() throws Exception {
        var connection = new LettuceConnectionFactory(REDIS.getHost(), REDIS.getMappedPort(6379));
        connection.afterPropertiesSet();
        try (var executor = Executors.newFixedThreadPool(2)) {
            var sessions = mock(AppSessionPort.class);
            when(sessions.requireStoreReviewScope()).thenReturn("first");
            var redis = new StringRedisTemplate(connection);
            var user = mock(CurrentUserProvider.class);
            when(user.currentUserId()).thenReturn(1L);
            var service = new StoreReviewReservations(sessions, redis, new ObjectMapper().findAndRegisterModules(),
                    Clock.systemUTC(), user, mock(RestaurantPort.class), mock(MediaPort.class));
            var input = new CreateAnywhereReservationRequest("Demo", "Cafe", "Tokyo",
                    LocalDateTime.now().plusDays(7), 2, 0, 0, null, 0L, 4000L);
            long id = service.createAnywhere(input).reservationId();
            var key = "review:reservations:first";
            assertThat(redis.getExpire(key)).isBetween(86000L, 86400L);
            redis.expire(key, java.time.Duration.ofMinutes(5));
            Callable<String> cancel = () -> {
                try {
                    return service.cancel(id).reservationStatus().name();
                } catch (BusinessException failure) {
                    return failure.getErrorCode().getCode();
                }
            };
            var results = executor.invokeAll(List.of(cancel, cancel));
            assertThat(List.of(results.getFirst().get(), results.getLast().get()))
                    .containsExactlyInAnyOrder("CANCELED", ReservationErrorCode.ALREADY_CANCELED.getCode());
            assertThat(service.cancel(1L).reservationStatus()).isEqualTo(ReservationStatus.CANCELED);
            assertThat(service.getMyReservations(null, 10, null).totalCount()).isEqualTo(2);
            for (int i = 1; i < 50; i++) {
                service.createAnywhere(input);
            }
            assertThatThrownBy(() -> service.createAnywhere(input))
                    .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.REVIEW_LIMIT_REACHED);
            assertThat(redis.getExpire(key)).isBetween(1L, 300L);
            when(sessions.requireStoreReviewScope()).thenReturn("second");
            assertThat(service.getMyReservation(1L).reservationStatus()).isEqualTo(ReservationStatus.CONFIRMED);
            assertThatThrownBy(() -> service.getMyReservation(id))
                    .hasFieldOrPropertyWithValue("errorCode", ReservationErrorCode.NOT_FOUND);
            assertThat(service.createAnywhere(input).reservationId()).isNotEqualTo(id);
        } finally {
            connection.destroy();
        }
    }
}
