package com.handigital.talenthiring.interviewservice.testsupport;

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
            "application-service.base-url", "candidate-service.base-url", "auth-service.base-url");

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
    void withoutTheDownstreamOptIn_everyDownstreamBaseUrlIsForcedToTheDiscardPort() {
        MockPropertySource properties = allDownstreamAt("http://example.com:1234");
        properties.withProperty("job-service.base-url", "http://example.com:5678");
        properties.withProperty("document-service.base-url", "http://example.com:9012");
        StandardEnvironment environment = process(properties);

        for (String property : DOWNSTREAM_PROPERTIES) {
            assertThat(environment.getProperty(property)).isEqualTo(DEAD_SERVICE_URL);
        }
        assertThat(environment.getProperty("job-service.base-url")).isEqualTo(DEAD_SERVICE_URL);
        assertThat(environment.getProperty("document-service.base-url")).isEqualTo(DEAD_SERVICE_URL);
    }

    @Test
    void aDownstreamOptInOtherThanTrue_isNoOptIn() {
        MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "yes");
        StandardEnvironment environment = process(properties);

        for (String property : DOWNSTREAM_PROPERTIES) {
            assertThat(environment.getProperty(property)).isEqualTo(DEAD_SERVICE_URL);
        }
    }

    @Test
    void withTheDownstreamOptIn_loopbackStubUrlsAreKept() {
        MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true");
        StandardEnvironment environment = process(properties);

        for (String property : DOWNSTREAM_PROPERTIES) {
            assertThat(environment.getProperty(property)).isEqualTo("http://127.0.0.1:12345");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:x@example.com/",
            "http://application-service:8084",
            "http://localhost:8084",
            "http://127.0.0.1/",
            "http://127.0.0.1:12345/#fragment"
    })
    void withTheDownstreamOptIn_anyOtherUrlFailsBeforeStartup(String badUrl) {
        for (String property : DOWNSTREAM_PROPERTIES) {
            MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                    .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                    .withProperty(property, badUrl);

            assertThatIllegalStateException().isThrownBy(() -> process(properties))
                    .withMessageContaining(property)
                    .withMessageNotContaining(badUrl);
        }
    }

    @Test
    void withTheDownstreamOptIn_aMissingUrlFails() {
        for (String property : DOWNSTREAM_PROPERTIES) {
            MockPropertySource properties = allDownstreamAt("http://127.0.0.1:12345")
                    .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true");
            // Remove one property to verify it fails when missing
            properties.getSource().remove(property);

            assertThatIllegalStateException().isThrownBy(() -> process(properties))
                    .withMessageContaining(property);
        }
    }

    @Test
    void theTwoOptInsAreIndependent() {
        StandardEnvironment environment = process(new MockPropertySource()
                .withProperty(TestDatabaseIsolation.EUREKA_STUB_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:1111/eureka/")
                .withProperty("application-service.base-url", "http://127.0.0.1:2222"));

        assertThat(environment.getProperty(EUREKA_ZONE)).isEqualTo("http://127.0.0.1:1111/eureka/");
        assertThat(environment.getProperty("application-service.base-url")).isEqualTo(DEAD_SERVICE_URL);

        MockPropertySource downstreamOnly = allDownstreamAt("http://127.0.0.1:2222")
                .withProperty(TestDatabaseIsolation.DOWNSTREAM_STUBS_PROPERTY, "true")
                .withProperty(EUREKA_ZONE, "http://127.0.0.1:1111/eureka/");
        environment = process(downstreamOnly);

        assertThat(environment.getProperty("application-service.base-url")).isEqualTo("http://127.0.0.1:2222");
        assertThat(environment.getProperty(EUREKA_ZONE)).isEqualTo(DEAD_EUREKA_ZONE);
    }
}
