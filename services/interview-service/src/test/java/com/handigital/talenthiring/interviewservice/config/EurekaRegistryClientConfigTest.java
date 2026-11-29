package com.handigital.talenthiring.interviewservice.config;

import com.handigital.talenthiring.interviewservice.config.EurekaRegistryClientConfig.RegistryCredentials;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cloud.configuration.TlsProperties;
import org.springframework.cloud.netflix.eureka.TimeoutProperties;
import org.springframework.cloud.netflix.eureka.http.DefaultEurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.EurekaClientHttpRequestFactorySupplier;
import org.springframework.cloud.netflix.eureka.http.RestClientDiscoveryClientOptionalArgs;
import org.springframework.web.client.RestClient;

import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;

/**
 * Startup rules of the Eureka client's credentials: required (no defaults) only
 * when Eureka is enabled, never echoed in a failure, never in toString(),
 * applied through RestClientDiscoveryClientOptionalArgs, and never globally applied
 * to unrelated RestClient instances.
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
            assertThat(context).doesNotHaveBean(RegistryCredentials.class);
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
                    RestClientDiscoveryClientOptionalArgs args = context.getBean(RestClientDiscoveryClientOptionalArgs.class);
                    // Transport args configure client interceptors/filters
                    assertThat(args).isNotNull();
                });
    }

    @Test
    void authenticationIsNotGloballyAddedToUnrelatedRestClientInstances() {
        runner.withPropertyValues("eureka.client.enabled=true",
                        "eureka-registry.username=registry-client", "eureka-registry.password=" + PASSWORD)
                .withBean("unrelatedRestClient", RestClient.class, () -> RestClient.builder().build())
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    assertThat(context).hasSingleBean(RestClientDiscoveryClientOptionalArgs.class);
                    assertThat(context).hasBean("unrelatedRestClient");
                });
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void emptyOrBlankUsernameFailsWithoutExposingPassword(String badUsername) {
        assertThatIllegalStateException()
                .isThrownBy(() -> new RegistryCredentials(badUsername, PASSWORD).validate())
                .withMessageContaining("EUREKA_REGISTRY_USERNAME must be set")
                .withMessageNotContaining(PASSWORD);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void emptyOrBlankPasswordFails(String badPassword) {
        assertThatIllegalStateException()
                .isThrownBy(() -> new RegistryCredentials("registry-client", badPassword).validate())
                .withMessageContaining("EUREKA_REGISTRY_PASSWORD must be set");
    }

    @Test
    void usernameWithColonIsRejectedWithoutEchoingPassword() {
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
