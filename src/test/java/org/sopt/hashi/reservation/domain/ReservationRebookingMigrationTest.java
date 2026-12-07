package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLIntegrityConstraintViolationException;
import java.time.LocalDateTime;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V60: 기존 실패 예약의 실패 시각 백필, 재요청 작성 기록 테이블, 진행 중 재요청 유일성을 기존 데이터 위에서 검증한다. */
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
            try (var result = statement.executeQuery(
                    "select consumed_reservation_id from reservation_rebook_entry where reservation_id = 1")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getObject(1)).isNull();
            }
            statement.executeUpdate("delete from reservation_alternative_time");
            statement.executeUpdate("delete from reservation where id = 1");
            try (var result = statement.executeQuery("select count(*) from reservation_rebook_entry")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isZero();
            }
        }
    }

    @Test
    void V60_실패_예약당_재요청_자리는_하나이고_고객이_취소해_비운_재요청만_유일성에서_빠진다() throws Exception {
        Flyway beforeV60 = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").target("59?").cleanDisabled(false).load();
        beforeV60.clean();
        beforeV60.migrate();
        String row = "7,'예약자','ANYWHERE','식당','주소','2090-01-01 18:00:00',1,0,0,";
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            // V60 전에 이미 있던 재요청(원 예약당 1건)
            statement.executeUpdate(INSERT.replace("updated_at)", "updated_at,original_reservation_id)")
                    + "(1," + row + "'FAILED','CANCELED',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',null),"
                    + "(2," + row + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',1)");
        }
        Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").load().migrate();
        String insertChild = INSERT.replace("updated_at)", "updated_at,original_reservation_id)");
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            // 진행 중인 재요청이 있으면 같은 실패 예약에 두 번째 재요청을 넣을 수 없다
            assertThatThrownBy(() -> statement.executeUpdate(insertChild + "(3," + row
                    + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',1)"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
            // 취소만으로는(관리자 취소 등) 자리가 비지 않는다
            statement.executeUpdate("update reservation set reservation_status = 'CANCELED' where id = 2");
            assertThatThrownBy(() -> statement.executeUpdate(insertChild + "(3," + row
                    + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',1)"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
            // 고객이 비운 자리에는 새 재요청을 넣을 수 있고, 비운 재요청은 여러 건이어도 된다
            statement.executeUpdate("update reservation set rebook_released_at = '2026-12-01 10:00:00' where id = 2");
            statement.executeUpdate(insertChild + "(3," + row
                    + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',1)");
            statement.executeUpdate("update reservation set reservation_status = 'CANCELED', "
                    + "rebook_released_at = '2026-12-01 11:00:00' where id = 3");
            statement.executeUpdate(insertChild + "(4," + row
                    + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',1)");
            // 원 예약 FK는 그대로다
            assertThatThrownBy(() -> statement.executeUpdate(insertChild + "(5," + row
                    + "'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00',999)"))
                    .isInstanceOf(SQLIntegrityConstraintViolationException.class);
            try (var result = statement.executeQuery(
                    "select count(*) from reservation where original_reservation_id = 1")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isEqualTo(3);
            }
        }
    }
}
