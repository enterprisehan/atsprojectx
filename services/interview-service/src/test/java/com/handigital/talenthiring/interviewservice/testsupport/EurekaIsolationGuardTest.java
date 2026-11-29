package com.handigital.talenthiring.interviewservice.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockEnvironment;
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
 * Proves that {@link TestIsolationGuard} judges Eureka the way Spring Boot and Spring Cloud
 * actually read it: the enabled flag by what starts the Eureka client, and every registry zone
 * in every relaxed spelling, whatever the source of a value, strictly before any singleton bean
 * is created.
 */
class EurekaIsolationGuardTest {

    private static final String EUREKA_OPT_IN = TestDatabaseIsolation.EUREKA_STUB_PROPERTY;
    private static final String DOWNSTREAM_OPT_IN = TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY;
    private static final String EUREKA_ENABLED = "eureka.client.enabled";
    private static final String SERVICE_URLS = "eureka.client.service-url";
    private static final String DEFAULT_ZONE = "eureka.client.service-url.defaultZone";
    private static final String USE_DNS = "eureka.client.use-dns-for-fetching-service-urls";
    private static final List<String> DOWNSTREAM = List.of(TestDatabaseIsolation.DOWNSTREAM_BASE_URLS);

    private static final String EXTERNAL_REGISTRY = "http://discovery-server:8761/eureka/";
    private static final String LOOPBACK_REGISTRY = "http://127.0.0.1:12345/eureka/";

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

    private static Binder binderWith(String property, String value) {
        return Binder.get(new MockEnvironment().withProperty(property, value));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1"})
    void springBootBinder_readsTheseEnabledValuesAsTrue(String value) {
        assertThat(binderWith(EUREKA_ENABLED, value).bind(EUREKA_ENABLED, Boolean.class).get()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "no", "off", "0"})
    void springBootBinder_readsTheseEnabledValuesAsFalse(String value) {
        assertThat(binderWith(EUREKA_ENABLED, value).bind(EUREKA_ENABLED, Boolean.class).get()).isFalse();
    }

    private static StandardEnvironment isolatedEnvironment() {
        StandardEnvironment environment = new StandardEnvironment();
        Map<String, Object> defaults = new HashMap<>();
        defaults.put(TestIsolationGuard.DATASOURCE_URL, "jdbc:tc:postgresql:17-alpine:///guard_test_db");
        defaults.put(TestIsolationGuard.DATASOURCE_DRIVER, "org.testcontainers.jdbc.ContainerDatabaseDriver");
        defaults.put(EUREKA_ENABLED, "false");
        defaults.put(DEFAULT_ZONE, TestDatabaseIsolation.UNREACHABLE_EUREKA_URL);
        defaults.put(USE_DNS, "false");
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
    void withoutOptIn_enablingEurekaFails() {
        StandardEnvironment env = isolatedEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(EUREKA_ENABLED, "true")));

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(env))
                .withMessageContaining(EUREKA_ENABLED);
    }

    @Test
    void withOptIn_loopbackRegistryPasses() {
        StandardEnvironment env = isolatedEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(
                EUREKA_OPT_IN, "true",
                EUREKA_ENABLED, "true",
                DEFAULT_ZONE, LOOPBACK_REGISTRY
        )));

        assertThatCode(() -> TestIsolationGuard.check(env)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://discovery-server:8761/eureka/",
            "http://localhost:8761/eureka/",
            "http://127.0.0.1:8761/eureka/#frag",
            "http://user:pass@127.0.0.1:8761/eureka/"
    })
    void withOptIn_externalOrInvalidRegistryFails(String invalidZone) {
        StandardEnvironment env = isolatedEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(
                EUREKA_OPT_IN, "true",
                EUREKA_ENABLED, "true",
                DEFAULT_ZONE, invalidZone
        )));

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(env));
    }

    @Test
    void enablingDnsLookup_failsInAnyMode() {
        StandardEnvironment env = isolatedEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("override", Map.of(USE_DNS, "true")));

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(env))
                .withMessageContaining(USE_DNS);

        StandardEnvironment optInEnv = isolatedEnvironment();
        optInEnv.getPropertySources().addFirst(new MapPropertySource("override", Map.of(
                EUREKA_OPT_IN, "true",
                EUREKA_ENABLED, "true",
                DEFAULT_ZONE, LOOPBACK_REGISTRY,
                USE_DNS, "true"
        )));

        assertThatIllegalStateException().isThrownBy(() -> TestIsolationGuard.check(optInEnv))
                .withMessageContaining(USE_DNS);
    }

    // Spring context verification with TestContextManager
    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicExternalEurekaFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(DEFAULT_ZONE, () -> EXTERNAL_REGISTRY);
        }
    }

    @Test
    void externalRegistryViaDynamicPropertySource_failsBeforeSingletonsStart() {
        Throwable failure = catchThrowable(() -> new TestContextManager(DynamicExternalEurekaFixture.class)
                .prepareTestInstance(new DynamicExternalEurekaFixture()));

        assertThat(failure).isNotNull();
        assertThat(NestedExceptionUtils.getMostSpecificCause(failure).getMessage()).contains(DEFAULT_ZONE);
        assertThat(PROBE_CREATED).isFalse();
    }
}
