package org.sopt.testsupport;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

@Tag("integration")
class MySqlIsolationTest {
    @Nested
    class Invocation {
        private static final ConcurrentLinkedQueue<DataSource> completed = new ConcurrentLinkedQueue<>();

        @BeforeEach
        void 동일한_테이블과_PK를_커밋한다(@MySqlSchema DataSource database) {
            var jdbc = new JdbcTemplate(database);
            completed.add(database);
            jdbc.execute("CREATE TABLE sample (id INT PRIMARY KEY)");
            jdbc.update("INSERT INTO sample VALUES (1)");
        }

        @RepeatedTest(2)
        void 매_호출은_준비_단계에서_커밋한_행만_읽는다(@MySqlSchema DataSource database) {
            var jdbc = new JdbcTemplate(database);
            assertThat(jdbc.queryForList("SELECT id FROM sample", Integer.class)).containsExactly(1);
            jdbc.update("INSERT INTO sample VALUES (2)");
        }

        @AfterAll
        static void 호출이_끝난_계정은_다시_연결할_수_없다() {
            for (var dataSource : completed) {
                assertThatThrownBy(dataSource::getConnection).isInstanceOfSatisfying(SQLException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(1045));
            }
        }
    }

    @Test
    void 동일한_테이블명의_다른_DB는_데이터와_잠금_관찰을_격리한다() throws Exception {
        try (var independent = MySqlTestDatabase.create(); var second = MySqlTestDatabase.create()) {
            var first = new JdbcTemplate(independent.dataSource());
            var other = new JdbcTemplate(second.dataSource());
            assertThat(other.queryForObject("SELECT @@server_uuid", String.class))
                    .isEqualTo(first.queryForObject("SELECT @@server_uuid", String.class));
            String otherSchema = other.queryForObject("SELECT DATABASE()", String.class);
            other.execute("CREATE TABLE sample (id INT PRIMARY KEY)");
            first.execute("CREATE TABLE sample (id INT PRIMARY KEY)");
            assertThatThrownBy(() -> first.execute("INSERT INTO " + otherSchema + ".sample VALUES (1)"))
                    .rootCause().isInstanceOfSatisfying(SQLException.class,
                            exception -> assertThat(exception.getErrorCode()).isEqualTo(1142));

            other.update("INSERT INTO sample VALUES (1)");
            try (var writer = Executors.newSingleThreadExecutor(); var holder = second.dataSource().getConnection()) {
                holder.setAutoCommit(false);
                try (var statement = holder.createStatement()) {
                    statement.executeUpdate("UPDATE sample SET id = 2 WHERE id = 1");
                }
                var waiting = writer.submit(() -> other.update("DELETE FROM sample WHERE id = 1"));
                try {
                    second.lockWaits().awaitOn("sample");
                    assertThat(second.lockWaits().waitingTransactions("other_table")).isZero();
                    assertThat(independent.lockWaits().waitingTransactions("sample")).isZero();
                    assertThat(first.queryForObject("SELECT COUNT(*) FROM sample", Integer.class)).isZero();
                } finally {
                    holder.rollback();
                }
                assertThat(waiting.get(10, TimeUnit.SECONDS)).isOne();
            }
        }
    }
}
