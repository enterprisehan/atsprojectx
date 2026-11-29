package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Discovery routing on, registry unreachable from the start (127.0.0.1:9
 * refuses connections): the gateway still starts and stays healthy, every Java
 * route answers the fixed JSON 502 (it never falls back to a static URL, which
 * would bypass the allowlist), and the legacy route still works.
 */
@TestPropertySource(properties = {
        TestIsolation.EUREKA_STUB_PROPERTY + "=true",
        "eureka.client.enabled=true",
        "gateway.discovery.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:9/eureka/",
        "eureka-registry.username=test-registry-reader"
})
@DirtiesContext
class DiscoveryRegistryUnreachableTest extends GatewayIntegrationTest {

    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static ApplicationContext appContext;

    @DynamicPropertySource
    static void discovery(DynamicPropertyRegistry registry) {
        registry.add("eureka-registry.password", () -> PASSWORD);
        Map.of("auth", AUTH, "job", JOB, "candidate", CANDIDATE, "application", APPLICATION,
                "document", DOCUMENT, "interview", INTERVIEW, "offer", OFFER,
                "audit", AUDIT).forEach((route, upstream) ->
                registry.add("gateway.discovery.routes." + route + ".instances", () -> "127.0.0.1:" + upstream.port()));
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
                appContext.getBean("eurekaClient", EurekaClient.class).shutdown();
            }
        } catch (Exception ignored) {
            // The context may already be closed.
        } finally {
            appContext = null;
        }
    }

    @Test
    void javaRoutesAnswer502WithoutAStaticFallbackAndLegacyStillWorks() {
        for (String path : new String[] {"/api/v1/auth/me", "/api/v1/jobs", "/api/v1/candidates/1",
                "/api/v1/applications/1", "/api/v1/documents/1", "/api/v1/interviews", "/api/v1/offers/my-offers",
                "/api/v1/audit"}) {
            HttpResponse<String> response = send("GET", path);
            assertThat(response.statusCode()).as(path).isEqualTo(502);
            assertThat(json(response).get("error").asString()).isEqualTo("UPSTREAM_UNAVAILABLE");
        }
        // The static URLs point at the very same stubs here: none of them was used.
        assertThat(upstreamsHit()).isEmpty();

        assertThat(send("GET", "/api/v1/careers/jobs").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("legacy");

        HttpResponse<String> health = sendTo(managementPort, "GET", "/actuator/health", Map.of(), null);
        assertThat(health.statusCode()).isEqualTo(200);
    }
}
