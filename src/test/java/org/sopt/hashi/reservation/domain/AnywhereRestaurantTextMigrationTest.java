package org.sopt.hashi.reservation.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V61: 어디든 예약 식당명 컬럼을 200자로 넓히고 기존 식당명·200자 초과 주소를 보존한다. */
@Testcontainers(disabledWithoutDocker = true)
class AnywhereRestaurantTextMigrationTest {

    @Container
    static final MySQLContainer<?> MYSQL = new MySQLContainer<>("mysql:8.4")
            .withDatabaseName("hashi").withUsername("hashi").withPassword("hashi");

    private static String insert(long id, String name, String address) {
        return "insert into reservation(id,user_id,reserver_name,reservation_type,restaurant_name,restaurant_address,"
                + "reserved_at,adult_count,teen_count,child_count,reservation_status,payment_status,amount,used_point,"
                + "created_at,updated_at) values (" + id + ",7,'예약자','ANYWHERE','" + name + "','" + address
                + "','2090-01-01 18:00:00',1,0,0,'REQUESTED','PENDING',4000,0,'2026-12-01 09:00:00','2026-12-01 09:00:00')";
    }

    @Test
    void V61_식당명을_200자까지_저장하고_기존_데이터를_자르지_않는다() throws Exception {
        String oldName = "名".repeat(100);
        String longAddress = "住".repeat(255);
        Flyway beforeV61 = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").target("60?").cleanDisabled(false).load();
        beforeV61.clean();
        beforeV61.migrate();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.executeUpdate(insert(1, oldName, longAddress));
            assertThatThrownBy(() -> statement.executeUpdate(insert(2, "名".repeat(101), "도쿄")))
                    .isInstanceOf(SQLException.class);
        }
        Flyway latest = Flyway.configure().dataSource(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword())
                .locations("classpath:db/migration").validateOnMigrate(true).load();
        latest.migrate();
        assertThat(latest.validateWithResult().validationSuccessful).isTrue();
        try (var connection = DriverManager.getConnection(MYSQL.getJdbcUrl(), MYSQL.getUsername(), MYSQL.getPassword());
             var statement = connection.createStatement()) {
            statement.executeUpdate(insert(3, "名".repeat(200), "住".repeat(200)));
            assertThatThrownBy(() -> statement.executeUpdate(insert(4, "名".repeat(201), "도쿄")))
                    .isInstanceOf(SQLException.class);
            try (var result = statement.executeQuery(
                    "select id, restaurant_name, restaurant_address from reservation order by id")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getString("restaurant_name")).isEqualTo(oldName);
                assertThat(result.getString("restaurant_address")).isEqualTo(longAddress);
                assertThat(result.next()).isTrue();
                assertThat(result.getString("restaurant_name")).hasSize(200);
                assertThat(result.getString("restaurant_address")).hasSize(200);
                assertThat(result.next()).isFalse();
            }
            try (var result = statement.executeQuery("select character_maximum_length, is_nullable, collation_name "
                    + "from information_schema.columns where table_schema = database() and table_name = 'reservation' "
                    + "and column_name = 'restaurant_name'")) {
                assertThat(result.next()).isTrue();
                assertThat(result.getLong(1)).isEqualTo(200);
                assertThat(result.getString(2)).isEqualTo("YES");
                assertThat(result.getString(3)).isEqualTo("utf8mb4_unicode_ci");
            }
        }
    }
}
