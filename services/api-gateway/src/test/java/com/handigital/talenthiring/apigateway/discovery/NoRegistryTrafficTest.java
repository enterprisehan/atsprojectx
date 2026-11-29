package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.ApiGatewayApplication;
import com.handigital.talenthiring.apigateway.support.RegistrySentinel;
import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * With discovery disabled (the shipped defaults) the gateway sends nothing to a
 * registry it can reach, and an unsupported discovery configuration is refused
 * before the Eureka client could send anything. The Eureka stub opt-in is set
 * here, so the test isolation does NOT force {@code eureka.client.enabled=false}: the value comes
 * from application.yaml, as in a native run, and the registry zone is a
 * reachable, recording 127.0.0.1 sentinel.
 */
@SpringBootTest(properties = TestIsolation.EUREKA_STUB_PROPERTY + "=true")
@ExtendWith(OutputCaptureExtension.class)
class NoRegistryTrafficTest {

    private static final RegistrySentinel REGISTRY = RegistrySentinel.start();

    @DynamicPropertySource
    static void registry(DynamicPropertyRegistry registry) {
        registry.add("eureka.client.service-url.defaultZone", REGISTRY::zoneUrl);
    }

    @Autowired
    ApplicationContext context;

    @Test
    void withTheShippedDefaultsTheRegistryIsNeverContacted() throws InterruptedException {
        assertThat(context.getEnvironment().getProperty("eureka.client.enabled")).isEqualTo("false");
        assertThat(context.getBeansOfType(EurekaClient.class)).isEmpty();

        // An enabled Eureka client fetches the registry while the context starts, and every
        // 30 s after; this margin covers anything started asynchronously.
        Thread.sleep(1_500);
        assertThat(REGISTRY.requests()).isEmpty();
    }

    /**
     * A full gateway start with a configuration the gateway does not support
     * fails before any bean exists, so the Eureka client never sends a request.
     * Each case is a list of extra arguments, then the fragment the message
     * names. The registry credentials are blanked first, so EUREKA_REGISTRY_* in
     * the shell cannot interfere.
     */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "--eureka.client.enabled=true | EUREKA_REGISTRY_USERNAME must be set",
            "--eureka.client.enabled=true | EUREKA_REGISTRY_PASSWORD must be set",
            "--eureka.client.enabled=true --eureka-registry.username=a:b --eureka-registry.password=pw-x"
                    + " | EUREKA_REGISTRY_USERNAME must not contain ':'",
            "--eureka.client.enabled=on --eureka-registry.username=reader --eureka-registry.password=pw-x"
                    + " | eureka.client.enabled must be exactly true or false",
            "--eureka.client.enabled=off | eureka.client.enabled must be exactly true or false",
            "--eureka.client.register-with-eureka=true | eureka.client.register-with-eureka",
            "--gateway.discovery.enabled=true | gateway.discovery.enabled"
    })
    void anUnsupportedDiscoveryModeFailsBeforeAnyRegistryRequest(String settings, String expected) {
        RegistrySentinel registry = RegistrySentinel.start();

        Throwable cause = NestedExceptionUtils.getMostSpecificCause(start(registry, settings.trim().split(" +")));

        assertThat(cause).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Unsupported gateway discovery configuration")
                .hasMessageContaining(expected)
                .hasMessageNotContaining(String.valueOf(registry.port()));
        assertThat(registry.requests()).isEmpty();
    }

    @Test
    void missingUsernameNeverShowsThePassword(CapturedOutput output) {
        RegistrySentinel registry = RegistrySentinel.start();
        String password = "pw-" + UUID.randomUUID();

        Throwable cause = NestedExceptionUtils.getMostSpecificCause(
                start(registry, "--eureka.client.enabled=true", "--eureka-registry.password=" + password));

        assertThat(cause).hasMessageContaining("EUREKA_REGISTRY_USERNAME must be set").hasMessageNotContaining(password);
        assertThat(output.getAll()).doesNotContain(password);
        assertThat(registry.requests()).isEmpty();
    }

    private static Throwable start(RegistrySentinel registry, String... settings) {
        List<String> arguments = new ArrayList<>(List.of("--server.port=0", "--management.server.port=0",
                "--" + TestIsolation.EUREKA_STUB_PROPERTY + "=true",
                "--eureka.client.service-url.defaultZone=" + registry.zoneUrl(),
                "--eureka-registry.username=", "--eureka-registry.password="));
        // A loopback allowlist, so a discovery case reaches the gateway's own check (the test
        // isolation guard refuses application.yaml's Compose hosts first). Unused otherwise.
        int port = 45800;
        for (String route : DiscoveryRoutingProperties.JAVA_ROUTES) {
            arguments.add("--gateway.discovery.routes." + route + ".instances=127.0.0.1:" + port++);
        }
        arguments.addAll(List.of(settings));
        return catchThrowable(() -> new SpringApplicationBuilder(ApiGatewayApplication.class)
                .run(arguments.toArray(String[]::new))
                .close());
    }
}
