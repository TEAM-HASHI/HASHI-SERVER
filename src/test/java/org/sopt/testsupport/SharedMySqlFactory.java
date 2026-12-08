package org.sopt.testsupport;

import java.util.List;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;
import org.springframework.test.context.MergedContextConfiguration;

final class SharedMySqlFactory implements ContextCustomizerFactory {
    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass, List<ContextConfigurationAttributes> attributes) {
        return new IsolatedDatabase(testClass);
    }

    // Spring includes the customizer in its cache key. Two classes must never get the same database.
    private record IsolatedDatabase(Class<?> testClass) implements ContextCustomizer {
        @Override
        public void customizeContext(ConfigurableApplicationContext context, MergedContextConfiguration config) {
            var database = MySqlTestDatabase.create();
            context.getBeanFactory().registerSingleton("mySqlLockWaits", database.lockWaits());
            var source = database.dataSource();
            TestPropertyValues.of("spring.datasource.url=" + source.getUrl(),
                    "spring.datasource.username=" + source.getUsername(),
                    "spring.datasource.password=" + source.getPassword()).applyTo(context);
        }
    }
}
