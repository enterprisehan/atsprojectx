package com.handigital.talenthiring.apigateway.support;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Proves that {@link TestIsolation} and {@link TestIsolationGuard} together keep
 * every gateway test context off real registries and real services, whatever
 * the OS environment says and whatever a test adds afterwards.
 */
class TestIsolationGuardTest {

    private static final String EUREKA_OPT_IN = TestIsolation.EUREKA_STUB_PROPERTY;
    private static final String DOWNSTREAM_OPT_IN = TestIsolation.DOWNSTREAM_STUBS_PROPERTY;
    private static final String DEFAULT_ZONE = "eureka.client.service-url.defaultZone";
    private static final String LOOPBACK_REGISTRY = "http://127.0.0.1:45690/eureka/";
    private static final String LOOPBACK_STUB = "http://127.0.0.1:45691";

    /**
     * "osEnvironment" replaces the real OS environment (lowest precedence, as real
     * environment variables are); "later" is added on top after isolation, as
     * {@code @DynamicPropertySource} values are.
     */
    private static StandardEnvironment isolated(Map<String, Object> osEnvironment, Map<String, Object> later) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                        new HashMap<>(osEnvironment)));
        new TestIsolation().postProcessEnvironment(environment, new SpringApplication());
        if (!later.isEmpty()) {
            PropertySource<?> added = new MapPropertySource("added-after-isolation", new HashMap<>(later));
            environment.getPropertySources().addFirst(added);
        }
        return environment;
    }

    private static void assertAccepted(Map<String, Object> later) {
        assertThatCode(() -> TestIsolationGuard.check(isolated(Map.of(), later))).doesNotThrowAnyException();
    }

    private static void assertRejected(Map<String, Object> later, String... messageParts) {
        var thrown = assertThatThrownBy(() -> TestIsolationGuard.check(isolated(Map.of(), later)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("example.com")
                .hasMessageNotContaining("discovery-server");
        for (String part : messageParts) {
            thrown.hasMessageContaining(part);
        }
    }

    private static Map<String, Object> allUpstreams(String url) {
        Map<String, Object> properties = new HashMap<>();
        TestIsolation.UPSTREAMS.forEach(name -> properties.put(TestIsolation.SERVICES_PREFIX + name, url));
        return properties;
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... keysAndValues) {
        Map<String, Object> properties = new HashMap<>(base);
        for (int i = 0; i < keysAndValues.length; i += 2) {
            properties.put((String) keysAndValues[i], keysAndValues[i + 1]);
        }
        return properties;
    }

    // ---- the isolation defaults

    @Test
    void isolationDefaults_pointEverythingAtTheDiscardPort() {
        StandardEnvironment environment = isolated(Map.of(), Map.of());

        assertThat(environment.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(environment.getProperty(DEFAULT_ZONE)).isEqualTo(TestIsolation.UNREACHABLE_EUREKA_URL);
        assertThat(environment.getProperty("eureka.client.use-dns-for-fetching-service-urls")).isEqualTo("false");
        assertThat(environment.getProperty("gateway.discovery.enabled")).isEqualTo("false");
        TestIsolation.UPSTREAMS.forEach(name -> assertThat(environment.getProperty(TestIsolation.SERVICES_PREFIX + name))
                .isEqualTo(TestIsolation.UNREACHABLE_SERVICE_URL));
        assertThatCode(() -> TestIsolationGuard.check(environment)).doesNotThrowAnyException();
    }

    @Test
    void realEnvironmentVariables_areOverriddenByTheIsolationDefaults() {
        Map<String, Object> osEnvironment = Map.of(
                "AUTH_SERVICE_URL", "http://localhost:8081",
                "GATEWAY_SERVICES_CANDIDATE", "http://candidate-service:8083",
                "EUREKA_CLIENT_ENABLED", "true",
                "EUREKA_CLIENT_SERVICEURL_DEFAULTZONE", "http://discovery-server:8761/eureka/",
                "GATEWAY_DISCOVERY_ENABLED", "true");
        StandardEnvironment environment = isolated(osEnvironment, Map.of());

        assertThat(environment.getProperty("gateway.services.candidate")).isEqualTo(TestIsolation.UNREACHABLE_SERVICE_URL);
        assertThat(environment.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThatCode(() -> TestIsolationGuard.check(environment)).doesNotThrowAnyException();
    }

    // ---- Eureka without the opt-in

    @ParameterizedTest
    @ValueSource(strings = {"true", "yes", "on", "1", "off", "no", "0", "", " false"})
    void eurekaClientEnabledLater_isRejected(String value) {
        assertRejected(Map.of("eureka.client.enabled", value), "eureka.client.enabled", EUREKA_OPT_IN);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka.client.service-url.defaultZone", "eureka.client.serviceUrl.defaultZone",
            "eureka.client.service-url.zone-b"})
    void registryZoneChangedLater_isRejected(String property) {
        assertRejected(Map.of(property, "http://discovery-server:8761/eureka/"), "eureka.client.service-url",
                EUREKA_OPT_IN);
    }

    @Test
    void discoveryRoutingWithoutARegistryStub_isRejected() {
        assertRejected(Map.of("gateway.discovery.enabled", "true"), "gateway.discovery.enabled", EUREKA_OPT_IN);
    }

    // ---- Eureka with the opt-in

    @Test
    void optedInLoopbackRegistry_isAccepted() {
        assertAccepted(Map.of(EUREKA_OPT_IN, "true", "eureka.client.enabled", "true", DEFAULT_ZONE, LOOPBACK_REGISTRY));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://discovery-server:8761/eureka/",
            "http://localhost:45690/eureka/",
            "http://127.0.0.1:x@example.com/eureka/",
            "https://127.0.0.1:45690/eureka/",
            "http://127.0.0.1/eureka/"
    })
    void optedInButNotALoopbackStub_isRejected(String registry) {
        assertRejected(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, registry), "eureka.client.service-url.defaultZone");
    }

    @Test
    void optedInWithAnExtraExternalZone_isRejected() {
        assertRejected(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY,
                "eureka.client.service-url.zone-b", "http://discovery-server:8761/eureka/"), "zone-b");
    }

    @ParameterizedTest
    @ValueSource(strings = {"eureka.client.use-dns-for-fetching-service-urls", "eureka.client.useDnsForFetchingServiceUrls"})
    void dnsRegistryLookup_isRejectedEvenWhenOptedIn(String property) {
        assertRejected(Map.of(EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY, property, "true"),
                "eureka.client.use-dns-for-fetching-service-urls");
    }

    // ---- upstreams

    @Test
    void upstreamChangedWithoutOptIn_isRejected() {
        assertRejected(Map.of("gateway.services.candidate", LOOPBACK_STUB), "gateway.services.candidate",
                DOWNSTREAM_OPT_IN);
    }

    @Test
    void optedInLoopbackStubs_areAccepted() {
        assertAccepted(with(allUpstreams(LOOPBACK_STUB), DOWNSTREAM_OPT_IN, "true"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://localhost:45691",
            "http://candidate-service:8083",
            "http://127.0.0.1:x@example.com",
            "https://127.0.0.1:45691",
            "http://127.0.0.1"
    })
    void optedInButNotALoopbackStub_upstreamIsRejected(String url) {
        assertRejected(with(allUpstreams(LOOPBACK_STUB), DOWNSTREAM_OPT_IN, "true", "gateway.services.job", url),
                "gateway.services.job");
    }

    @ParameterizedTest
    @ValueSource(ints = {8000, 8081, 8083, 8087, 8761, 18761})
    void optedInLoopbackOnALocalStackPort_isRejected(int port) {
        assertRejected(with(allUpstreams(LOOPBACK_STUB), DOWNSTREAM_OPT_IN, "true",
                "gateway.services.auth", "http://127.0.0.1:" + port), "gateway.services.auth", "port");
    }

    // ---- the two opt-ins stay independent

    @Test
    void theDownstreamOptInDoesNotEnableEureka() {
        assertRejected(with(allUpstreams(LOOPBACK_STUB), DOWNSTREAM_OPT_IN, "true", "eureka.client.enabled", "true"),
                "eureka.client.enabled");
    }

    // ---- the discovery allowlist (decides where requests go once discovery routing is on)

    private static Map<String, Object> discoveryOn(String candidateInstances) {
        return with(Map.of(), EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY,
                "gateway.discovery.enabled", "true",
                "gateway.discovery.routes.candidate.service-id", "candidate-service",
                "gateway.discovery.routes.candidate.instances", candidateInstances);
    }

    @Test
    void discoveryWithALoopbackStubAllowlist_isAccepted() {
        assertAccepted(discoveryOn("127.0.0.1:45700,127.0.0.1:45701"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"candidate-service:8083", "localhost:45700", "127.0.0.1:45700,example.com:45701",
            "10.213.80.20:45700"})
    void discoveryAllowlistingARealHost_isRejected(String instances) {
        assertRejected(discoveryOn(instances), "gateway.discovery.routes.candidate.instances");
    }

    @ParameterizedTest
    @ValueSource(ints = {8081, 8083, 8087, 8000, 8761})
    void discoveryAllowlistingALocalStackPort_isRejected(int port) {
        assertRejected(discoveryOn("127.0.0.1:" + port), "gateway.discovery.routes.candidate.instances", "port");
    }

    @Test
    void theShippedComposeAllowlistNeverReachesATestContext() {
        // application.yaml's allowlist names candidate-service:8083 etc.; bound as given here.
        assertRejected(with(discoveryOn("127.0.0.1:45700"),
                "gateway.discovery.routes.job.service-id", "job-service",
                "gateway.discovery.routes.job.instances", "job-service:8082"), "gateway.discovery.routes.job.instances");
    }

    @Test
    void theEurekaOptInDoesNotOpenUpstreams() {
        assertRejected(with(allUpstreams(LOOPBACK_STUB), EUREKA_OPT_IN, "true", DEFAULT_ZONE, LOOPBACK_REGISTRY),
                DOWNSTREAM_OPT_IN);
    }
}
