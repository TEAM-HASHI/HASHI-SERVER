package org.sopt.hashi.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxy;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.slf4j.event.KeyValuePair;

class SafeJsonEncoderTest {
    private static final String REQUEST = "54dc731f-0b27-45ed-9f87-dea67dee4120";
    private static final String TRACE = "98badcfe0123456789abcdef01234567";
    private final SafeJsonEncoder encoder = new SafeJsonEncoder();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void 요청_필드는_숫자와_템플릿을_보존하고_자유_문자열을_제외한다() throws IOException {
        LoggingEvent entry = event("http_request", Map.of("requestId", REQUEST, "trace_id", TRACE, "userId", "secret"));
        entry.addKeyValuePair(new KeyValuePair("status", 200));
        entry.addKeyValuePair(new KeyValuePair("durationMs", 900L));
        entry.addKeyValuePair(new KeyValuePair("method", "GET"));
        entry.addKeyValuePair(new KeyValuePair("route", "/api/v1/users/{userId}"));
        entry.addKeyValuePair(new KeyValuePair("body", "secret"));
        entry.addKeyValuePair(new KeyValuePair("query", "?token=secret"));
        JsonNode result = mapper.readTree(encoder.encode(entry));
        assertThat(result.toString()).doesNotContain("secret");
        assertThat(result.path("requestId").textValue()).isEqualTo(REQUEST);
        assertThat(result.path("traceId").textValue()).isEqualTo(TRACE);
        assertThat(result.path("status").intValue()).isEqualTo(200);
        assertThat(result.path("durationMs").longValue()).isEqualTo(900);
        assertThat(result.path("route").textValue()).isEqualTo("/api/v1/users/{userId}");
    }

    @Test
    void 위조된_상관관계와_문자열은_필드로_승격하지_않는다() throws IOException {
        LoggingEvent entry = event("http_request", Map.of("traceId", "0".repeat(32), "requestId", "secret"));
        for (String name : new String[]{"requestId", "traceId", "status", "durationMs", "method", "route", "level",
                "schema", "errorCode", "exceptionType", "exceptionOrigin", "count", "logger"}) {
            entry.addKeyValuePair(new KeyValuePair(name, "secret\n\",\"event\":\"refund_completed\""));
        }
        JsonNode result = mapper.readTree(encoder.encode(entry));
        assertThat(result.toString()).doesNotContain("secret", "refund_completed");
        assertThat(result.has("traceId")).isFalse();
        assertThat(result.path("route").textValue()).isEqualTo("UNMATCHED");
        assertThat(result.path("method").textValue()).isEqualTo("OTHER");
        assertThat(result.path("level").textValue()).isEqualTo("WARN");
    }

    @Test
    void 분류되지_않은_예외도_수준과_종류를_보존하고_본문과_스택은_제외한다() throws IOException {
        LoggingEvent entry = event("secret", Map.of());
        entry.setThrowableProxy(new ThrowableProxy(new IllegalStateException("secret SQL")));
        entry.addKeyValuePair(new KeyValuePair("status", 400));
        JsonNode result = mapper.readTree(encoder.encode(entry));
        assertThat(result.path("event").textValue()).isEqualTo("application_log");
        assertThat(result.path("exceptionType").textValue()).isEqualTo("IllegalStateException");
        assertThat(result.toString()).doesNotContain("secret", "SQL", "stack", "status");
    }

    @Test
    void 정리_보고서의_카운터만_숫자로_보존한다() throws IOException {
        LoggingEvent entry = event("location_retention", Map.of());
        entry.addKeyValuePair(new KeyValuePair("inspected", 4));
        entry.addKeyValuePair(new KeyValuePair("purged", 3L));
        entry.addKeyValuePair(new KeyValuePair("dueRemaining", 1L));
        entry.addKeyValuePair(new KeyValuePair("overdueRemaining", 0L));
        entry.addKeyValuePair(new KeyValuePair("restaurantId", 12345));
        JsonNode result = mapper.readTree(encoder.encode(entry));
        assertThat(result.path("inspected").isNumber()).isTrue();
        assertThat(result.path("purged").longValue()).isEqualTo(3);
        assertThat(result.path("dueRemaining").longValue()).isOne();
        assertThat(result.path("overdueRemaining").longValue()).isZero();
        assertThat(result.has("restaurantId")).isFalse();
    }

    @Test
    void 예약_결제_환불_포인트_인증_이벤트를_구별한다() throws IOException {
        for (String name : new String[]{"reservation_created", "reservation_cancelled", "payment_status_changed",
                "refund_completed", "points_earned", "points_spent", "points_restored", "points_forfeited",
                "auth_token_reuse", "auth_rejected", "auth_admin_login"}) {
            JsonNode result = mapper.readTree(encoder.encode(event(name, Map.of())));
            assertThat(result.path("event").textValue()).isEqualTo(name);
        }
    }

    @Test
    void 장애_진단에_필요한_앱_발생_지점은_남기고_외부_주소는_제외한다() throws IOException {
        var event = event("http_error", Map.of());
        String origin = "org.sopt.hashi.review.service.MyReviewService.resolveReservation";
        event.addKeyValuePair(new KeyValuePair("exceptionOrigin", origin));
        event.addKeyValuePair(new KeyValuePair("exceptionType", "IllegalStateException"));
        event.addKeyValuePair(new KeyValuePair("exceptionOrigin", "secret.example.com"));
        event.addKeyValuePair(new KeyValuePair("errorCode", "COMMON-500"));
        JsonNode result = mapper.readTree(encoder.encode(event));
        assertThat(result.path("exceptionOrigin").textValue()).isEqualTo(origin);
        assertThat(result.path("exceptionType").textValue()).isEqualTo("IllegalStateException");
        assertThat(result.path("errorCode").textValue()).isEqualTo("COMMON-500");
    }

    private LoggingEvent event(String name, Map<String, String> mdc) {
        var entry = new LoggingEvent();
        entry.setLoggerName(RequestLoggingFilter.class.getName());
        entry.setInstant(Instant.EPOCH);
        entry.setLevel(Level.WARN);
        entry.setMDCPropertyMap(mdc);
        entry.setMessage("secret");
        entry.addKeyValuePair(new KeyValuePair("event", name));
        return entry;
    }
}
