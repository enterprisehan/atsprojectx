package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream;
import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpResponse;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Eureka client on, registry unreachable (127.0.0.1:9 refuses connections),
 * discovery routing off: the gateway still starts, stays healthy and serves
 * every route from its static upstreams. The registry is no startup or runtime
 * dependency, and the Eureka client's error log, which prints its endpoint URL,
 * shows no credentials, because they are a header and never part of that URL.
 * (With the Eureka client off, every other gateway test runs against an
 * unreachable registry URL.)
 */
@TestPropertySource(properties = {
        TestIsolation.EUREKA_STUB_PROPERTY + "=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:9/eureka/",
        "eureka-registry.username=test-registry-reader"
})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class RegistryUnreachableTest extends GatewayIntegrationTest {

    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static ApplicationContext appContext;

    @DynamicPropertySource
    static void credentials(DynamicPropertyRegistry registry) {
        registry.add("eureka-registry.password", () -> PASSWORD);
    }

    @Value("${local.management.port}")
    int managementPort;

    @Autowired
    void remember(ApplicationContext context) {
        appContext = context;
    }

    @AfterAll
    static void stopClient() {
        try {
            if (appContext != null) {
                appContext.getBean(EurekaClient.class).shutdown();
            }
        } catch (Exception ignored) {
            // The context may already be closed.
        } finally {
            appContext = null;
        }
    }

    @Test
    void startsHealthyAndServesStaticRoutes(CapturedOutput output) {
        // The Eureka client is running (a refresh-scoped proxy and its target, one instance).
        assertThat(appContext.getBean("eurekaClient", EurekaClient.class)).isNotNull();

        HttpResponse<String> health = sendTo(managementPort, "GET", "/actuator/health", Map.of(), null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(json(health).get("status").asString()).isEqualTo("UP");

        HttpResponse<String> response = send("GET", "/api/v1/interviews");
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("interview");
        StubUpstream.RecordedRequest received = INTERVIEW.onlyRequest();
        assertThat(received.header("Host")).isEqualTo("localhost:" + gatewayPort);

        String token = Base64.getEncoder().encodeToString(
                ("test-registry-reader:" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        // The client did fail against the registry and logged its endpoint URL: the
        // place credentials in the URL would have leaked.
        assertThat(output.getAll()).contains("127.0.0.1:9/eureka/");
        assertThat(output.getAll()).doesNotContain(PASSWORD).doesNotContain(token);
    }
}
