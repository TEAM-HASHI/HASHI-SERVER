package org.sopt.hashi.shared.logging;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.MDC;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.env.Environment;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.servlet.HandlerMapping;

/**
 * 요청마다 requestId를 MDC에 심어 한 요청의 모든 로그를 묶고, 종료 시 요청 요약의 보존 여부를 한 번 결정한다.
 * userId는 인증이 끝나야 알 수 있어 JwtAuthenticationFilter가 {@link #USER_ID_KEY}로 심는다.
 * 시큐리티 필터 체인보다 먼저 실행돼 401/403 응답 로그에도 requestId가 붙는다.
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestLoggingFilter extends OncePerRequestFilter {

    public static final String REQUEST_ID_KEY = "requestId";
    /** JwtAuthenticationFilter(auth)가 인증 성공 시 이 키로 MDC에 userId를 심는다. */
    public static final String USER_ID_KEY = "userId";

    /** 클라이언트가 에러 문의 시 이 값을 전달하면 해당 요청의 로그를 바로 찾을 수 있다. */
    private static final String REQUEST_ID_HEADER = "X-Request-Id";

    private final RequestLogPolicy policy;

    public RequestLoggingFilter(Environment environment,
                                @Value("${hashi.logging.sampling-enabled:true}") boolean samplingEnabled) {
        policy = RequestLogPolicy.select(environment, samplingEnabled);
    }

    /** 액추에이터(스크레이핑·헬스체크)는 주기 호출이라 요청 로그를 남기면 노이즈만 쌓인다. */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return request.getRequestURI().startsWith("/actuator");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        UUID requestId = UUID.randomUUID();
        MDC.put(REQUEST_ID_KEY, requestId.toString());
        try {
            response.setHeader(REQUEST_ID_HEADER, requestId.toString());
            long start = System.nanoTime();
            try {
                filterChain.doFilter(request, response);
            } catch (Exception | Error failure) {
                // 예외 전파 시 컨테이너가 아직 HTTP 500을 설정하지 않았을 수 있다.
                summarize(request, Math.max(500, response.getStatus()), start, requestId, failure);
                throw failure;
            }
            summarize(request, response.getStatus(), start, requestId, null);
        } finally {
            MDC.clear();
        }
    }

    private void summarize(HttpServletRequest request, int status, long start, UUID requestId, Throwable failure) {
        long durationMs = (System.nanoTime() - start) / 1_000_000;
        String method = request.getMethod();
        Object mapping = request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
        String route = mapping instanceof String pattern ? pattern : "UNMATCHED";
        if (!policy.keep(method, route, status, durationMs, Math.floorMod(requestId.hashCode(), 100))) {
            return;
        }
        var summary = log.atLevel(status >= 500 ? Level.ERROR : Level.INFO)
                .addKeyValue("event", "http_request")
                .addKeyValue("method", method)
                .addKeyValue("route", route)
                .addKeyValue("status", status)
                .addKeyValue("durationMs", durationMs);
        if (failure != null) {
            summary.addKeyValue("exceptionType", failure.getClass().getSimpleName());
        }
        summary.log("요청 처리 완료");
    }
}
