package org.sopt.hashi.config;

import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.regex.Pattern;

record HttpHistogram(NavigableMap<Double, Long> buckets, long count, double sumSeconds) {
    private static final Pattern BOUND = Pattern.compile("le=\"([^\"]+)\"");

    static HttpHistogram parse(String scrape, String uri, String status) {
        var buckets = new TreeMap<Double, Long>();
        long count = -1;
        double sum = Double.NaN;
        for (String line : scrape.lines().toList()) {
            if (!line.startsWith("http_server_requests_seconds_")
                    || !line.contains("uri=\"" + uri + "\"") || !line.contains("status=\"" + status + "\"")) {
                continue;
            }
            String value = line.substring(line.lastIndexOf(' ') + 1);
            switch (line.substring(0, line.indexOf('{'))) {
                case "http_server_requests_seconds_count" -> count = Long.parseLong(value);
                case "http_server_requests_seconds_sum" -> sum = Double.parseDouble(value);
                case "http_server_requests_seconds_bucket" -> {
                    var match = BOUND.matcher(line);
                    if (!match.find()) {
                        throw new IllegalArgumentException(line);
                    }
                    String bound = match.group(1);
                    buckets.put(bound.equals("+Inf") ? Double.POSITIVE_INFINITY : Double.parseDouble(bound),
                            Long.parseLong(value));
                }
            }
        }
        return new HttpHistogram(buckets, count, sum);
    }

    // Prometheus classic histogram_quantile on one window of cumulative bucket counts.
    double p95Millis() {
        if (count == 0) {
            return Double.NaN;
        }
        double rank = 0.95 * count;
        double lower = 0;
        long previous = 0;
        for (var bucket : buckets.entrySet()) {
            double upper = bucket.getKey();
            if (Double.isInfinite(upper)) {
                return 1000 * lower;
            }
            if (bucket.getValue() >= rank) {
                return 1000 * (lower + (upper - lower) * (rank - previous) / (bucket.getValue() - previous));
            }
            lower = upper;
            previous = bucket.getValue();
        }
        throw new IllegalArgumentException("Missing +Inf bucket");
    }
}
