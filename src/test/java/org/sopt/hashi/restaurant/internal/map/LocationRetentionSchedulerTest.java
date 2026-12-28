package org.sopt.hashi.restaurant.internal.map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;
import org.sopt.hashi.restaurant.internal.map.LocationRetentionService.Report;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

class LocationRetentionSchedulerTest {
    private final LocationRetentionService service = mock(LocationRetentionService.class);
    private final LocationMaintenanceMetrics metrics = mock(LocationMaintenanceMetrics.class);
    private final LocationRetentionProperties options =
            new LocationRetentionProperties(null, null, null, null, true, null);
    private final LocationRetentionScheduler scheduler = new LocationRetentionScheduler(service, options,
            new StaticListableBeanFactory(Map.of("metrics", metrics)).getBeanProvider(LocationMaintenanceMetrics.class));
    private final Logger logger = (Logger) LoggerFactory.getLogger(LocationRetentionScheduler.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @BeforeEach
    void captureLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void releaseLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    @Test
    void 처리할_작업이_없어도_매번_지표를_갱신하고_빈_보고서는_기록하지_않는다() {
        when(service.purge(options)).thenReturn(new Report(Instant.EPOCH, 0, 0, 0, 0));

        for (int i = 0; i < 1000; i++) {
            scheduler.purge();
        }

        assertThat(logs.list).isEmpty();
        verify(metrics, times(1000)).refresh();
    }

    @ParameterizedTest
    @CsvSource({"1,0,0,0", "0,1,0,0", "0,0,1,0", "0,0,0,1", "9,7,3,2"})
    void 처리량과_잔여량을_기록하고_적체가_있으면_경고한다(int inspected, int purged, long due, long overdue) {
        when(service.purge(options)).thenReturn(new Report(Instant.EPOCH, inspected, purged, due, overdue));

        scheduler.purge();

        boolean backlog = due > 0 || overdue > 0;
        assertThat(logs.list).hasSize(backlog ? 2 : 1);
        assertEvent(0, Level.INFO, "location_retention",
                new KeyValuePair("inspected", inspected), new KeyValuePair("purged", purged),
                new KeyValuePair("dueRemaining", due), new KeyValuePair("overdueRemaining", overdue));
        if (backlog) {
            assertEvent(1, Level.WARN, "location_retention_backlog",
                    new KeyValuePair("dueRemaining", due), new KeyValuePair("overdueRemaining", overdue));
        }
    }

    @Test
    void 정리_결과가_비어도_갱신_등록은_기록한다() {
        when(service.refresh(options)).thenReturn(2);
        when(service.purge(options)).thenReturn(new Report(Instant.EPOCH, 0, 0, 0, 0));

        scheduler.purge();

        assertThat(logs.list).hasSize(1);
        assertEvent(0, Level.INFO, "location_refresh_registered", new KeyValuePair("count", 2));
    }

    @Test
    void 갱신과_정리와_지표_조회가_실패해도_각_단계를_시도하고_예외_유형만_남긴다() {
        when(service.refresh(options)).thenThrow(new IllegalArgumentException("private-request"));
        when(service.purge(options)).thenThrow(new IllegalStateException("private-sql"));
        doThrow(new RuntimeException("private-connection")).when(metrics).refresh();

        scheduler.purge();

        assertThat(logs.list).hasSize(3);
        assertEvent(0, Level.WARN, "location_refresh_failed", new KeyValuePair("exceptionType", "IllegalArgumentException"));
        assertEvent(1, Level.ERROR, "location_retention_failed", new KeyValuePair("exceptionType", "IllegalStateException"));
        assertEvent(2, Level.WARN, "location_metrics_failed", new KeyValuePair("exceptionType", "RuntimeException"));
    }

    private void assertEvent(int index, Level level, String name, KeyValuePair... fields) {
        var event = logs.list.get(index);
        assertThat(event.getLevel()).isEqualTo(level);
        assertThat(event.getFormattedMessage()).doesNotContain("private-");
        assertThat(event.getThrowableProxy()).isNull();
        assertThat(event.getKeyValuePairs()).hasSize(fields.length + 1)
                .contains(new KeyValuePair("event", name)).contains(fields);
    }
}
