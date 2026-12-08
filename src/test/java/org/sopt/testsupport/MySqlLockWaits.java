package org.sopt.testsupport;

import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.springframework.jdbc.core.JdbcTemplate;

/** Observes row lock waiters on a table in this Spring test's own schema. */
public final class MySqlLockWaits {
    private final JdbcTemplate observer;
    private final String schema;

    MySqlLockWaits(JdbcTemplate observer, String schema) {
        this.observer = observer;
        this.schema = schema;
    }

    public void awaitOn(String table) {
        awaitOn(table, 1);
    }

    public void awaitOn(String table, int minimumTransactions) {
        await(schema + "." + table + " waiting transactions >= " + minimumTransactions)
                .pollInterval(Duration.ofMillis(25))
                .atMost(Duration.ofSeconds(10))
                .until(() -> waitingTransactions(table) >= minimumTransactions);
    }

    int waitingTransactions(String table) {
        return observer.queryForObject("""
                SELECT COUNT(DISTINCT waits.REQUESTING_ENGINE_TRANSACTION_ID)
                FROM performance_schema.data_lock_waits waits
                JOIN performance_schema.data_locks requested
                  ON requested.ENGINE = waits.ENGINE
                 AND requested.ENGINE_LOCK_ID = waits.REQUESTING_ENGINE_LOCK_ID
                WHERE requested.OBJECT_SCHEMA = ? AND requested.OBJECT_NAME = ?
                """, Integer.class, schema, table);
    }
}
