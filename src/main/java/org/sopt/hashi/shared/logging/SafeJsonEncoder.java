package org.sopt.hashi.shared.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.encoder.EncoderBase;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/** dev·prod 콘솔에는 검증한 구조화 필드만 쓴다. 메시지와 예외 원문은 직렬화하지 않는다. */
public final class SafeJsonEncoder extends EncoderBase<ILoggingEvent> {
    private static final Set<String> EVENTS = Set.of(
            "http_request", "http_error",
            "location_retention", "location_retention_backlog", "location_retention_failed",
            "location_refresh_registered", "location_refresh_failed", "location_metrics_failed",
            "reservation_created", "reservation_cancelled", "reservation_status_changed",
            "reservation_alternatives_registered", "reservation_retry_started", "reservation_retry_submitted",
            "payment_status_changed", "payment_notice_recorded", "payment_notice_skipped", "refund_completed",
            "points_earned", "points_spent", "points_restored", "points_forfeited",
            "auth_rejected", "auth_token_reuse", "auth_login", "auth_admin_login", "auth_logout_failed",
            "auth_provider_failed");
    private static final Set<String> METHODS = Set.of("GET", "HEAD", "POST", "PUT", "DELETE", "PATCH",
            "OPTIONS", "TRACE", "CONNECT");
    private static final Pattern REQUEST_ID = Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}");
    private static final Pattern TRACE_ID = Pattern.compile("(?!0{32})[0-9a-f]{32}");
    private static final Pattern LOGGER = Pattern.compile("(?:org|com|io|net|java)\\.[a-zA-Z0-9_.$]{1,180}");
    private static final Pattern ORIGIN = Pattern.compile("org\\.sopt\\.hashi\\.[a-zA-Z0-9_.$]{1,180}");
    private static final Pattern EXCEPTION = Pattern.compile("(?:[A-Z][a-zA-Z0-9_$]{0,100})?(?:Exception|Error|Failure)");
    private static final Pattern CODE = Pattern.compile("[A-Z_]{1,48}-[0-9]{3}");
    private static final Pattern ROUTE = Pattern.compile("UNMATCHED|/(?:[a-zA-Z0-9_.*{}-]+/)*[a-zA-Z0-9_.*{}-]*");

    @Override
    public byte[] encode(ILoggingEvent entry) {
        ObjectNode json = JsonNodeFactory.instance.objectNode()
                .put("schema", "hashi.v1")
                .put("@timestamp", entry.getInstant().toString())
                .put("level", entry.getLevel().toString())
                .put("event", "application_log");
        putIfValid(json, "logger", entry.getLoggerName(), LOGGER);
        var mdc = entry.getMDCPropertyMap();
        putIfValid(json, "requestId", mdc.get("requestId"), REQUEST_ID);
        putIfValid(json, "traceId", mdc.getOrDefault("trace_id", mdc.get("traceId")), TRACE_ID);
        if (entry.getThrowableProxy() != null) {
            String type = entry.getThrowableProxy().getClassName();
            putIfValid(json, "exceptionType", type.substring(type.lastIndexOf('.') + 1), EXCEPTION);
        }
        var pairs = entry.getKeyValuePairs();
        if (pairs != null && json.path("logger").asText().startsWith("org.sopt.hashi.")) {
            for (var field : pairs) {
                if ("event".equals(field.key) && field.value instanceof String event && EVENTS.contains(event)) {
                    json.put("event", event);
                    break;
                }
            }
            if (!"application_log".equals(json.path("event").asText())) {
                for (var pair : pairs) {
                    append(json, pair.key, pair.value);
                }
            }
        }
        return (json + "\n").getBytes(StandardCharsets.UTF_8);
    }

    private static void append(ObjectNode json, String key, Object value) {
        if (key == null) {
            return;
        }
        switch (key) {
            case "method" -> json.put(key, value instanceof String method && METHODS.contains(method) ? method : "OTHER");
            case "route" -> json.put(key, value instanceof String route && route.length() <= 256
                    && ROUTE.matcher(route).matches() ? route : "UNMATCHED");
            case "errorCode" -> putIfValid(json, key, value, CODE);
            case "exceptionType" -> putIfValid(json, key, value, EXCEPTION);
            case "exceptionOrigin" -> putIfValid(json, key, value, ORIGIN);
            case "status" -> {
                if (value instanceof Integer status && status >= 100 && status < 600) {
                    json.put(key, status);
                }
            }
            case "durationMs", "count", "inspected", "purged", "dueRemaining", "overdueRemaining" -> {
                if (value instanceof Integer || value instanceof Long) {
                    long number = ((Number) value).longValue();
                    if (number >= 0) {
                        json.put(key, number);
                    }
                }
            }
        }
    }

    private static void putIfValid(ObjectNode json, String key, Object value, Pattern pattern) {
        if (value instanceof String text && pattern.matcher(text).matches()) {
            json.put(key, text);
        }
    }

    @Override
    public byte[] headerBytes() {
        return null;
    }

    @Override
    public byte[] footerBytes() {
        return null;
    }
}
