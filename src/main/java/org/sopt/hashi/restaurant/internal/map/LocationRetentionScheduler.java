package org.sopt.hashi.restaurant.internal.map;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** Private executor avoids changing Spring's default scheduler used by unrelated media work. */
@Slf4j
@Component
@ConditionalOnBooleanProperty(name = "hashi.scheduling.enabled", matchIfMissing = true)
@ConditionalOnProperty(prefix = "hashi.map.maintenance", name = "retention-enabled", havingValue = "true")
public class LocationRetentionScheduler implements SmartLifecycle {
    private final LocationRetentionService service;
    private final LocationRetentionProperties options;
    private volatile ScheduledExecutorService executor;
    private final ObjectProvider<LocationMaintenanceMetrics> metrics;

    public LocationRetentionScheduler(LocationRetentionService service, LocationRetentionProperties options,
                                      ObjectProvider<LocationMaintenanceMetrics> metrics) {
        this.service = service;
        this.options = options;
        this.metrics = metrics;
    }

    @Override
    public synchronized void start() {
        if (isRunning()) {
            return;
        }
        executor = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "location-retention");
            thread.setDaemon(true);
            return thread;
        });
        executor.scheduleWithFixedDelay(this::purge, 0, options.pollDelay().toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    @Override
    public boolean isRunning() {
        return executor != null && !executor.isShutdown();
    }

    void purge() {
        try {
            try {
                int registered = service.refresh(options);
                if (registered > 0) {
                    log.atInfo().addKeyValue("event", "location_refresh_registered")
                            .addKeyValue("count", registered)
                            .log("Location refresh jobs registered");
                }
            } catch (RuntimeException exception) {
                log.atWarn().addKeyValue("event", "location_refresh_failed")
                        .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                        .log("Location refresh registration failed");
            }
            var report = service.purge(options);
            boolean backlog = report.dueRemaining() > 0 || report.overdueRemaining() > 0;
            if (report.inspected() > 0 || report.purged() > 0 || backlog) {
                log.atInfo().addKeyValue("event", "location_retention")
                        .addKeyValue("inspected", report.inspected())
                        .addKeyValue("purged", report.purged())
                        .addKeyValue("dueRemaining", report.dueRemaining())
                        .addKeyValue("overdueRemaining", report.overdueRemaining())
                        .log("Location retention completed");
            }
            if (backlog) {
                log.atWarn().addKeyValue("event", "location_retention_backlog")
                        .addKeyValue("dueRemaining", report.dueRemaining())
                        .addKeyValue("overdueRemaining", report.overdueRemaining())
                        .log("Location retention backlog requires operator action");
            }
        } catch (RuntimeException exception) {
            // No exception messages: SQL/connection exceptions can carry private values.
            log.atError().addKeyValue("event", "location_retention_failed")
                    .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                    .log("Location retention failed");
        } finally {
            try {
                metrics.ifAvailable(LocationMaintenanceMetrics::refresh);
            } catch (RuntimeException exception) {
                log.atWarn().addKeyValue("event", "location_metrics_failed")
                        .addKeyValue("exceptionType", exception.getClass().getSimpleName())
                        .log("Location maintenance metrics failed");
            }
        }
    }
}
