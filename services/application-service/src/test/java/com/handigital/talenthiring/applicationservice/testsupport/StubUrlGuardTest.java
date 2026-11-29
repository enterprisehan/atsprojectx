package com.handigital.talenthiring.applicationservice.testsupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockPropertySource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * TestDatabaseIsolation's stub-URL guards, run directly on an environment (no
 * Spring context, so a rejected URL fails before any request could be made).
 * Without an opt-in every guarded property is forced to the discard port; with
 * one, only http://127.0.0.1:<port> URLs (LoopbackUrls) are accepted.
 */
class StubUrlGuardTest {

    private static final String EUREKA_ZONE = "eureka.client.service-url.defaultZone";
    private static final String DEAD_EUREKA_ZONE = "http://127.0.0.1:9/eureka/";
    private static final String DEAD_SERVICE_URL = "http://127.0.0.1:9";
    private static final List<String> DOWNSTREAM_PROPERTIES = List.of(
            "candidate-service.base-url", "job-service.base-url",
            "document-service.base-url", "auth-service.base-url",
            "notification-service.base-url");
    private static final String RELAY_ENABLED = "application.account-provisioning.relay.enabled";

    private static StandardEnvironment process(MockPropertySource properties) {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().addFirst(properties);
        new TestDatabaseIsolation().postProcessEnvironment(environment, new SpringApplication());
        return environment;
    }

    // ------------------------------------------------------------------ Eureka

    @Test
    void withoutTheEurekaOptIn_eurekaIsForcedOffAndPointsNowhere() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty("eureka.client.enabled", "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:x@example.com/eureka/"));

        assertThat(environment.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(environment.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);
    }

    @Test
    void anOptInOtherThanTrue_isNoOptIn() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "yes")
                .withProperty(EUREKA_ZONE, "http://discovery-server:8761/eureka/"));

        assertThat(environment.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(environment.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);
    }

    @Test
    void withTheEurekaOptIn_aLoopbackStubZoneIsKept() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:12345/eureka/"));

        assertThat(environment.getProperty(EUREKA_ZONE)).isEqualTo("http://127.0.0.1:12345/eureka/");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/eureka/",
            "http://discovery-server:8761/eureka/",
            "http://localhost:8761/eureka/",
            "http://127.0.0.1/eureka/",
            "http://127.0.0.1:12345/eureka/#fragment"
    })
    void withTheEurekaOptIn_anyOtherZoneFailsBeforeStartup(String zone) {
        MockPropertySource properties = new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, zone);

        assertThatIllegalStateException().isThrownBy(() -> process(properties))
                .withMessageContaining(EUREKA_ZONE)
                .withMessageNotContaining(zone);
    }

    @Test
    void withTheEurekaOptIn_aMissingZoneFails() {
        MockPropertySource properties = new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true");

        assertThatIllegalStateException().isThrownBy(() -> process(properties))
                .withMessageContaining(EUREKA_ZONE);
    }

    // ------------------------------------------------------------- downstream

    private static MockPropertySource allDownstreamAt(String url) {
        MockPropertySource properties = new MockPropertySource();
        DOWNSTREAM_PROPERTIES.forEach(property -> properties.withProperty(property, url));
        return properties;
    }

    @Test
    void withoutTheDownstreamOptIn_everyDownstreamUrlIsForcedToTheDiscardPort() {
        StandardEnvironment environment = process(allDownstreamAt("http://real-service.internal:8080"));

        DOWNSTREAM_PROPERTIES.forEach(property ->
                assertThat(environment.getProperty(property)).as(property).isEqualTo(DEAD_SERVICE_URL));
    }

    @Test
    void withoutTheDownstreamOptIn_evenLoopbackUrlsAreForcedToTheDiscardPort() {
        StandardEnvironment environment = process(allDownstreamAt("http://127.0.0.1:12345"));

        DOWNSTREAM_PROPERTIES.forEach(property ->
                assertThat(environment.getProperty(property)).as(property).isEqualTo(DEAD_SERVICE_URL));
    }

    @Test
    void withTheDownstreamOptIn_loopbackStubUrlsAreKept() {
        MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true");

        StandardEnvironment environment = process(properties);

        DOWNSTREAM_PROPERTIES.forEach(property ->
                assertThat(environment.getProperty(property)).as(property).isEqualTo("http://127.0.0.1:12345"));
    }

    @Test
    void withTheDownstreamOptIn_unconfiguredUrlsDefaultToTheDiscardPort() {
        MockPropertySource properties = new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty("candidate-service.base-url", "http://127.0.0.1:12345")
                .withProperty("auth-service.base-url", "http://127.0.0.1:12345");

        StandardEnvironment environment = process(properties);

        assertThat(environment.getProperty("candidate-service.base-url")).isEqualTo("http://127.0.0.1:12345");
        assertThat(environment.getProperty("auth-service.base-url")).isEqualTo("http://127.0.0.1:12345");
        assertThat(environment.getProperty("job-service.base-url")).isEqualTo(DEAD_SERVICE_URL);
        assertThat(environment.getProperty("document-service.base-url")).isEqualTo(DEAD_SERVICE_URL);
        assertThat(environment.getProperty("notification-service.base-url")).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void withTheDownstreamOptIn_configuredInvalidPropertyFails() {
        for (String rejected : DOWNSTREAM_PROPERTIES) {
            for (String badUrl : List.of("http://127.0.0.1:x@example.com/", "http://localhost:8084", "http://127.0.0.1/")) {
                MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                        .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                        .withProperty(rejected, badUrl);

                assertThatIllegalStateException().as(rejected + " = " + badUrl)
                        .isThrownBy(() -> process(properties))
                        .withMessageContaining(rejected);
            }
        }
    }

    @Test
    void theProvisioningRelayIsAlwaysOff_withOrWithoutTheOptIn() {
        assertThat(process(new MockPropertySource().withProperty(RELAY_ENABLED, "true"))
                .getProperty(RELAY_ENABLED)).isEqualTo("false");
        assertThat(process(new MockPropertySource()
                .withProperty(RELAY_ENABLED, "true")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty("candidate-service.base-url", "http://127.0.0.1:12345"))
                .getProperty(RELAY_ENABLED)).isEqualTo("false");
    }

    @Test
    void theOptInsAreIndependent() {
        // Downstream stubs do not enable Eureka ...
        StandardEnvironment downstreamOnly = process(allDownstreamAt("http://127.0.0.1:12345")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty("eureka.client.enabled", "true"));
        assertThat(downstreamOnly.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(downstreamOnly.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);

        // ... and the Eureka stub does not open the downstream URLs.
        StandardEnvironment eurekaOnly = process(allDownstreamAt("http://127.0.0.1:12345")
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:12345/eureka/"));
        DOWNSTREAM_PROPERTIES.forEach(property ->
                assertThat(eurekaOnly.getProperty(property)).as(property).isEqualTo(DEAD_SERVICE_URL));
    }
}
