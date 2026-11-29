package com.handigital.talenthiring.interviewservice.testsupport;

import org.springframework.boot.EnvironmentPostProcessor;
import org.springframework.boot.SpringApplication;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.util.HashMap;
import java.util.Map;

/**
 * Test-only safety net: no test in this module may ever reach the developer's
 * real {@code interview_db} (or a running dev service / registry).
 *
 * Registered through {@code src/test/resources/META-INF/spring.factories}, so
 * it applies to every Spring context a test starts — no per-class annotation
 * needed — and it is never on the production classpath. Its property source is
 * added FIRST, so it outranks application.yaml, environment variables such as
 * {@code INTERVIEW_DB_URL}/{@code SPRING_DATASOURCE_URL}, and
 * {@code @TestPropertySource}.
 *
 * The datasource becomes a throwaway Testcontainers PostgreSQL database
 * ({@code jdbc:tc:} URL): started lazily on first connection, migrated by the
 * normal Flyway scripts, and removed when the test JVM exits. If Docker is not
 * available the tests fail — they never fall back to a real database.
 */
public class TestDatabaseIsolation implements EnvironmentPostProcessor, Ordered {

    public static final String TEST_DATASOURCE_URL =
            "jdbc:tc:postgresql:17-alpine:///interview_test_db?TC_DAEMON=true";

    /** Port 9 (discard) refuses connections, so an unmocked cross-service call fails fast. */
    public static final String UNREACHABLE_SERVICE_URL = "http://127.0.0.1:9";

    /**
     * Set by a test that runs its own loopback Eureka stub. Without it, Eureka is
     * off and points nowhere, whatever the environment says.
     */
    public static final String EUREKA_STUB_PROPERTY = "test-support.eureka-stub";

    /**
     * Set by a test that runs its own 127.0.0.1 recorders for downstream services.
     * Without it, downstream base URLs are forced to {@link #UNREACHABLE_SERVICE_URL}.
     */
    public static final String DOWNSTREAM_STUBS_PROPERTY = "test-support.downstream-stubs";

    /** Set by the disposable end-to-end test that runs the relay on its real schedule. */
    public static final String RELAY_SCHEDULE_PROPERTY = "test-support.relay-schedule";

    /** The downstream base URLs this service calls; {@link TestIsolationGuard} re-checks the same list. */
    public static final String[] DOWNSTREAM_BASE_URLS = {
            "application-service.base-url", "candidate-service.base-url", "auth-service.base-url"
    };

    /** Base URLs kept on the discard port in every mode; {@link TestIsolationGuard} re-checks them. */
    public static final String[] ALWAYS_UNREACHABLE_BASE_URLS = {
            "job-service.base-url", "document-service.base-url"
    };

    /** The discard-port registry URL Eureka is pointed at without the Eureka stub opt-in. */
    public static final String UNREACHABLE_EUREKA_URL = UNREACHABLE_SERVICE_URL + "/eureka/";

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment environment, SpringApplication application) {
        Map<String, Object> overrides = new HashMap<>();

        if (!isIsolated(environment.getProperty("spring.datasource.url"))) {
            overrides.put("spring.datasource.url", TEST_DATASOURCE_URL);
            overrides.put("spring.datasource.driver-class-name", "org.testcontainers.jdbc.ContainerDatabaseDriver");
            overrides.put("spring.datasource.username", "test");
            overrides.put("spring.datasource.password", "test");
        }
        for (String property : ALWAYS_UNREACHABLE_BASE_URLS) {
            overrides.put(property, UNREACHABLE_SERVICE_URL);
        }
        if ("true".equals(environment.getProperty(DOWNSTREAM_STUBS_PROPERTY))) {
            for (String property : DOWNSTREAM_BASE_URLS) {
                LoopbackUrls.requireLoopbackStubUrl(property, environment.getProperty(property));
            }
        } else {
            for (String property : DOWNSTREAM_BASE_URLS) {
                overrides.put(property, UNREACHABLE_SERVICE_URL);
            }
        }
        // Tests drive the panel-outcome relay directly, so a scheduled run can never race them.
        // Only the disposable end-to-end test opts in, to prove the schedule itself.
        if (!"true".equals(environment.getProperty(RELAY_SCHEDULE_PROPERTY))) {
            overrides.put("interview.outbox.relay.enabled", "false");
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
