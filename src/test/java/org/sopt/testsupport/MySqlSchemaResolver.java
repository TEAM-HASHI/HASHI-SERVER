package org.sopt.testsupport;

import javax.sql.DataSource;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ParameterContext;
import org.junit.jupiter.api.extension.ParameterResolutionException;
import org.junit.jupiter.api.extension.ParameterResolver;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

final class MySqlSchemaResolver implements ParameterResolver {
    @Override
    public boolean supportsParameter(ParameterContext parameter, ExtensionContext context) {
        Class<?> type = parameter.getParameter().getType();
        return parameter.isAnnotated(MySqlSchema.class)
                && (type == DataSource.class || type == DriverManagerDataSource.class);
    }

    @Override
    public Object resolveParameter(ParameterContext parameter, ExtensionContext context) {
        if (context.getTestMethod().isEmpty()) {
            throw new ParameterResolutionException("@MySqlSchema belongs on a test or its per-test lifecycle method");
        }
        var store = context.getStore(ExtensionContext.Namespace.create(MySqlSchema.class));
        return store.getOrComputeIfAbsent(context.getUniqueId(), key -> MySqlTestDatabase.create(),
                MySqlTestDatabase.class).dataSource();
    }
}
