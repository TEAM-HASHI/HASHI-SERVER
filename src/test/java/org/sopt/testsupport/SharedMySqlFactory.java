package org.sopt.testsupport;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;
import org.testcontainers.containers.MySQLContainer;

final class SharedMySqlFactory implements ContextCustomizerFactory {
    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> attributes) {
        return new IsolatedDatabase(testClass);
    }

    // Spring includes the customizer in its cache key. Two classes must never get the same database.
    private record IsolatedDatabase(Class<?> testClass) implements ContextCustomizer {
        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration config) {
            MySQLContainer<?> server = Server.INSTANCE;
            String database = "suite" + Server.NEXT_DATABASE.incrementAndGet();
            try (var connection = DriverManager.getConnection(server.getJdbcUrl(), "root", server.getPassword());
                 var statement = connection.createStatement()) {
                statement.execute("CREATE DATABASE " + database);
                statement.execute("CREATE USER '" + database + "'@'%' IDENTIFIED BY 'suite-test'");
                statement.execute("GRANT ALL ON " + database + ".* TO '" + database + "'@'%'");
            } catch (SQLException ex) {
                throw new IllegalStateException("Cannot create MySQL database for " + testClass.getName(), ex);
            }
            String url = "jdbc:mysql://" + server.getHost() + ":" + server.getMappedPort(3306)
                    + "/" + database + "?useSSL=false&allowPublicKeyRetrieval=true";
            TestPropertyValues.of("spring.datasource.url=" + url, "spring.datasource.username=" + database,
                    "spring.datasource.password=suite-test").applyTo(context);
        }
    }

    // Start on context creation, after JUnit's Docker availability condition. Ryuk handles cleanup.
    private static final class Server {
        static final MySQLContainer<?> INSTANCE = new MySQLContainer<>("mysql:8.4");
        static final AtomicInteger NEXT_DATABASE = new AtomicInteger();

        static {
            INSTANCE.start();
        }
    }
}
