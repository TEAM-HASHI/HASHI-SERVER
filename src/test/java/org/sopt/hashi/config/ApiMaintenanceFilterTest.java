package org.sopt.hashi.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiMaintenanceFilterTest {

    private final ApiMaintenanceFilter filter = new ApiMaintenanceFilter();
    private final MockHttpServletResponse response = new MockHttpServletResponse();
    private final MockFilterChain chain = new MockFilterChain();

    @ParameterizedTest
    @ValueSource(strings = {"/api/v1/restaurants", "/api/v1/auth/me", "/actuator/env", "/actuator/health-check"})
    void 점검_중에는_조회도_인증_전에_거부한다(String path) throws Exception {
        filter.doFilter(new MockHttpServletRequest("GET", path), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(chain.getRequest()).isNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/health", "/actuator/health/liveness",
            "/actuator/health/readiness", "/actuator/prometheus"})
    void 점검_중에도_상태와_지표_조회는_계속된다(String path) throws Exception {
        var request = new MockHttpServletRequest("GET", path);
        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isSameAs(request);
    }

    @Test
    void 헬스체크_경로도_POST는_차단한다() throws Exception {
        filter.doFilter(new MockHttpServletRequest("POST", "/actuator/health"), response, chain);

        assertThat(response.getStatus()).isEqualTo(503);
        assertThat(chain.getRequest()).isNull();
    }
}
