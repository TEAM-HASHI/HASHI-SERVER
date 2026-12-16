package org.sopt.hashi.shared.logging;

import java.util.regex.Pattern;
import org.springframework.core.env.Environment;

enum RequestLogPolicy {
    PROD(1, 10), DEV(10, 100), ALL(100, 100);

    private static final Pattern IMPORTANT = Pattern.compile(
            "/(?:admin|reservations?|payments?|refunds?|points?|auth|roles?|permissions?)(?:/|$)");

    private final int readPercent;
    private final int clientErrorPercent;

    RequestLogPolicy(int readPercent, int clientErrorPercent) {
        this.readPercent = readPercent;
        this.clientErrorPercent = clientErrorPercent;
    }

    static RequestLogPolicy select(Environment environment, boolean enabled) {
        if (!enabled) {
            return ALL;
        }
        if (environment.matchesProfiles("prod")) {
            return PROD;
        }
        return environment.matchesProfiles("dev") ? DEV : ALL;
    }

    boolean keep(String method, String route, int status, long durationMs, int percentile) {
        if (status >= 500 || status == 401 || status == 403 || durationMs >= 1_000
                || IMPORTANT.matcher(route).find()) {
            return true;
        }
        if (status >= 400) {
            return percentile < clientErrorPercent;
        }
        if (status >= 200 && status < 300 && ("GET".equals(method) || "HEAD".equals(method))) {
            return percentile < readPercent;
        }
        return true;
    }
}
