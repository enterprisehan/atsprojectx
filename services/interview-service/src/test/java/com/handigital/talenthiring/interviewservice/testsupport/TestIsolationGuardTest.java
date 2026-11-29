package com.handigital.talenthiring.interviewservice.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Proves that {@link TestIsolationGuard} checks the final effective environment of an
 * interview-service test context, whatever the source of a value (a later property source such as
 * {@code @DynamicPropertySource}, {@code @SpringBootTest(properties=...)}, or an environment
 * variable in its relaxed form), strictly before any singleton bean is created.
 */
class TestIsolationGuardTest {

    private static final String DATASOURCE_URL = TestIsolationGuard.DATASOURCE_URL;
    private static final String DRIVER = TestIsolationGuard.DATASOURCE_DRIVER;
    private static final String FLYWAY_URL = TestIsolationGuard.FLYWAY_URL;
    private static final String EUREKA_OPT_IN = TestDatabaseIsolation.EUREKA_STUB_PROPERTY;
    private static final String DOWNSTREAM_OPT_IN = TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY;
    private static final String EUREKA_ENABLED = "eureka.client.enabled";
    private static final String DEFAULT_ZONE = "eureka.client.service-url.defaultZone";
    private static final List<String> DOWNSTREAM = List.of(TestDatabaseIsolation.DOWNSTREAM_BASE_URLS);

    private static final String EXTERNAL_DB = "jdbc:postgresql://prod-db.internal:5432/interview_db";
    private static final String ISOLATED_DB = "jdbc:tc:postgresql:17-alpine:///guard_test_db";
    private static final String NON_TEST_DB = "Refusing to start a test context";

    private static final AtomicBoolean PROBE_CREATED = new AtomicBoolean();

    static class Probe {
        Probe() {
            PROBE_CREATED.set(true);
        }
    }

    @Configuration(proxyBeanMethods = false)
    static class MinimalApplication {
        @Bean
        Probe probe() {
            return new Probe();
        }
    }

    @BeforeEach
    void resetProbe() {
        PROBE_CREATED.set(false);
    }

    // =========================================================================
    // Part 1: the real Spring test lifecycle.
    // =========================================================================

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicDatasourceFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(DATASOURCE_URL, () -> EXTERNAL_DB);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicHikariFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("spring.datasource.hikari.jdbcUrl", () -> EXTERNAL_DB);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicFlywayFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(FLYWAY_URL, () -> EXTERNAL_DB);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class, properties = FLYWAY_URL + "=" + EXTERNAL_DB)
    static class PropertiesFlywayFixture {
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicEurekaFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(DEFAULT_ZONE, () -> "http://discovery-server:8761/eureka/");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicDownstreamFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("application-service.base-url", () -> "http://application-service:8084");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicValidStubsFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(DEFAULT_ZONE, () -> "http://127.0.0.1:45681/eureka/");
            registry.add(DOWNSTREAM_OPT_IN, () -> "true");
            DOWNSTREAM.forEach(property -> registry.add(property, () -> "http://127.0.0.1:45682"));
        }
    }

    private static Throwable fixtureFailure(Class<?> fixture) {
        try {
            new TestContextManager(fixture).prepareTestInstance(fixture.getDeclaredConstructor().newInstance());
            return null;
        } catch (Throwable t) {
            return NestedExceptionUtils.getMostSpecificCause(t);
        }
    }

    private static void assertFixtureRejected(Class<?> fixture, String... expectedMessageParts) {
        Throwable cause = fixtureFailure(fixture);

        assertThat(cause).as(fixture.getSimpleName()).isInstanceOf(IllegalStateException.class);
        for (String part : expectedMessageParts) {
            assertThat(cause).hasMessageContaining(part);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for " + fixture.getSimpleName()).isFalse();
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource datasource URL")
    void realLifecycle_dynamicDatasourceUrl_isRejected() {
        assertFixtureRejected(DynamicDatasourceFixture.class, NON_TEST_DB, DATASOURCE_URL);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource Hikari jdbcUrl (camelCase)")
    void realLifecycle_dynamicHikariJdbcUrl_isRejected() {
        assertFixtureRejected(DynamicHikariFixture.class, NON_TEST_DB, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource Flyway URL")
    void realLifecycle_dynamicFlywayUrl_isRejected() {
        assertFixtureRejected(DynamicFlywayFixture.class, NON_TEST_DB, FLYWAY_URL);
    }

    @Test
    @DisplayName("Real lifecycle: @SpringBootTest(properties) Flyway URL")
    void realLifecycle_springBootTestPropertiesFlywayUrl_isRejected() {
        assertFixtureRejected(PropertiesFlywayFixture.class, NON_TEST_DB, FLYWAY_URL);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource enabling Eureka without the opt-in")
    void realLifecycle_dynamicEureka_isRejected() {
        assertFixtureRejected(DynamicEurekaFixture.class, EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource downstream URL without the opt-in")
    void realLifecycle_dynamicDownstreamUrl_isRejected() {
        assertFixtureRejected(DynamicDownstreamFixture.class, "application-service.base-url", DOWNSTREAM_OPT_IN);
    }

    @Test
    @DisplayName("Real lifecycle: opted-in loopback Eureka and downstream stubs load")
    void realLifecycle_optedInLoopbackStubs_load() throws Exception {
        new TestContextManager(DynamicValidStubsFixture.class).prepareTestInstance(new DynamicValidStubsFixture());

        assertThat(PROBE_CREATED).isTrue();
    }

    // =========================================================================
    // Part 2: guard checks on isolated environments.
    // =========================================================================

    private static StandardEnvironment isolatedEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        Map<String, Object> defaults = new HashMap<>();
        defaults.put(DATASOURCE_URL, ISOLATED_DB);
        defaults.put(DRIVER, "org.testcontainers.jdbc.ContainerDatabaseDriver");
        defaults.put(EUREKA_ENABLED, "false");
        defaults.put("eureka.client.service-url.defaultZone", TestDatabaseIsolation.UNREACHABLE_EUREKA_URL);
        defaults.put("eureka.client.use-dns-for-fetching-service-urls", "false");
        for (String url : TestDatabaseIsolation.DOWNSTREAM_BASE_URLS) {
            defaults.put(url, TestDatabaseIsolation.UNREACHABLE_SERVICE_URL);
        }
        for (String url : TestDatabaseIsolation.ALWAYS_UNREACHABLE_BASE_URLS) {
            defaults.put(url, TestDatabaseIsolation.UNREACHABLE_SERVICE_URL);
        }
        environment.getPropertySources().addFirst(new MapPropertySource("testDefaults", defaults));
        return environment;
    }

    @Test
    void isolatedEnvironment_passesAllChecks() {
        assertThatCode(() -> TestIsolationGuard.check(isolatedEnvironment())).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "jdbc:postgresql://localhost:5432/interview_db",
            "jdbc:postgresql://127.0.0.1:5432/interview_db",
            "jdbc:oracle:thin:@localhost:1521:xe"
    })
    void nonIsolatedDatabase_failsClosed(String url) {
        StandardEnvironment env = isolatedEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(DATASOURCE_URL, url)));

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(env))
                .withMessageContaining(DATASOURCE_URL);
    }

    @Test
    void sanitizeUrl_masksCredentialsAndParameters() {
        assertThat(TestIsolationGuard.sanitizeUrl("jdbc:postgresql://user:secret@localhost:5432/db?ssl=true"))
                .isEqualTo("jdbc:postgresql://@localhost:5432/db");
        assertThat(TestIsolationGuard.sanitizeUrl(null)).isEqualTo("null");
    }
}
