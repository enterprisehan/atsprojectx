package com.handigital.talenthiring.authservice.testsupport;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

/**
 * Test-only safety net: no test in this module may ever reach the developer's
 * real {@code auth_db} (the controller/filter/permission tests insert and
 * delete users, refresh tokens and per-tenant role seeds).
 *
 * Registered through {@code src/test/resources/META-INF/spring.factories}, so
 * it applies to every Spring context a test starts — no per-class annotation
 * needed — and it is never on the production classpath. Its property source is
 * added FIRST, so it outranks application.yaml, environment variables such as
 * {@code AUTH_DB_URL}/{@code SPRING_DATASOURCE_URL}, and {@code @TestPropertySource}.
 *
 * The datasource becomes a throwaway Testcontainers PostgreSQL database
 * ({@code jdbc:tc:} URL): started lazily on first connection, migrated by the
 * normal Flyway scripts, and removed when the test JVM exits. If Docker is not
 * available the tests fail — they never fall back to a real database.
 */
public class TestDatabaseIsolation implements EnvironmentPostProcessor, Ordered {

    static final String TEST_DATASOURCE_URL =
            "jdbc:tc:postgresql:17-alpine:///auth_test_db?TC_DAEMON=true";

    /** Port 9 (discard) refuses connections. */
    static final String UNREACHABLE_EUREKA_URL = "http://127.0.0.1:9/eureka/";

    /**
     * Set by a test that runs its own loopback Eureka stub. Without it, Eureka is
     * off and points nowhere, whatever the environment says.
     */
    public static final String EUREKA_STUB_PROPERTY = "test-support.eureka-stub";

    /** Port 9 (discard) refuses connections, so an unmocked call to notification-service fails fast. */
    static final String UNREACHABLE_SERVICE_URL = "http://127.0.0.1:9";

    /** The one downstream service this service calls. */
    public static final String NOTIFICATION_BASE_URL = "notification-service.base-url";

    /**
     * Set by a test that runs its own 127.0.0.1 recorder for notification-service.
     * Without it, {@link #NOTIFICATION_BASE_URL} is forced to {@link #UNREACHABLE_SERVICE_URL}.
     * {@link TestIsolationGuard} re-checks the final value before any bean is created.
     */
    public static final String DOWNSTREAM_STUBS_PROPERTY = "test-support.downstream-stubs";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new HashMap<>();

        if (!isIsolated(environment.getProperty("spring.datasource.url"))) {
            overrides.put("spring.datasource.url", TEST_DATASOURCE_URL);
            overrides.put("spring.datasource.driver-class-name", "org.testcontainers.jdbc.ContainerDatabaseDriver");
            overrides.put("spring.datasource.username", "test");
            overrides.put("spring.datasource.password", "test");
        }
        // Tests run without an SMTP server on localhost:1025; keep test health independent of mail.
        overrides.put("management.health.mail.enabled", "false");

        // No background relay in tests: its scheduler would claim and retry outbox rows
        // behind a test's back. Tests drive CandidateActivationNotificationRelay.runOnce directly.
        overrides.put("auth.notification-outbox.relay.enabled", "false");
        // notification-service is reachable only through a test's own 127.0.0.1 stub.
        if ("true".equals(environment.getProperty(DOWNSTREAM_STUBS_PROPERTY))) {
            LoopbackUrls.requireLoopbackStubUrl(NOTIFICATION_BASE_URL, environment.getProperty(NOTIFICATION_BASE_URL));
        } else {
            overrides.put(NOTIFICATION_BASE_URL, UNREACHABLE_SERVICE_URL);
        }

        // With DNS lookup the Eureka client ignores eureka.client.service-url and resolves its
        // registries from DNS TXT records, so no test may use it, with or without the Eureka stub.
        overrides.put("eureka.client.use-dns-for-fetching-service-urls", "false");
        // No test may register with a real registry (e.g. a discovery-server running on
        // localhost:8761). Only a test with its own 127.0.0.1 stub may enable Eureka.
        if ("true".equals(environment.getProperty(EUREKA_STUB_PROPERTY))) {
            LoopbackUrls.requireLoopbackStubUrl("eureka.client.service-url.defaultZone",
                    environment.getProperty("eureka.client.service-url.defaultZone"));
        } else {
            overrides.put("eureka.client.enabled", "false");
            overrides.put("eureka.client.service-url.defaultZone", UNREACHABLE_EUREKA_URL);
        }

        environment.getPropertySources().addFirst(new MapPropertySource("testDatabaseIsolation", overrides));

        String effective = environment.getProperty("spring.datasource.url");
        if (!isIsolated(effective)) {
            throw new IllegalStateException("Refusing to start a test context against a non-test database: "
                    + TestIsolationGuard.sanitizeUrl(effective));
        }
    }

    static boolean isIsolated(String url) {
        return url != null && (url.startsWith("jdbc:tc:") || url.startsWith("jdbc:h2:mem:"));
    }

    @Override
    public int getOrder() {
        // Run after config data has been loaded so the check sees the final value.
        return Ordered.LOWEST_PRECEDENCE;
    }
}
