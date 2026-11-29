package com.handigital.talenthiring.auditservice.testsupport;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

/**
 * Test-only safety net: no test in audit-service may ever reach the developer's
 * real database.
 */
public class TestDatabaseIsolation implements EnvironmentPostProcessor, Ordered {

    static final String TEST_DATASOURCE_URL =
            "jdbc:tc:postgresql:17-alpine:///audit_test_db?TC_DAEMON=true";

    static final String UNREACHABLE_EUREKA_URL = "http://127.0.0.1:9/eureka/";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new HashMap<>();

        if (!isIsolated(environment.getProperty("spring.datasource.url"))) {
            overrides.put("spring.datasource.url", TEST_DATASOURCE_URL);
            overrides.put("spring.datasource.driver-class-name", "org.testcontainers.jdbc.ContainerDatabaseDriver");
            overrides.put("spring.datasource.username", "test");
            overrides.put("spring.datasource.password", "test");
        }

        overrides.put("eureka.client.enabled", "false");
        overrides.put("eureka.client.service-url.defaultZone", UNREACHABLE_EUREKA_URL);

        environment.getPropertySources().addFirst(new MapPropertySource("testDatabaseIsolation", overrides));

        String effective = environment.getProperty("spring.datasource.url");
        if (!isIsolated(effective)) {
            throw new IllegalStateException("Refusing to start a test context against a non-test database: "
                    + TestIsolationGuard.sanitizeUrl(effective));
        }
    }

    public static boolean isIsolated(String url) {
        return url != null && (url.startsWith("jdbc:tc:") || url.startsWith("jdbc:h2:mem:"));
    }

    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }
}
