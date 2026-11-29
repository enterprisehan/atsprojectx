package com.handigital.talenthiring.notificationservice.testsupport;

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
 * Without the opt-in Eureka is forced off and pointed at the discard port; with
 * it, only an http://127.0.0.1:<port> zone (LoopbackUrls) is accepted.
 * Similarly, downstream auth-service.base-url is forced to http://127.0.0.1:9
 * unless opted in with test-support.downstream-stubs=true.
 */
class StubUrlGuardTest {

    private static final String EUREKA_ZONE = "eureka.client.service-url.defaultZone";
    private static final String DEAD_EUREKA_ZONE = "http://127.0.0.1:9/eureka/";
    private static final String DEAD_SERVICE_URL = "http://127.0.0.1:9";
    private static final String AUTH_BASE_URL = TestDatabaseIsolation.AUTH_SERVICE_BASE_URL;
    private static final String SCHEDULER_ENABLED = "notification.dispatch.scheduler.enabled";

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

    // -------------------------------------------------------------- Downstream

    @Test
    void downstreamAuthServiceUrl_isAlwaysForcedToDiscardPortWithoutOptIn() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(AUTH_BASE_URL, "http://evil.internal:8080"));

        assertThat(environment.getProperty(AUTH_BASE_URL)).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void withTheDownstreamOptIn_validLoopbackUrlIsRetained() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(AUTH_BASE_URL, "http://127.0.0.1:10001"));

        assertThat(environment.getProperty(AUTH_BASE_URL)).isEqualTo("http://127.0.0.1:10001");
    }

    @Test
    void withTheDownstreamOptIn_unconfiguredUrlDefaultsToDiscardPort() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true"));

        assertThat(environment.getProperty(AUTH_BASE_URL)).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void withTheDownstreamOptIn_configuredInvalidPropertyFails() {
        for (String badUrl : List.of("http://127.0.0.1:x@example.com/", "http://localhost:8081", "http://127.0.0.1/")) {
            MockPropertySource properties = new MockPropertySource()
                    .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                    .withProperty(AUTH_BASE_URL, badUrl);

            assertThatIllegalStateException().as(badUrl)
                    .isThrownBy(() -> process(properties))
                    .withMessageContaining(AUTH_BASE_URL);
        }
    }

    // --------------------------------------------------------------- Scheduler

    @Test
    void theDispatchSchedulerIsAlwaysOff_withOrWithoutTheOptIn() {
        assertThat(process(new MockPropertySource().withProperty(SCHEDULER_ENABLED, "true"))
                .getProperty(SCHEDULER_ENABLED)).isEqualTo("false");
        assertThat(process(new MockPropertySource()
                .withProperty(SCHEDULER_ENABLED, "true")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(AUTH_BASE_URL, "http://127.0.0.1:12345"))
                .getProperty(SCHEDULER_ENABLED)).isEqualTo("false");
    }

    // ------------------------------------------------------------- Independence

    @Test
    void theOptInsAreIndependent() {
        // Downstream stub opt-in does not enable Eureka ...
        StandardEnvironment downstreamOnly = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(AUTH_BASE_URL, "http://127.0.0.1:12345")
                .withProperty("eureka.client.enabled", "true"));
        assertThat(downstreamOnly.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(downstreamOnly.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);

        // ... and Eureka stub opt-in does not open downstream URLs.
        StandardEnvironment eurekaOnly = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:12345/eureka/")
                .withProperty(AUTH_BASE_URL, "http://127.0.0.1:12345"));
        assertThat(eurekaOnly.getProperty(AUTH_BASE_URL)).isEqualTo(DEAD_SERVICE_URL);
    }
}
