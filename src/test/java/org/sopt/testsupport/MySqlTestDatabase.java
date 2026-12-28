package org.sopt.testsupport;

import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.extension.ExtensionContext.Store.CloseableResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.MySQLContainer;

/** Owns a schema and a schema-scoped account inside the test JVM's disposable server. */
final class MySqlTestDatabase implements CloseableResource, AutoCloseable {
    private static final MySQLContainer<?> SERVER = new MySQLContainer<>("mysql:8.4");
    private static final AtomicInteger NEXT_DATABASE = new AtomicInteger();

    static {
        SERVER.start();
    }

    private final String name;
    private final DriverManagerDataSource dataSource;

    private MySqlTestDatabase(String name) {
        this.name = name;
        String url = "jdbc:mysql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(3306)
                + "/" + name + "?useSSL=false&allowPublicKeyRetrieval=true";
        dataSource = new DriverManagerDataSource(url, name, UUID.randomUUID().toString());
    }

    static MySqlTestDatabase create() {
        String name = "suite" + NEXT_DATABASE.incrementAndGet();
        var database = new MySqlTestDatabase(name);
        try (var connection = adminDataSource().getConnection(); var sql = connection.createStatement()) {
            sql.execute("CREATE DATABASE " + name);
            sql.execute("CREATE USER '" + name + "'@'%' IDENTIFIED BY '"
                    + database.dataSource.getPassword() + "'");
            sql.execute("GRANT ALL ON " + name + ".* TO '" + name + "'@'%'");
            return database;
        } catch (SQLException ex) {
            try {
                database.close();
            } catch (SQLException cleanup) {
                ex.addSuppressed(cleanup);
            }
            throw new IllegalStateException("Cannot create MySQL test database " + name, ex);
        }
    }

    DriverManagerDataSource dataSource() {
        return dataSource;
    }

    MySqlLockWaits lockWaits() {
        return new MySqlLockWaits(new JdbcTemplate(adminDataSource()), name);
    }

    private static DriverManagerDataSource adminDataSource() {
        return new DriverManagerDataSource(SERVER.getJdbcUrl(), "root", SERVER.getPassword());
    }

    @Override
    public void close() throws SQLException {
        try (var connection = adminDataSource().getConnection(); var sql = connection.createStatement()) {
            sql.execute("DROP DATABASE IF EXISTS " + name);
            sql.execute("DROP USER IF EXISTS '" + name + "'@'%'");
        }
    }
}
