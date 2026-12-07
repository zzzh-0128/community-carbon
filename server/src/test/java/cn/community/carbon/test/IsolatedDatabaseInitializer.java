package cn.community.carbon.test;

import java.util.Map;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.MapPropertySource;

/** Applies before Spring creates the application's connection pool or runs Flyway. */
public class IsolatedDatabaseInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
    @Override
    public void initialize(ConfigurableApplicationContext context) {
        String url = required("CARBON_TEST_DB_URL");
        String user = required("CARBON_TEST_DB_USER");
        String password = required("CARBON_TEST_DB_PASSWORD");
        var isolated = new MapPropertySource("isolatedIntegrationDatabase", Map.of(
            "spring.datasource.url", url,
            "spring.datasource.username", user,
            "spring.datasource.password", password,
            "spring.flyway.url", url,
            "spring.flyway.user", user,
            "spring.flyway.password", password,
            "CARBON_ADMIN_USERNAME", "",
            "CARBON_ADMIN_PASSWORD", ""
        ));
        context.getEnvironment().getPropertySources().addFirst(isolated);
    }

    private static String required(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("An isolated MySQL test database is required. Set " + name);
        }
        return value;
    }
}
