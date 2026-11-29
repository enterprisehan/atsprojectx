package com.handigital.talenthiring.notificationservice.testsupport;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.netflix.eureka.EurekaClientAutoConfiguration;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.Environment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestContextManager;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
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
    private static final String ZONE_B = "eureka.client.service-url.zone-b";
    private static final String USE_DNS = "eureka.client.use-dns-for-fetching-service-urls";
    private static final List<String> DOWNSTREAM = List.of(TestDatabaseIsolation.AUTH_SERVICE_BASE_URL);

    private static final String EXTERNAL_REGISTRY = "http://discovery-server:8761/eureka/";
    private static final String LOOPBACK_REGISTRY = "http://127.0.0.1:12345/eureka/";
    private static final String LOOPBACK_SERVICE = "http://127.0.0.1:12345";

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
    // Part 1: how Spring Boot and Spring Cloud really read eureka.client.enabled.
    // The guard is built on these observed behaviours, not on assumptions.
    // =========================================================================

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

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2", "enabled"})
    void springBootBinder_failsOnMalformedEnabledValues(String value) {
        assertThatThrownBy(() -> binderWith(EUREKA_ENABLED, value).bind(EUREKA_ENABLED, Boolean.class))
                .isInstanceOf(BindException.class);
    }

    /** Declares exactly the condition Spring Cloud's EurekaClientAutoConfiguration declares (checked below). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(value = "eureka.client.enabled", matchIfMissing = true)
    static class SameConditionAsEurekaClientAutoConfiguration {
        @Bean
        String eurekaClientWouldStart() {
            return "started";
        }
    }

    private static ConditionalOnProperty enabledCondition(Class<?> type) {
        Set<ConditionalOnProperty> conditions =
                AnnotatedElementUtils.findMergedRepeatableAnnotations(type, ConditionalOnProperty.class);
        return conditions.stream()
                .filter(condition -> List.of(condition.value()).contains(EUREKA_ENABLED)
                        || List.of(condition.name()).contains(EUREKA_ENABLED))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void springCloudEurekaClient_isGatedOnTheEnabledFlagWithoutAHavingValue() {
        ConditionalOnProperty real = enabledCondition(EurekaClientAutoConfiguration.class);
        ConditionalOnProperty copy = enabledCondition(SameConditionAsEurekaClientAutoConfiguration.class);

        assertThat(real.havingValue()).isEmpty();
        assertThat(real.matchIfMissing()).isTrue();
        assertThat(copy.havingValue()).isEqualTo(real.havingValue());
        assertThat(copy.matchIfMissing()).isEqualTo(real.matchIfMissing());
    }

    /** The value reaches the condition exactly as given (withPropertyValues would trim it). */
    private static ApplicationContextRunner runnerWithEnabled(String value) {
        return new ApplicationContextRunner()
                .withUserConfiguration(SameConditionAsEurekaClientAutoConfiguration.class)
                .withInitializer(context -> context.getEnvironment().getPropertySources()
                        .addFirst(new MapPropertySource("raw", Map.of(EUREKA_ENABLED, value))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "on", "1", "off", "no", "0", "", " false", "false ", "\tfalse", "yes-please"})
    void springCloudEurekaClient_startsForEveryEnabledValueButFalse(String value) {
        runnerWithEnabled(value).run(context -> assertThat(context).hasBean("eurekaClientWouldStart"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "False"})
    void springCloudEurekaClient_staysOffOnlyForFalse(String value) {
        runnerWithEnabled(value).run(context -> assertThat(context).doesNotHaveBean("eurekaClientWouldStart"));
    }

    @Test
    void springCloudEurekaClient_startsWhenTheEnabledFlagIsMissing() {
        new ApplicationContextRunner()
                .withUserConfiguration(SameConditionAsEurekaClientAutoConfiguration.class)
                .run(context -> assertThat(context).hasBean("eurekaClientWouldStart"));
    }

    @Test
    void springBootBinder_treatsRelaxedZoneSpellingsAsOneRegistryMap() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("eureka.client.serviceUrl.defaultZone", EXTERNAL_REGISTRY)
                .withProperty(ZONE_B, LOOPBACK_REGISTRY);

        Map<String, String> zones = Binder.get(environment)
                .bind(SERVICE_URLS, Bindable.mapOf(String.class, String.class))
                .get();

        assertThat(zones).containsEntry("defaultZone", EXTERNAL_REGISTRY).containsEntry("zone-b", LOOPBACK_REGISTRY);
    }

    /** What Spring Cloud's own EurekaClientConfigBean (prefix eureka.client) ends up with. */
    private static boolean clientConfigUsesDns(Environment environment) {
        EurekaClientConfigBean config = new EurekaClientConfigBean();
        Binder.get(environment).bind(EurekaClientConfigBean.PREFIX, Bindable.ofInstance(config));
        return config.shouldUseDnsForFetchingServiceUrls();
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1", " true"})
    void springCloudClientConfig_usesDnsLookupForTheseValues(String value) {
        assertThat(clientConfigUsesDns(new MockEnvironment().withProperty(USE_DNS, value))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "no", "off", "0"})
    void springCloudClientConfig_doesNotUseDnsLookupForTheseValues(String value) {
        assertThat(clientConfigUsesDns(new MockEnvironment().withProperty(USE_DNS, value))).isFalse();
    }

    @Test
    void springCloudClientConfig_doesNotUseDnsLookupWhenTheFlagIsMissing() {
        assertThat(clientConfigUsesDns(new MockEnvironment())).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2"})
    void springCloudClientConfig_failsToBindMalformedDnsValues(String value) {
        assertThatThrownBy(() -> clientConfigUsesDns(new MockEnvironment().withProperty(USE_DNS, value)))
                .isInstanceOf(BindException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka.client.use-dns-for-fetching-service-urls", "eureka.client.useDnsForFetchingServiceUrls"})
    void springCloudClientConfig_readsTheDnsFlagInEveryRelaxedSpelling(String property) {
        assertThat(clientConfigUsesDns(new MockEnvironment().withProperty(property, "true"))).isTrue();
    }

    // =========================================================================
    // Part 2: a context whose environment went through TestDatabaseIsolation, with values
    // added on top afterwards (highest precedence, as @DynamicPropertySource values are).
    // =========================================================================

    /**
     * "osEnvironment" replaces the real OS environment (lowest precedence, below the isolation
     * defaults, as real environment variables are); "later" is added on top of everything.
     */
    private static StandardEnvironment isolatedEnvironment(Map<String, Object> osEnvironment, PropertySource<?> later) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new HashMap<>(osEnvironment)));
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (later != null) {
            environment.getPropertySources().addFirst(later);
        }
        return environment;
    }

    private static GenericApplicationContext context(Map<String, Object> osEnvironment, PropertySource<?> later) {
        GenericApplicationContext context = new GenericApplicationContext();
        context.setEnvironment(isolatedEnvironment(osEnvironment, later));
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

    private static GenericApplicationContext context(PropertySource<?> later) {
        return context(Map.of(), later);
    }

    private static void assertRejected(PropertySource<?> later, String... messageParts) {
        assertRejected(Map.of(), later, messageParts);
    }

    private static void assertRejected(Map<String, Object> osEnvironment, PropertySource<?> later,
                                       String... messageParts) {
        Throwable cause;
        try (GenericApplicationContext context = context(osEnvironment, later)) {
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

    private static void assertLaterRejected(Map<String, Object> properties, String... messageParts) {
        assertRejected(later(properties), messageParts);
    }

    private static void assertRefreshes(Map<String, Object> properties) {
        assertRefreshes(Map.of(), later(properties));
    }

    private static void assertRefreshes(Map<String, Object> osEnvironment, PropertySource<?> later) {
        try (GenericApplicationContext context = context(osEnvironment, later)) {
            assertThatCode(context::refresh).doesNotThrowAnyException();
        }
        assertThat(PROBE_CREATED).isTrue();
    }

    /**
     * Checks an isolated environment whose isolation defaults lack one property directly with the
     * guard (in a real test context TestDatabaseIsolation always sets it).
     */
    private static Throwable checkWithoutIsolationDefault(String property) {
        StandardEnvironment environment = isolatedEnvironment(Map.of(), null);
        MapPropertySource defaults = (MapPropertySource) environment.getPropertySources().get("testDatabaseIsolation");
        Map<String, Object> remaining = new HashMap<>(defaults.getSource());
        assertThat(remaining.remove(property)).as(property + " is an isolation default").isNotNull();
        environment.getPropertySources().replace("testDatabaseIsolation",
                new MapPropertySource("testDatabaseIsolation", remaining));
        return catchThrowable(() -> TestIsolationGuard.check(environment));
    }

    // ---- the enabled flag, without the opt-in

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1"})
    void enabledWithoutOptIn_isRejected(String value) {
        assertLaterRejected(Map.of(EUREKA_ENABLED, value), EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"off", "no", "0", "", " false", "false ", "\tfalse"})
    void valuesThatBindAsFalseButStillStartTheClient_areRejected(String value) {
        assertLaterRejected(Map.of(EUREKA_ENABLED, value), EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes", "on", "1", "off", "0"})
    void enabledAsHighPrecedenceEnvironmentVariable_isRejected(String value) {
        assertRejected(laterEnvironmentVariables(Map.of("EUREKA_CLIENT_ENABLED", value)), EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2", "enabled"})
    void malformedEnabledValue_failsClosed(String value) {
        assertLaterRejected(Map.of(EUREKA_ENABLED, value), EUREKA_ENABLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2"})
    void malformedEnabledValue_failsClosedEvenWithTheOptIn(String value) {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true", EUREKA_ENABLED, value, DEFAULT_ZONE, LOOPBACK_REGISTRY),
                EUREKA_ENABLED);
    }

    @Test
    void missingEnabledFlag_isRejected_becauseTheClientStartsWhenItIsMissing() {
        assertThat(checkWithoutIsolationDefault(EUREKA_ENABLED))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(EUREKA_ENABLED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE"})
    void exactlyFalse_refreshes(String value) {
        assertRefreshes(Map.of(EUREKA_ENABLED, value));
    }

    // ---- registry zones, without the opt-in

    @ParameterizedTest
    @ValueSource(strings = {
            "eureka.client.service-url.defaultZone",
            "eureka.client.serviceUrl.defaultZone",
            "eureka.client.service-url.zone-b",
            "eureka.client.serviceUrl.zone-b"
    })
    void anyRegistryZoneChangedWithoutOptIn_isRejected(String property) {
        assertLaterRejected(Map.of(property, EXTERNAL_REGISTRY), SERVICE_URLS, EUREKA_OPT_IN);
    }

    @Test
    void loopbackExtraZoneWithoutOptIn_isRejected() {
        assertLaterRejected(Map.of(ZONE_B, LOOPBACK_REGISTRY), ZONE_B, EUREKA_OPT_IN);
    }

    @Test
    void extraRegistryZoneFromARealEnvironmentVariable_isRejected() {
        // Below the isolation defaults, yet it adds a zone they do not set; Spring Boot maps
        // environment variable names onto map keys only in the "systemEnvironment" source.
        assertRejected(Map.of("EUREKA_CLIENT_SERVICEURL_ZONEB", EXTERNAL_REGISTRY), null,
                SERVICE_URLS + ".", EUREKA_OPT_IN);
    }

    @Test
    void rejectionMessages_neverShowTheRegistryUrl() {
        try (GenericApplicationContext context = context(later(Map.of(ZONE_B, EXTERNAL_REGISTRY)))) {
            assertThat(NestedExceptionUtils.getMostSpecificCause(catchThrowable(context::refresh)))
                    .hasMessageNotContaining("discovery-server");
        }
    }

    // ---- with the opt-in

    @Test
    void optedInLoopbackRegistry_refreshes() {
        assertRefreshes(Map.of(EUREKA_OPT_IN, "true", EUREKA_ENABLED, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY));
    }

    @Test
    void optedInLoopbackRegistries_inRelaxedSpellingsAndExtraZones_refresh() {
        assertRefreshes(Map.of(EUREKA_OPT_IN, "true", EUREKA_ENABLED, "yes",
                "eureka.client.serviceUrl.defaultZone", LOOPBACK_REGISTRY,
                ZONE_B, "http://127.0.0.1:12346/eureka/"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/eureka/",
            "http://discovery-server:8761/eureka/",
            "http://localhost:8761/eureka/",
            "http://127.0.0.1/eureka/",
            "https://127.0.0.1:12345/eureka/"
    })
    void optedInButExternalRegistry_isRejected(String registry) {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true", "eureka.client.serviceUrl.defaultZone", registry),
                SERVICE_URLS);
    }

    @Test
    void optedInWithAnExtraExternalZone_isRejected() {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY, ZONE_B, EXTERNAL_REGISTRY),
                ZONE_B);
    }

    // ---- DNS-based registry lookup: never, with or without either opt-in

    @Test
    void isolationDefaults_setDnsLookupExplicitlyOff_withAndWithoutTheEurekaOptIn() {
        assertThat(isolatedEnvironment(Map.of(), null).getProperty(USE_DNS)).isEqualTo("false");
        assertThat(isolatedEnvironment(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY), null)
                .getProperty(USE_DNS)).isEqualTo("false");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "TRUE", "yes", "on", "1", " true"})
    void dnsLookup_isRejected(String value) {
        assertLaterRejected(Map.of(USE_DNS, value), USE_DNS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "on", "1"})
    void dnsLookup_isRejectedEvenWithTheEurekaOptInAndLoopbackRegistries(String value) {
        assertLaterRejected(Map.of(EUREKA_OPT_IN, "true", EUREKA_ENABLED, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY,
                USE_DNS, value), USE_DNS);
    }

    @Test
    void dnsLookup_isRejectedWithTheDownstreamOptIn() {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true", USE_DNS, "true"));
        DOWNSTREAM.forEach(property -> properties.put(property, LOOPBACK_SERVICE));

        assertLaterRejected(properties, USE_DNS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka.client.use-dns-for-fetching-service-urls", "eureka.client.useDnsForFetchingServiceUrls"})
    void dnsLookup_inEveryRelaxedSpelling_isRejected(String property) {
        PropertySource<?> later = later(Map.of(property, "true"));
        assertThat(clientConfigUsesDns(isolatedEnvironment(Map.of(), later))).as("Spring Cloud would use DNS").isTrue();

        assertRejected(later, USE_DNS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"EUREKA_CLIENT_USEDNSFORFETCHINGSERVICEURLS", "EUREKA_CLIENT_USE_DNS_FOR_FETCHING_SERVICE_URLS"})
    void dnsLookup_asHighPrecedenceEnvironmentVariable_isRejected(String variable) {
        PropertySource<?> later = new SystemEnvironmentPropertySource("test-systemEnvironment",
                new HashMap<>(Map.of(variable, "true")));
        assertThat(clientConfigUsesDns(isolatedEnvironment(Map.of(), later))).as("Spring Cloud would use DNS").isTrue();

        assertRejected(later, USE_DNS);
    }

    @Test
    void dnsLookupFromARealEnvironmentVariable_isOverriddenByTheIsolationDefault() {
        Map<String, Object> osEnvironment = Map.of("EUREKA_CLIENT_USEDNSFORFETCHINGSERVICEURLS", "true");
        assertThat(clientConfigUsesDns(isolatedEnvironment(osEnvironment, null))).isFalse();

        assertRefreshes(osEnvironment, null);
    }

    @ParameterizedTest
    @ValueSource(strings = {"yes-please", "2"})
    void malformedDnsValue_failsClosed(String value) {
        assertLaterRejected(Map.of(USE_DNS, value), USE_DNS);
    }

    @ParameterizedTest
    @ValueSource(strings = {"false", "FALSE", "off", "no", "0"})
    void dnsLookupBoundAsFalse_refreshes(String value) {
        assertRefreshes(Map.of(USE_DNS, value));
    }

    @Test
    void missingDnsFlag_isRejected_itMustBeExplicitlyFalse() {
        assertThat(checkWithoutIsolationDefault(USE_DNS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(USE_DNS);
    }

    // ---- the two opt-ins stay independent

    @Test
    void theDownstreamOptInDoesNotEnableEureka() {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true", EUREKA_ENABLED, "on"));
        DOWNSTREAM.forEach(property -> properties.put(property, LOOPBACK_SERVICE));

        assertLaterRejected(properties, EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    void theDownstreamOptInDoesNotOpenRegistryZones() {
        Map<String, Object> properties = new HashMap<>(Map.of(DOWNSTREAM_OPT_IN, "true", ZONE_B, LOOPBACK_REGISTRY));
        DOWNSTREAM.forEach(property -> properties.put(property, LOOPBACK_SERVICE));

        assertLaterRejected(properties, ZONE_B, EUREKA_OPT_IN);
    }

    @Test
    void theEurekaOptInDoesNotOpenDownstreamUrls() {
        Map<String, Object> properties = new HashMap<>(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY));
        DOWNSTREAM.forEach(property -> properties.put(property, LOOPBACK_SERVICE));

        assertLaterRejected(properties, DOWNSTREAM.get(0), DOWNSTREAM_OPT_IN);
    }

    // =========================================================================
    // Part 3: the real Spring test lifecycle. The fixtures are not tests (no @Test methods,
    // not named *Test); TestContextManager boots each one as the Spring test framework would,
    // @DynamicPropertySource included.
    // =========================================================================

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicEnabledYesFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_ENABLED, () -> "yes");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicRelaxedDefaultZoneFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add("eureka.client.serviceUrl.defaultZone", () -> EXTERNAL_REGISTRY);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicOptedInExtraZoneFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(DEFAULT_ZONE, () -> "http://127.0.0.1:45690/eureka/");
            registry.add(ZONE_B, () -> EXTERNAL_REGISTRY);
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicValidStubsFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "on");
            registry.add("eureka.client.serviceUrl.defaultZone", () -> "http://127.0.0.1:45690/eureka/");
            registry.add(ZONE_B, () -> "http://127.0.0.1:45691/eureka/");
            registry.add(DOWNSTREAM_OPT_IN, () -> "true");
            DOWNSTREAM.forEach(property -> registry.add(property, () -> "http://127.0.0.1:45692"));
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicEnabledOffFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_ENABLED, () -> "off");
        }
    }

    @SpringBootTest(classes = MinimalApplication.class)
    static class DynamicOptedInDnsLookupFixture {
        @DynamicPropertySource
        static void properties(DynamicPropertyRegistry registry) {
            registry.add(EUREKA_OPT_IN, () -> "true");
            registry.add(EUREKA_ENABLED, () -> "true");
            registry.add(DEFAULT_ZONE, () -> "http://127.0.0.1:45690/eureka/");
            registry.add("eureka.client.useDnsForFetchingServiceUrls", () -> "true");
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

    private static void assertFixtureRejected(Class<?> fixture, String... messageParts) {
        Throwable cause = fixtureFailure(fixture);

        assertThat(cause).as(fixture.getSimpleName()).isInstanceOf(IllegalStateException.class);
        for (String part : messageParts) {
            assertThat(cause).hasMessageContaining(part);
        }
        assertThat(PROBE_CREATED).as("no bean may be created for " + fixture.getSimpleName()).isFalse();
    }

    @Test
    void realLifecycle_dynamicEnabledYes_isRejected() {
        assertFixtureRejected(DynamicEnabledYesFixture.class, EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    void realLifecycle_dynamicRelaxedDefaultZone_isRejected() {
        assertFixtureRejected(DynamicRelaxedDefaultZoneFixture.class, SERVICE_URLS, EUREKA_OPT_IN);
    }

    @Test
    void realLifecycle_dynamicOptedInExtraExternalZone_isRejected() {
        assertFixtureRejected(DynamicOptedInExtraZoneFixture.class, ZONE_B);
    }

    @Test
    void realLifecycle_dynamicEnabledOff_isRejected() {
        assertFixtureRejected(DynamicEnabledOffFixture.class, EUREKA_ENABLED, EUREKA_OPT_IN);
    }

    @Test
    void realLifecycle_dynamicDnsLookup_isRejectedEvenWhenOptedIn() {
        assertFixtureRejected(DynamicOptedInDnsLookupFixture.class, USE_DNS);
    }

    @Test
    void realLifecycle_optedInLoopbackStubs_load() throws Exception {
        new TestContextManager(DynamicValidStubsFixture.class).prepareTestInstance(new DynamicValidStubsFixture());

        assertThat(PROBE_CREATED).isTrue();
    }
}
