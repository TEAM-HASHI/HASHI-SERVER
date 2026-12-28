package org.sopt.hashi.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class HttpHistogramReplayTest {
    @Test
    void 누적_버킷에서_직전_건수를_빼고_구간을_보간한다() {
        var histogram = new HttpHistogram(new TreeMap<>(Map.of(
                0.2, 900L, 0.5, 980L, Double.POSITIVE_INFINITY, 1000L)), 1000, 121.8);

        assertThat(histogram.p95Millis()).isEqualTo(387.5);
    }

    @Test
    void 마지막_유한_버킷을_넘으면_해당_경계까지만_추정한다() {
        var histogram = new HttpHistogram(new TreeMap<>(Map.of(
                5.0, 900L, Double.POSITIVE_INFINITY, 1000L)), 1000, 600);

        assertThat(histogram.p95Millis()).isEqualTo(5000);
    }

    @Test
    void 요청이_없으면_지연시간을_0으로_보고하지_않는다() {
        var histogram = new HttpHistogram(new TreeMap<>(Map.of(1.0, 0L, Double.POSITIVE_INFINITY, 0L)), 0, 0);

        assertThat(histogram.p95Millis()).isNaN();
    }
}
