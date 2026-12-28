package org.sopt.hashi.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.sopt.hashi.shared.exception.GlobalExceptionHandler;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.servlet.HandlerMapping;

@Tag("integration")
class RequestLoggingFilterTest {
    private final Logger logger = (Logger) LoggerFactory.getLogger("org.sopt.hashi.shared");
    private final ListAppender<ILoggingEvent> events = new ListAppender<>() {
        @Override
        protected void append(ILoggingEvent event) {
            event.prepareForDeferredProcessing();
            super.append(event);
        }
    };
    private final MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/reviews/private");
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockEnvironment environment = new MockEnvironment().withProperty("spring.profiles.active", "prod");
    private final RequestLoggingFilter filter = new RequestLoggingFilter(environment, true);

    @BeforeEach
    void listen() {
        events.start();
        logger.addAppender(events);
    }

    @AfterEach
    void detach() {
        logger.detachAppender(events);
        events.stop();
        MDC.clear();
    }

    @Test
    void 리뷰_조회_실패와_요청_요약에_같은_요청번호만_남기고_다음_요청과_분리한다() throws Exception {
        request.setQueryString("q=private");
        request.setAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE, "/api/v1/reviews/{id}");
        filter.doFilter(request, response, (req, res) -> {
            var error = new GlobalExceptionHandler().handleException(new IllegalStateException("private"), request);
            response.setStatus(error.getStatusCode().value());
        });
        String requestId = response.getHeader("X-Request-Id");
        assertThat(requestId).isNotBlank();
        assertThat(events.list).hasSize(2).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(event.getMDCPropertyMap()).containsEntry("requestId", requestId);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).doesNotContain("private");
            assertThat(fields(event)).containsEntry("status", 500);
        });
        assertThat(fields(events.list.getFirst())).containsEntry("event", "http_error")
                .containsEntry("errorCode", "COMMON-500").containsEntry("exceptionType", "IllegalStateException");
        assertThat(fields(events.list.getLast())).containsEntry("event", "http_request")
                .containsEntry("route", "/api/v1/reviews/{id}").containsKey("durationMs");
        assertThat(MDC.get("requestId")).isNull();

        var next = new MockHttpServletResponse();
        filter.doFilter(request, next, (req, res) -> next.setStatus(401));
        assertThat(next.getHeader("X-Request-Id")).isNotEqualTo(requestId);
    }

    @Test
    void 매핑_전에_거부된_요청은_주소_대신_UNMATCHED를_기록한다() throws Exception {
        filter.doFilter(request, response, (req, res) -> response.setStatus(403));
        assertThat(events.list).singleElement().satisfies(event ->
                assertThat(fields(event)).containsEntry("route", "UNMATCHED").containsEntry("status", 403));
    }

    @Test
    void 상태가_아직_200이어도_전파된_예외는_한번만_오류로_기록한다() {
        var failure = new IllegalStateException("private");
        assertThatThrownBy(() -> filter.doFilter(request, response, (req, res) -> {
            throw failure;
        })).isSameAs(failure);
        assertThat(events.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.ERROR);
            assertThat(fields(event)).containsEntry("status", 500)
                    .containsEntry("exceptionType", "IllegalStateException");
        });
        assertThat(MDC.get("requestId")).isNull();
    }

    @Test
    void 액추에이터는_요약과_요청번호를_생성하지_않는다() throws Exception {
        request.setRequestURI("/actuator/prometheus");
        filter.doFilter(request, response, (req, res) -> {});
        assertThat(events.list).isEmpty();
        assertThat(response.getHeader("X-Request-Id")).isNull();
    }

    private Map<String, Object> fields(ILoggingEvent event) {
        return event.getKeyValuePairs().stream().collect(Collectors.toMap(pair -> pair.key, pair -> pair.value));
    }
}
