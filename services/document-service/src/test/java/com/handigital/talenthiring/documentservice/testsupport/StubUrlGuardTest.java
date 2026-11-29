package com.handigital.talenthiring.documentservice.testsupport;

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
 * Without the opt-in Eureka is forced off and pointed at the discard port; with
 * it, only an http://127.0.0.1:<port> zone (LoopbackUrls) is accepted. This
 * service has no downstream-stub opt-in.
 */
class StubUrlGuardTest {

    private static final String EUREKA_ZONE = "eureka.client.service-url.defaultZone";
    private static final String DEAD_EUREKA_ZONE = "http://127.0.0.1:9/eureka/";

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

    // ------------------------------------------------------------- Independence

    @Test
    void theOptInsAreIndependent() {
        // Downstream stub opt-in does not enable Eureka ...
        StandardEnvironment downstreamOnly = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty("eureka.client.enabled", "true"));
        assertThat(downstreamOnly.getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(downstreamOnly.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);
    }
}
