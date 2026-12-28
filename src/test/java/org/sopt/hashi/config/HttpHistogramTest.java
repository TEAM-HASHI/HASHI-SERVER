package org.sopt.hashi.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.autoconfigure.endpoint.EndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.endpoint.web.WebEndpointAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.MetricsAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.metrics.export.prometheus.PrometheusMetricsExportAutoConfiguration;
import org.springframework.boot.actuate.autoconfigure.web.server.ManagementContextAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.web.servlet.DispatcherServletAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class HttpHistogramTest {
    @Test
    void HTTP_요청_히스토그램에서_건수와_지연시간_판정을_보존한다() {
        new WebApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withConfiguration(AutoConfigurations.of(
                        DispatcherServletAutoConfiguration.class, WebMvcAutoConfiguration.class,
                        EndpointAutoConfiguration.class, WebEndpointAutoConfiguration.class,
                        ManagementContextAutoConfiguration.class, MetricsAutoConfiguration.class,
                        PrometheusMetricsExportAutoConfiguration.class))
                .run(context -> {
                    var registry = context.getBean(MeterRegistry.class);
                    var mvc = MockMvcBuilders.webAppContextSetup(context).build();
                    replay(mvc, registry, "quiet", "200", new int[]{20, 55, 117});
                    replay(mvc, registry, "uniform", "200", IntStream.rangeClosed(1, 1000).toArray());
                    for (int latency : new int[]{210, 999, 1000, 1001, 5000, 5100, 6200}) {
                        int[] samples = new int[1000];
                        Arrays.fill(samples, 0, 900, 100);
                        Arrays.fill(samples, 900, 980, latency);
                        Arrays.fill(samples, 980, 1000, Math.max(750, latency + 500));
                        replay(mvc, registry, "peak" + latency, "500", samples);
                    }
                });
    }

    private void replay(MockMvc mvc, MeterRegistry registry, String scenario, String statusCode, int[] sortedMs)
            throws Exception {
        String uri = "/api/" + scenario;
        var timer = registry.timer("http.server.requests", "uri", uri, "status", statusCode);
        for (int ms : sortedMs) {
            timer.record(ms, TimeUnit.MILLISECONDS);
        }
        String scrape = mvc.perform(get("/actuator/prometheus")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        var histogram = HttpHistogram.parse(scrape, uri, statusCode);
        int raw = sortedMs[(int) Math.ceil(sortedMs.length * 0.95) - 1];
        assertThat(histogram.count()).isEqualTo(sortedMs.length);
        assertThat(histogram.sumSeconds()).isCloseTo(Arrays.stream(sortedMs).sum() / 1000.0, within(1e-6));
        assertThat(histogram.buckets().size()).isLessThanOrEqualTo(32);
        assertThat(histogram.buckets().get(Double.POSITIVE_INFINITY)).isEqualTo(sortedMs.length);
        assertThat(histogram.buckets().get(1.0)).isEqualTo(Arrays.stream(sortedMs).filter(ms -> ms <= 1000).count());
        assertThat(histogram.count() - histogram.buckets().get(5.0))
                .isEqualTo(Arrays.stream(sortedMs).filter(ms -> ms > 5000).count());
        double estimated = histogram.p95Millis();
        assertThat(estimated).as(scenario).isCloseTo(raw, within(Math.max(20, raw * 0.1)));
        assertThat(estimated > 1000).as(scenario).isEqualTo(raw > 1000);
    }
}
