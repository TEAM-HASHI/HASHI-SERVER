package org.sopt.hashi.config;

import org.flywaydb.core.Flyway;

/** Runs the packaged migrations with a separate database user, without starting Spring or its consumers. */
public final class SchemaMigration {

    private SchemaMigration() {
    }

    public static void main(String[] args) {
        Flyway.configure()
                .dataSource(required("SPRING_DATASOURCE_URL"), required("SPRING_DATASOURCE_USERNAME"),
                        required("SPRING_DATASOURCE_PASSWORD"))
                .locations("classpath:db/migration")
                .createSchemas(false)
                .cleanDisabled(true)
                .baselineOnMigrate(false)
                .outOfOrder(false)
                .validateOnMigrate(true)
                .load()
                .migrate();
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Missing " + name);
        }
        return value;
    }
}
