package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import java.time.LocalDateTime;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V60: 기존 실패 예약의 실패 시각 백필과 재요청 작성 기록 테이블을 기존 데이터 위에서 검증한다. */
@Testcontainers(disabledWithoutDocker = true)
class ReservationRebookingMigrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("hashi").withUsername("hashi").withPassword("hashi");

    private static final String INSERT = "insert into reservation(id,user_id,reserver_name,reservation_type,"
            + "restaurant_name,restaurant_address,reserved_at,adult_count,teen_count,child_count,reservation_status,"
            + "payment_status,amount,used_point,created_at,updated_at) values ";

    @Test
    void V60_기존_실패_예약만_수정_시각으로_실패_시각을_채우고_대안_시간_테이블은_남긴다() throws Exception {
        Flyway beforeV60 = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").target("59?").cleanDisabled(false).load();
        beforeV60.clean();
        beforeV60.migrate();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.executeUpdate(INSERT
                    + "(1,7,'예약자','ANYWHERE','식당','주소','2090-01-01 18:00:00',1,0,0,'FAILED','CANCELED',4000,0,"
                    + "'2026-12-01 09:00:00','2026-12-02 10:30:00.123456'),"
                    + "(2,7,'예약자','ANYWHERE','식당','주소','2090-01-01 18:00:00',1,0,0,'REQUESTED','PENDING',4000,0,"
                    + "'2026-12-01 09:00:00','2026-12-02 10:30:00')");
            statement.executeUpdate("insert into reservation_alternative_time(reservation_id,reserved_at) "
                    + "values (1,'2090-01-01 19:00:00')");
        }
        Flyway latest = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").validateOnMigrate(true).load();
        latest.migrate();
        assertThat(latest.validateWithResult().validationSuccessful).isTrue();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            try (var result = statement.executeQuery("select id, failed_at, updated_at from reservation order by id")) {
                assertThat(result.next()).isTrue();
                // updated_at은 KST(앱 JVM 기본 시간대) 기록 → failed_at은 UTC
                assertThat(result.getObject("failed_at", LocalDateTime.class))
                        .isEqualTo(LocalDateTime.of(2026, 12, 2, 1, 30, 0, 123_456_000));
                assertThat(result.getObject("updated_at", LocalDateTime.class))
                        .isEqualTo(LocalDateTime.of(2026, 12, 2, 10, 30, 0, 123_456_000));
                assertThat(result.next()).isTrue();
                assertThat(result.getObject("failed_at")).isNull();
            }
            try (var result = statement.executeQuery("select count(*) from reservation_alternative_time")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isEqualTo(1);
            }
            statement.executeUpdate("insert into reservation_rebook_entry(reservation_id,user_id,started_at,token) "
                    + "values (1,7,'2026-12-02 02:00:00','3f2b8c1e-6a7d-4e0f-9b1a-2c3d4e5f6a7b')");
            statement.executeUpdate("delete from reservation_alternative_time");
            statement.executeUpdate("delete from reservation where id = 1");
            try (var result = statement.executeQuery("select count(*) from reservation_rebook_entry")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isZero();
            }
        }
    }
}
