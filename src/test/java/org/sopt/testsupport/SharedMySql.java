package org.sopt.testsupport;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.MySQLContainer;

public final class SharedMySql {
    // Testcontainers' resource reaper removes the server with the test JVM.
    private static final MySQLContainer<?> SERVER = new MySQLContainer<>("mysql:8.4");
    private static final AtomicInteger NEXT_DATABASE = new AtomicInteger();

    static {
        SERVER.start();
    }

    private SharedMySql() {}

    // Each class declares its own @DynamicPropertySource, giving it a distinct Spring context cache key.
    public static void registerDatabase(DynamicPropertyRegistry registry) throws SQLException {
        String database = "suite" + NEXT_DATABASE.incrementAndGet();
        try (var connection = DriverManager.getConnection(SERVER.getJdbcUrl(), "root", SERVER.getPassword());
             var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database);
            statement.execute("CREATE USER '" + database + "'@'%' IDENTIFIED BY 'suite-test'");
            statement.execute("GRANT ALL ON " + database + ".* TO '" + database + "'@'%'");
        }
        String url = "jdbc:mysql://" + SERVER.getHost() + ":" + SERVER.getMappedPort(3306)
                + "/" + database + "?useSSL=false&allowPublicKeyRetrieval=true";
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> database);
        registry.add("spring.datasource.password", () -> "suite-test");
    }
}
