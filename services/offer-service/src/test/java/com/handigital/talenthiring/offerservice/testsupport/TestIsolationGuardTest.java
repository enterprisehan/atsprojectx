package com.handigital.talenthiring.offerservice.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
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
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Proves that {@link TestIsolationGuard} checks the final effective environment of a
 * offer-service test context, whatever the source of a value (a later property source such as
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
    private static final List<String> ALWAYS_UNREACHABLE = List.of(TestDatabaseIsolation.ALWAYS_UNREACHABLE_BASE_URLS);
    private static final String OUTBOX_RELAY = TestIsolationGuard.OUTBOX_RELAY_ENABLED;
    private static final String NOTIFICATION_RELAY = TestIsolationGuard.NOTIFICATION_RELAY_ENABLED;

    private static final String EXTERNAL_DB = "jdbc:postgresql://prod-db.internal:5432/offer_db";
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
    //
    // The fixtures are not tests: they have no @Test methods and are not named *Test, so
    // no runner discovers them. TestContextManager boots each one exactly as the Spring
    // test framework would, @DynamicPropertySource and @SpringBootTest(properties) included.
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

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicAlwaysUnreachableUrlFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(DOWNSTREAM_OPT_IN, () -> "true");
            DOWNSTREAM.forEach(property -> registry.add(property, () -> "http://127.0.0.1:45683"));
            registry.add("interview-service.base-url", () -> "http://127.0.0.1:45684");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicOutboxRelayFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(OUTBOX_RELAY, () -> "true");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicNotificationRelayFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(NOTIFICATION_RELAY, () -> "TRUE");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicRelaxedNotificationRelayFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("offer.notificationOutbox.relay.enabled", () -> "true");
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
    @DisplayName("Real lifecycle: @DynamicPropertySource opening an always-discard URL, even when opted in")
    void realLifecycle_dynamicAlwaysUnreachableUrl_isRejected() {
        assertFixtureRejected(DynamicAlwaysUnreachableUrlFixture.class, "interview-service.base-url");
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource enabling the outcome relay")
    void realLifecycle_dynamicOutboxRelay_isRejected() {
        assertFixtureRejected(DynamicOutboxRelayFixture.class, OUTBOX_RELAY);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource enabling the notification relay")
    void realLifecycle_dynamicNotificationRelay_isRejected() {
        assertFixtureRejected(DynamicNotificationRelayFixture.class, NOTIFICATION_RELAY);
    }

    @Test
    @DisplayName("Real lifecycle: @DynamicPropertySource enabling the notification relay in a relaxed spelling")
    void realLifecycle_dynamicRelaxedNotificationRelay_isRejected() {
        assertFixtureRejected(DynamicRelaxedNotificationRelayFixture.class, NOTIFICATION_RELAY);
    }

    @Test
    @DisplayName("Real lifecycle: opted-in loopback Eureka and downstream stubs load")
    void realLifecycle_optedInLoopbackStubs_load() throws Exception {
        new TestContextManager(DynamicValidStubsFixture.class).prepareTestInstance(new DynamicValidStubsFixture());

        assertThat(PROBE_CREATED).isTrue();
    }

    // =========================================================================
    // Part 2: a context whose environment went through TestDatabaseIsolation.
    //
    // "lowEnv" replaces the real OS environment (lowest precedence, below the isolation
    // defaults, as real environment variables are); "later" is added on top of everything
    // (highest precedence, as @DynamicPropertySource values are).
    // =========================================================================

    private static StandardEnvironment isolatedEnvironment(Map<String, Object> lowEnv, PropertySource<?> later) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new HashMap<>(lowEnv)));
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (later != null) {
            environment.getPropertySources().addFirst(later);
        }
        return environment;
    }

    private static GenericApplicationContext context(Map<String, Object> lowEnv, PropertySource<?> later) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(isolatedEnvironment(lowEnv, later));
        new TestIsolationGuard().initialize(context);
        context.registerBean(Probe.class);
        return context;
    }

    private static PropertySource<?> later(Map<String, Object> properties) {
        return new MapPropertySource("added-after-isolation", new HashMap<>(properties));
    }

    private static PropertySource<?> laterEnvironmentVariables(Map<String, Object> variables) {
        return new SystemEnvironmentPropertySource("env-added-after-isolation", new HashMap<>(variables));
    }

    private static Throwable refreshFailure(Map<String, Object> lowEnv, PropertySource<?> later) {
        try (GenericApplicationContext context = context(lowEnv, later)) {
            Throwable failure = catchThrowable(context::refresh);
            assertThat(failure).as("refresh must fail").isNotNull();
            return NestedExceptionUtils.getMostSpecificCause(failure);
        }
    }

    private static void assertRejected(Map<String, Object> lowEnv, PropertySource<?> later, String... messageParts) {
        Throwable cause = refreshFailure(lowEnv, later);

        assertThat(cause).isInstanceOf(IllegalStateException.class);
        for (String part : messageParts) {
            assertThat(cause).hasMessageContaining(part);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for a rejected configuration").isFalse();
    }

    private static void assertLaterRejected(Map<String, Object> later, String... messageParts) {
        assertRejected(Map.of(), later(later), messageParts);
    }

    private static void assertRefreshes(Map<String, Object> lowEnv, PropertySource<?> later) {
        try (GenericApplicationContext context = context(lowEnv, later)) {
            assertThatCode(context::refresh).doesNotThrowAnyException();
        }
        assertThat(PROBE_CREATED).isTrue();
    }

    private static void assertRefreshes(Map<String, Object> later) {
        assertRefreshes(Map.of(), later.isEmpty() ? null : later(later));
    }

    // ---- legitimate configurations

    @Test
    void isolationDefaults_refresh() {
        assertRefreshes(Map.of());
    }

    @Test
    void isolatedInMemoryH2Datasource_refreshes() {
        assertRefreshes(Map.of(DATASOURCE_URL, "jdbc:h2:mem:guard;DB_CLOSE_DELAY=-1", DRIVER, "org.h2.Driver"));
    }

    @Test
    void isolatedHikariAndFlywayUrls_refresh() {
        assertRefreshes(Map.of("spring.datasource.hikari.jdbc-url", ISOLATED_DB, FLYWAY_URL, ISOLATED_DB));
    }

    @Test
    void environmentVariableDatasourceUrl_isOverriddenByTheIsolationDefaults() {
        // A real SPRING_DATASOURCE_URL ranks below TestDatabaseIsolation, so it never wins.
        assertRefreshes(Map.of("SPRING_DATASOURCE_URL", EXTERNAL_DB), null);
    }

    // ---- spring.datasource.url and driver

    @Test
    void externalDatasourceUrl_isRejected_andCredentialsAreNotShown() {
        Throwable cause = refreshFailure(Map.of(),
                later(Map.of(DATASOURCE_URL, "jdbc:postgresql://admin:s3cret@prod-db:5432/offer_db?password=s3cret")));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(NON_TEST_DB)
                .hasMessageContaining(DATASOURCE_URL)
                .hasMessageNotContaining("s3cret")
                .hasMessageNotContaining("admin");
        assertThat(PROBE_CREATED).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "jdbc:h2:file:./offer", "jdbc:h2:tcp://db/offer", "JDBC:TC:postgresql:17:///x"})
    void unsafeOrBlankDatasourceUrl_isRejected(String url) {
        assertLaterRejected(Map.of(DATASOURCE_URL, url), NON_TEST_DB, DATASOURCE_URL);
    }

    @Test
    void highPrecedenceEnvironmentVariableDatasourceUrl_isRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("SPRING_DATASOURCE_URL", EXTERNAL_DB)),
                NON_TEST_DB, DATASOURCE_URL);
    }

    @Test
    void missingDatasourceUrl_isRejectedByTheGuardDirectly() {
        StandardEnvironment environment = isolatedEnvironment(Map.of(), null);
        PropertySource<?> isolation = environment.getPropertySources().get("testDatabaseIsolation");
        assertThat(isolation).isInstanceOf(MapPropertySource.class);
        ((MapPropertySource) isolation).getSource().remove(DATASOURCE_URL);
        assertThat(environment.getProperty(DATASOURCE_URL)).as("property must be absent").isNull();

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(environment))
                .withMessageContaining(NON_TEST_DB)
                .withMessageContaining(DATASOURCE_URL);
    }

    @Test
    void driverIncompatibleWithTestcontainers_isRejected() {
        assertLaterRejected(Map.of(DRIVER, "org.postgresql.Driver"), DRIVER, "org.postgresql.Driver");
    }

    @Test
    void driverIncompatibleWithH2_isRejected() {
        assertLaterRejected(Map.of(DATASOURCE_URL, "jdbc:h2:mem:guard", DRIVER, "org.postgresql.Driver"), DRIVER);
    }

    // ---- spring.datasource.hikari.jdbc-url (relaxed binding)

    @ParameterizedTest
    @ValueSource(strings = {
            "spring.datasource.hikari.jdbc-url",
            "spring.datasource.hikari.jdbcUrl",
            "spring.datasource.hikari.jdbcurl",
            "spring.datasource.hikari.jdbc_url"
    })
    void externalHikariJdbcUrl_inAnyRelaxedSpelling_isRejected(String spelling) {
        assertLaterRejected(Map.of(spelling, EXTERNAL_DB), NON_TEST_DB, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    void hikariEnvironmentVariableName_isJudgedExactlyAsSpringBootBindsIt() {
        // Spring Boot maps SPRING_DATASOURCE_HIKARI_JDBCURL to spring.datasource.hikari.jdbc-url only
        // in the real OS environment source ("systemEnvironment"). The guard binds with the same
        // Binder, so it rejects exactly what the connection pool would receive.
        Map<String, Object> variable = Map.of("SPRING_DATASOURCE_HIKARI_JDBCURL", EXTERNAL_DB);

        StandardEnvironment otherSource = isolatedEnvironment(Map.of(), laterEnvironmentVariables(variable));
        assertThat(Binder.get(otherSource).bind(TestIsolationGuard.HIKARI_JDBC_URL, String.class).isBound())
                .as("Spring Boot does not bind it from another source").isFalse();
        assertThatCode(() -> TestIsolationGuard.check(otherSource)).doesNotThrowAnyException();

        StandardEnvironment osEnvironment = isolatedEnvironment(variable, null);
        assertThat(Binder.get(osEnvironment).bind(TestIsolationGuard.HIKARI_JDBC_URL, String.class).orElse(null))
                .as("Spring Boot binds it from the OS environment").isEqualTo(EXTERNAL_DB);
        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(osEnvironment))
                .withMessageContaining(TestIsolationGuard.HIKARI_JDBC_URL);
    }

    @Test
    void externalHikariJdbcUrl_asRealEnvironmentVariable_isRejected() {
        // The isolation defaults do not touch Hikari, so a real environment variable would reach it.
        assertRejected(Map.of("SPRING_DATASOURCE_HIKARI_JDBCURL", EXTERNAL_DB), null,
                NON_TEST_DB, TestIsolationGuard.HIKARI_JDBC_URL);
    }

    // ---- spring.flyway.url

    @ParameterizedTest
    @ValueSource(strings = {"spring.flyway.url", "spring.flyway.URL"})
    void externalFlywayUrl_isRejected(String spelling) {
        assertLaterRejected(Map.of(spelling, EXTERNAL_DB), NON_TEST_DB, FLYWAY_URL);
    }

    @Test
    void externalFlywayUrl_asRealEnvironmentVariable_isRejected() {
        assertRejected(Map.of("SPRING_FLYWAY_URL", EXTERNAL_DB), null, NON_TEST_DB, FLYWAY_URL);
    }

    @Test
    void externalFlywayUrl_asHighPrecedenceEnvironmentVariable_isRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("SPRING_FLYWAY_URL", EXTERNAL_DB)),
                NON_TEST_DB, FLYWAY_URL);
    }

    // ---- other connection targets

    @Test
    void jndiDataSource_isRejected() {
        assertLaterRejected(Map.of("spring.datasource.jndi-name", "java:comp/env/jdbc/offer"),
                TestIsolationGuard.DATASOURCE_JNDI_NAME);
    }

    @Test
    void hikariDataSourceClassName_isRejected() {
        assertLaterRejected(Map.of("spring.datasource.hikari.dataSourceClassName", "org.postgresql.ds.PGSimpleDataSource"),
                TestIsolationGuard.HIKARI_DATA_SOURCE_CLASS_NAME);
    }

    @Test
    void hikariDataSourceProperties_areRejected() {
        assertLaterRejected(Map.of("spring.datasource.hikari.data-source-properties.url", EXTERNAL_DB),
                TestIsolationGuard.HIKARI_DATA_SOURCE_PROPERTIES);
    }

    // ---- Eureka

    @Test
    void eurekaEnabledWithoutOptIn_isRejected() {
        assertLaterRejected(Map.of(EUREKA_ENABLED, "true"), EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    void eurekaEnabledAsHighPrecedenceEnvironmentVariable_isRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("EUREKA_CLIENT_ENABLED", "true")),
                EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    void eurekaEnabledWithANonBooleanValue_isRejected() {
        assertLaterRejected(Map.of(EUREKA_ENABLED, "yes-please"), EUREKA_ENABLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "eureka.client.service-url.defaultZone",
            "eureka.client.serviceUrl.defaultZone",
            "eureka.client.service-url.zone-b"
    })
    void anyRegistryUrlChangedWithoutOptIn_isRejected(String property) {
        assertLaterRejected(Map.of(property, "http://discovery-server:8761/eureka/"), "eureka.client.service-url", EUREKA_OPT_IN);
    }

    @Test
    void optedInLoopbackRegistry_refreshes() {
        assertRefreshes(Map.of(EUREKA_OPT_IN, "true", EUREKA_ENABLED, "true", DEFAULT_ZONE, "http://127.0.0.1:12345/eureka/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/eureka/",
            "http://discovery-server:8761/eureka/",
            "http://localhost:8761/eureka/",
            "http://127.0.0.1/eureka/"
    })
    void optedInButNonLoopbackRegistry_isRejected(String zone) {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, zone), "eureka.client.service-url");
    }

    @Test
    void optedInWithAnExtraNonLoopbackZone_isRejected() {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true",
                DEFAULT_ZONE, "http://127.0.0.1:12345/eureka/",
                "eureka.client.service-url.zone-b", "http://discovery-server:8761/eureka/"),
                "eureka.client.service-url.zone-b");
    }

    // ---- downstream base URLs

    @ParameterizedTest
    @ValueSource(strings = {"application-service.base-url", "candidate-service.base-url",
            "job-service.base-url", "notification-service.base-url"})
    void downstreamUrlChangedWithoutOptIn_isRejected(String property) {
        assertLaterRejected(Map.of(property, "http://real-service.internal:8080"), property, DOWNSTREAM_OPT_IN);
    }

    @Test
    void downstreamUrlAsHighPrecedenceEnvironmentVariable_isRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("JOB_SERVICE_BASE_URL", "http://job-service:8082")),
                "job-service.base-url", DOWNSTREAM_OPT_IN);
    }

    @Test
    void optedInLoopbackDownstreamStubs_refresh() {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true"));
        DOWNSTREAM.forEach(property -> properties.put(property, "http://127.0.0.1:12345"));

        assertRefreshes(properties);
    }

    @ParameterizedTest
    @ValueSource(strings = {"application-service.base-url", "candidate-service.base-url",
            "job-service.base-url", "notification-service.base-url"})
    void optedInButCraftedDownstreamUrl_isRejected(String property) {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true"));
        DOWNSTREAM.forEach(other -> properties.put(other, "http://127.0.0.1:12345"));
        properties.put(property, "http://127.0.0.1:x@example.com/");

        assertLaterRejected(properties, property);
    }

    // ---- the two opt-ins are independent

    @Test
    void theEurekaOptInDoesNotOpenDownstreamUrls() {
        Map<String, Object> properties = new HashMap<>(Map.of(
                EUREKA_OPT_IN, "true", DEFAULT_ZONE, "http://127.0.0.1:12345/eureka/"));
        properties.put("application-service.base-url", "http://127.0.0.1:12345");

        assertLaterRejected(properties, "application-service.base-url", DOWNSTREAM_OPT_IN);
    }

    @Test
    void theDownstreamOptInDoesNotEnableEureka() {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true", EUREKA_ENABLED, "true"));
        DOWNSTREAM.forEach(property -> properties.put(property, "http://127.0.0.1:12345"));

        assertLaterRejected(properties, EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    // ---- base URLs offer-service does not call: the discard port in every mode

    @ParameterizedTest
    @ValueSource(strings = {"auth-service.base-url", "document-service.base-url", "interview-service.base-url"})
    void alwaysUnreachableUrlChanged_isRejectedWithoutTheOptIn(String property) {
        assertLaterRejected(Map.of(property, "http://real-service.internal:8080"), property);
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth-service.base-url", "document-service.base-url", "interview-service.base-url"})
    void alwaysUnreachableUrl_isRejectedEvenAsALoopbackStubWithTheOptIn(String property) {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true"));
        DOWNSTREAM.forEach(other -> properties.put(other, "http://127.0.0.1:12345"));
        properties.put(property, "http://127.0.0.1:12345");

        assertLaterRejected(properties, property);
    }

    @Test
    void alwaysUnreachableUrlAsHighPrecedenceEnvironmentVariable_isRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("DOCUMENT_SERVICE_BASE_URL", "http://document-service:8085")),
                "document-service.base-url");
    }

    @Test
    void isolationDefaults_keepTheAlwaysUnreachableUrlsOnTheDiscardPort_withTheDownstreamOptIn() {
        Map<String, Object> osEnvironment = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true"));
        DOWNSTREAM.forEach(property -> osEnvironment.put(property, "http://127.0.0.1:12345"));
        ALWAYS_UNREACHABLE.forEach(property -> osEnvironment.put(property, "http://127.0.0.1:12345"));

        StandardEnvironment environment = isolatedEnvironment(osEnvironment, null);

        ALWAYS_UNREACHABLE.forEach(property ->
                assertThat(environment.getProperty(property)).as(property).isEqualTo("http://127.0.0.1:9"));
    }

    // ---- relays: tests drive them directly, never on a schedule

    @Test
    void isolationDefaults_turnBothRelaysOff() {
        StandardEnvironment environment = isolatedEnvironment(Map.of(), null);

        assertThat(environment.getProperty(OUTBOX_RELAY)).isEqualTo("false");
        assertThat(environment.getProperty(NOTIFICATION_RELAY)).isEqualTo("false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1", "off", "no", "0", "", " false"})
    void outboxRelayNotExactlyFalse_isRejected(String value) {
        assertLaterRejected(Map.of(OUTBOX_RELAY, value), OUTBOX_RELAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1", "off", "no", "0", "", " false"})
    void notificationRelayNotExactlyFalse_isRejected(String value) {
        assertLaterRejected(Map.of(NOTIFICATION_RELAY, value), NOTIFICATION_RELAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2", "enabled"})
    void malformedRelayValues_failClosed(String value) {
        assertLaterRejected(Map.of(OUTBOX_RELAY, value), OUTBOX_RELAY, "not a boolean");
        assertLaterRejected(Map.of(NOTIFICATION_RELAY, value), NOTIFICATION_RELAY, "not a boolean");
    }

    @Test
    void relaysEnabledAsHighPrecedenceEnvironmentVariables_areRejected() {
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("OFFER_OUTBOX_RELAY_ENABLED", "true")), OUTBOX_RELAY);
        assertRejected(Map.of(), laterEnvironmentVariables(Map.of("OFFER_NOTIFICATION_OUTBOX_RELAY_ENABLED", "true")),
                NOTIFICATION_RELAY);
    }

    @Test
    void relaysEnabledWithEitherOptIn_areStillRejected() {
        Map<String, Object> properties = new HashMap<>(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE,
                "http://127.0.0.1:12345/eureka/", DOWNSTREAM_OPT_IN, "true", OUTBOX_RELAY, "true"));
        DOWNSTREAM.forEach(property -> properties.put(property, "http://127.0.0.1:12345"));

        assertLaterRejected(properties, OUTBOX_RELAY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE"})
    void relaysExactlyFalse_refresh(String value) {
        assertRefreshes(Map.of(OUTBOX_RELAY, value, NOTIFICATION_RELAY, value));
    }

    // ---- missing isolation defaults and relaxed relay spellings

    /**
     * Refreshes a context whose environment went through TestDatabaseIsolation but then lost one
     * of its defaults (in a real test context TestDatabaseIsolation always sets it).
     */
    private static void assertRejectedWithoutIsolationDefault(String property, String... messageParts) {
        StandardEnvironment environment = isolatedEnvironment(Map.of(), null);
        PropertySource<?> isolation = environment.getPropertySources().get("testDatabaseIsolation");
        assertThat(isolation).isInstanceOf(MapPropertySource.class);
        assertThat(((MapPropertySource) isolation).getSource().remove(property))
                .as(property + " is an isolation default").isNotNull();
        assertThat(environment.getProperty(property)).as("property must be absent").isNull();

        Throwable cause;
        try (GenericApplicationContext context = new GenericApplicationContext()) {
            context.setEnvironment(environment);
            new TestIsolationGuard().initialize(context);
            context.registerBean(Probe.class);
            Throwable failure = catchThrowable(context::refresh);
            assertThat(failure).as("refresh must fail").isNotNull();
            cause = NestedExceptionUtils.getMostSpecificCause(failure);
        }
        assertThat(cause).isInstanceOf(IllegalStateException.class);
        for (String part : messageParts) {
            assertThat(cause).hasMessageContaining(part);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for a rejected configuration").isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"offer.outbox.relay.enabled", "offer.notification-outbox.relay.enabled"})
    void missingRelayFlag_isRejectedBeforeAnyBeanIsCreated(String property) {
        assertRejectedWithoutIsolationDefault(property, property, "must be false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"auth-service.base-url", "document-service.base-url", "interview-service.base-url"})
    void missingAlwaysUnreachableUrl_isRejectedBeforeAnyBeanIsCreated(String property) {
        assertRejectedWithoutIsolationDefault(property, property, "discard port");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "offer.notificationOutbox.relay.enabled",
            "offer.notification_outbox.relay.enabled",
            "offer.NOTIFICATION-OUTBOX.relay.enabled"
    })
    void relaxedRelaySpelling_isReadAsTheRelayFlag_andRejectedWhenEnabled(String spelling) {
        PropertySource<?> later = later(Map.of(spelling, "true"));
        assertThat(Binder.get(isolatedEnvironment(Map.of(), later)).bind(NOTIFICATION_RELAY, Boolean.class).get())
                .as("Spring Boot binds " + spelling + " as " + NOTIFICATION_RELAY).isTrue();

        assertRejected(Map.of(), later, NOTIFICATION_RELAY, "must be false");
    }
}
