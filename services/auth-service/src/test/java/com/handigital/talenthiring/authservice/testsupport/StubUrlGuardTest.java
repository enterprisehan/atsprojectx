package com.handigital.talenthiring.authservice.testsupport;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.mock.env.MockPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * TestDatabaseIsolation's stub-URL guards, run directly on an environment (no
 * Spring context, so a rejected URL fails before any request could be made).
 * Without an opt-in Eureka is forced off and pointed at the discard port, and
 * notification-service.base-url (this service's one downstream URL) is forced to
 * the discard port; with an opt-in, only an http://127.0.0.1:<port> URL
 * (LoopbackUrls) is accepted. NotificationUrlGuardTest covers values added later.
 */
class StubUrlGuardTest {

    private static final String EUREKA_ZONE = "eureka.client.service-url.defaultZone";
    private static final String DEAD_EUREKA_ZONE = "http://127.0.0.1:9/eureka/";
    private static final String NOTIFICATION_URL = "notification-service.base-url";
    private static final String DEAD_SERVICE_URL = "http://127.0.0.1:9";
    private static final String RELAY_ENABLED = "auth.notification-outbox.relay.enabled";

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

    // --------------------------------------------------- notification-service

    @ParameterizedTest
    @ValueSource(strings = {
            "http://notification-service:8089",
            "https://notification.example.com",
            "http://127.0.0.1:12345"
    })
    void withoutTheDownstreamOptIn_theNotificationUrlIsForcedToTheDiscardPort(String configured) {
        StandardEnvironment environment = process(new MockPropertySource().withProperty(NOTIFICATION_URL, configured));

        assertThat(environment.getProperty(NOTIFICATION_URL)).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void withoutAnyConfiguration_theNotificationUrlIsStillTheDiscardPort() {
        assertThat(process(new MockPropertySource()).getProperty(NOTIFICATION_URL)).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void aDownstreamOptInOtherThanTrue_isNoOptIn() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "yes")
                .withProperty(NOTIFICATION_URL, "http://notification-service:8089"));

        assertThat(environment.getProperty(NOTIFICATION_URL)).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void withTheDownstreamOptIn_aLoopbackStubUrlIsKept() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(NOTIFICATION_URL, "http://127.0.0.1:12345"));

        assertThat(environment.getProperty(NOTIFICATION_URL)).isEqualTo("http://127.0.0.1:12345");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/",
            "http://notification-service:8089",
            "http://localhost:8089",
            "http://127.0.0.1/",
            "http://127.0.0.1:12345/#fragment"
    })
    void withTheDownstreamOptIn_anyOtherUrlFailsBeforeStartup(String url) {
        MockPropertySource properties = new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(NOTIFICATION_URL, url);

        assertThatIllegalStateException().isThrownBy(() -> process(properties))
                .withMessageContaining(NOTIFICATION_URL)
                .withMessageNotContaining(url);
    }

    @Test
    void withTheDownstreamOptIn_aMissingUrlFails() {
        MockPropertySource properties = new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true");

        assertThatIllegalStateException().isThrownBy(() -> process(properties))
                .withMessageContaining(NOTIFICATION_URL);
    }

    @Test
    void theNotificationRelayIsAlwaysOff_withOrWithoutTheOptIn() {
        assertThat(process(new MockPropertySource().withProperty(RELAY_ENABLED, "true"))
                .getProperty(RELAY_ENABLED)).isEqualTo("false");
        assertThat(process(new MockPropertySource()
                .withProperty(RELAY_ENABLED, "true")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(NOTIFICATION_URL, "http://127.0.0.1:12345"))
                .getProperty(RELAY_ENABLED)).isEqualTo("false");
    }

    @Test
    void theOptInsAreIndependent() {
        // The Eureka stub does not open the notification URL ...
        StandardEnvironment eurekaOnly = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:12345/eureka/")
                .withProperty(NOTIFICATION_URL, "http://127.0.0.1:12345"));
        assertThat(eurekaOnly.getProperty(NOTIFICATION_URL)).isEqualTo(DEAD_SERVICE_URL);

        // ... and the downstream stub does not enable Eureka.
        StandardEnvironment downstreamOnly = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(NOTIFICATION_URL, "http://127.0.0.1:12345")
                .withProperty("eureka.client.enabled", "true"));
        assertThat(downstreamOnly.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(downstreamOnly.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);
    }
}
