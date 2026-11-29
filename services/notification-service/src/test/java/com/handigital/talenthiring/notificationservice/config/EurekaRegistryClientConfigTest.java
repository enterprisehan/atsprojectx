package com.handigital.talenthiring.notificationservice.config;

import com.handigital.talenthiring.notificationservice.config.EurekaRegistryClientConfig.RegistryCredentials;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.configuration.TlsProperties;
import org.springframework.cloud.netflix.eureka.TimeoutProperties;
import org.springframework.cloud.netflix.eureka.http.DefaultEurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.EurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.RestClientDiscoveryClientOptionalArgs;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Startup rules of the Eureka client's credentials: required (no defaults) only
 * when Eureka is enabled, never echoed in a failure, never in toString().
 */
class EurekaRegistryClientConfigTest {

    /** Random per run; never a fixed literal in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(EurekaRegistryClientConfig.class)
            .withBean(EurekaClientHttpRequestFactorySupplier.class,
                    () -> new DefaultEurekaClientHttpRequestFactorySupplier(new TimeoutProperties(), Set.of()))
            .withBean(TlsProperties.class, TlsProperties::new);

    @Test
    void disabledByDefault_needsNoCredentials() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(RestClientDiscoveryClientOptionalArgs.class);
        });
    }

    @Test
    void enabledWithoutCredentials_failsStartupNamingWhatToSet() {
        runner.withPropertyValues("eureka.client.enabled=true").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).rootCause()
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining("there are no defaults")
                    .hasMessageContaining("EUREKA_REGISTRY_USERNAME must be set")
                    .hasMessageContaining("EUREKA_REGISTRY_PASSWORD must be set");
        });
    }

    @Test
    void enabledWithPasswordButNoUsername_failsWithoutEchoingThePassword() {
        runner.withPropertyValues("eureka.client.enabled=true", "eureka-registry.password=" + PASSWORD)
                .run(context -> {
                    assertThat(context).hasFailed();
                    assertThat(context.getStartupFailure()).rootCause()
                            .hasMessageContaining("EUREKA_REGISTRY_USERNAME must be set")
                            .hasMessageNotContaining("EUREKA_REGISTRY_PASSWORD must be set")
                            .hasMessageNotContaining(PASSWORD);
                });
    }

    @Test
    void enabledWithCredentials_replacesTheDefaultTransportArgs() {
        runner.withPropertyValues("eureka.client.enabled=true",
                        "eureka-registry.username=registry-client", "eureka-registry.password=" + PASSWORD)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RestClientDiscoveryClientOptionalArgs.class);
                });
    }

    @Test
    void usernameWithColonIsRejected() {
        assertThatIllegalStateException()
                .isThrownBy(() -> new RegistryCredentials("registry:client", PASSWORD).validate())
                .withMessageContaining("EUREKA_REGISTRY_USERNAME must not contain ':'")
                .withMessageNotContaining(PASSWORD);
    }

    @Test
    void validCredentialsPass() {
        assertThatCode(() -> new RegistryCredentials("registry-client", PASSWORD).validate())
                .doesNotThrowAnyException();
    }

    @Test
    void toStringRedactsThePassword() {
        assertThat(new RegistryCredentials("registry-client", PASSWORD).toString())
                .contains("registry-client", "<redacted>")
                .doesNotContain(PASSWORD);
    }
}
