package org.sopt.hashi.shared.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class RequestLogPolicyTest {
    @Test
    void 빠른_정상_조회만_운영_1퍼센트_개발_10퍼센트로_남긴다() {
        for (String method : new String[]{"GET", "HEAD"}) {
            assertThat(count(RequestLogPolicy.PROD, method, 200)).isEqualTo(100);
            assertThat(count(RequestLogPolicy.DEV, method, 204)).isEqualTo(1_000);
            assertThat(count(RequestLogPolicy.ALL, method, 200)).isEqualTo(10_000);
        }
    }

    @Test
    void 일반_클라이언트_오류_요약은_운영에서만_10퍼센트로_줄인다() {
        assertThat(count(RequestLogPolicy.PROD, "POST", 400)).isEqualTo(1_000);
        assertThat(count(RequestLogPolicy.PROD, "GET", 404)).isEqualTo(1_000);
        assertThat(count(RequestLogPolicy.DEV, "GET", 404)).isEqualTo(10_000);
    }

    @Test
    void 일초_경계부터는_느린_요청을_전부_남긴다() {
        assertThat(RequestLogPolicy.PROD.keep("GET", "UNMATCHED", 200, 999, 99)).isFalse();
        assertThat(RequestLogPolicy.PROD.keep("GET", "UNMATCHED", 200, 1_000, 99)).isTrue();
        assertThat(RequestLogPolicy.PROD.keep("GET", "UNMATCHED", 404, 1_000, 99)).isTrue();
    }

    @Test
    void 인증_거부와_서버_오류와_쓰기와_리다이렉트를_전부_남긴다() {
        for (int status : new int[]{401, 403, 500, 503, 302}) {
            assertThat(count(RequestLogPolicy.PROD, "GET", status)).isEqualTo(10_000);
        }
        for (String method : new String[]{"POST", "PUT", "PATCH", "DELETE"}) {
            assertThat(count(RequestLogPolicy.PROD, method, 200)).isEqualTo(10_000);
        }
    }

    @Test
    void 중요_업무의_조회와_실패는_표본_추출하지_않는다() {
        for (String route : new String[]{"/api/v1/reservations/{id}", "/api/v1/admin/reservations",
                "/api/v1/points/me", "/api/v1/auth/app/login", "/api/v1/payments", "/api/v1/refunds"}) {
            assertThat(RequestLogPolicy.PROD.keep("GET", route, 200, 1, 99)).isTrue();
            assertThat(RequestLogPolicy.PROD.keep("POST", route, 400, 1, 99)).isTrue();
        }
    }

    @Test
    void 샘플링을_끄면_운영에서도_빠른_조회와_일반_오류가_모두_남는다() {
        var env = new MockEnvironment();
        env.setActiveProfiles("prod");
        var policy = RequestLogPolicy.select(env, false);
        assertThat(count(policy, "GET", 200)).isEqualTo(10_000);
        assertThat(count(policy, "GET", 404)).isEqualTo(10_000);
    }

    @Test
    void 보조_프로필과_함께_설정해도_환경별_정책을_적용한다() {
        var env = new MockEnvironment();
        env.setActiveProfiles("extra", "dev");
        assertThat(RequestLogPolicy.select(env, true)).isEqualTo(RequestLogPolicy.DEV);
        env.setActiveProfiles("extra", "prod");
        assertThat(RequestLogPolicy.select(env, true)).isEqualTo(RequestLogPolicy.PROD);
    }

    @Test
    void 로컬과_테스트에서는_기존처럼_전부_기록한다() {
        var env = new MockEnvironment();
        env.setActiveProfiles("local", "test");
        assertThat(RequestLogPolicy.select(env, true)).isEqualTo(RequestLogPolicy.ALL);
    }

    @Test
    void 경로_일부가_업무명과_겹쳐도_일반_조회는_샘플링한다() {
        assertThat(RequestLogPolicy.PROD.keep("GET", "/api/v1/authors/{id}", 200, 10, 50)).isFalse();
    }

    private long count(RequestLogPolicy policy, String method, int status) {
        return IntStream.range(0, 10_000).filter(i -> policy.keep(method, "/api/v1/terms", status, 5, i % 100)).count();
    }
}
