package com.handigital.talenthiring.apigateway.discovery;

import com.handigital.talenthiring.apigateway.support.EurekaStub;
import com.handigital.talenthiring.apigateway.support.GatewayIntegrationTest;
import com.handigital.talenthiring.apigateway.support.StubUpstream;
import com.handigital.talenthiring.apigateway.support.TestIsolation;
import com.netflix.discovery.EurekaClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.cloud.netflix.eureka.EurekaClientConfigBean;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The gateway's real Eureka client, enabled as it will be in Docker, against
 * {@link EurekaStub}: it reads the registry with the registry-reader account
 * as a Basic header, never registers or writes, keeps the registry URL
 * credential-free, never logs the password, never passes the header on to a
 * routed service, and changes no route (gateway.discovery.enabled stays false):
 * every request still goes to its static upstream with the browser's Host.
 */
@TestPropertySource(properties = {
        TestIsolation.EUREKA_STUB_PROPERTY + "=true",
        "eureka.client.enabled=true",
        "eureka.client.registry-fetch-interval-seconds=1",
        "eureka-registry.username=" + RegistryReaderClientIntegrationTest.USERNAME
})
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class RegistryReaderClientIntegrationTest extends GatewayIntegrationTest {

    static final String USERNAME = "test-registry-reader";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final EurekaStub REGISTRY = EurekaStub.start(USERNAME, PASSWORD);
    private static ApplicationContext appContext;

    @DynamicPropertySource
    static void registry(DynamicPropertyRegistry registry) {
        registry.add("eureka.client.service-url.defaultZone", REGISTRY::zoneUrl);
        registry.add("eureka-registry.password", () -> PASSWORD);
    }

    @Autowired
    ApplicationContext context;

    @Value("${local.management.port}")
    int managementPort;

    @Autowired
    void remember(ApplicationContext context) {
        appContext = context;
    }

    @AfterEach
    void acceptCredentialsAgain() {
        REGISTRY.rejectAll(false);
    }

    @AfterAll
    static void stopRegistry() {
        try {
            if (appContext != null) {
                appContext.getBean(EurekaClient.class).shutdown();
            }
        } catch (Exception ignored) {
            // The context may already be closed.
        } finally {
            REGISTRY.close();
            appContext = null;
        }
    }

    @Test
    void readsTheRegistryWithTheReaderAccount() throws Exception {
        EurekaStub.Request fetch = REGISTRY.await(
                r -> r.method().equals("GET") && r.path().startsWith("/eureka/apps/") && r.status() == 200, TIMEOUT);

        assertThat(fetch.authorization()).isEqualTo(EurekaStub.basic(USERNAME, PASSWORD));
    }

    @Test
    void neverRegistersOrWritesToTheRegistry() throws Exception {
        // Several fetch cycles (1 s apart), so the client has been running a while; a
        // registration would come first, a heartbeat within the first cycle.
        long start = REGISTRY.requests().size();
        REGISTRY.await(r -> REGISTRY.requests().size() >= start + 3, TIMEOUT);

        assertThat(context.getBean(EurekaClientConfigBean.class).shouldRegisterWithEureka()).isFalse();
        assertThat(REGISTRY.requests()).isNotEmpty().allSatisfy(request -> assertThat(request.method())
                .as(request.path()).isEqualTo("GET"));
    }

    @Test
    void theRegistryUrlCarriesNoCredentials() {
        String zone = context.getBean(EurekaClientConfigBean.class).getServiceUrl().get("defaultZone");

        assertThat(zone).isEqualTo(REGISTRY.zoneUrl()).doesNotContain("@").doesNotContain(PASSWORD);
    }

    @Test
    void routesStayStaticWithTheBrowsersHostAndWithoutRegistryCredentials() {
        HttpResponse<String> response = send("GET", "/api/v1/candidates/12");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("candidate");
        StubUpstream.RecordedRequest received = CANDIDATE.onlyRequest();
        assertThat(received.header("Host")).isEqualTo("localhost:" + gatewayPort);
        assertThat(received.header("Authorization")).isNull();
        assertThat(received.headers().toString()).doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring(6));
    }

    @Test
    void rejectedCredentialsChangeNeitherHealthNorRoutesAndAreNeverLogged(CapturedOutput output) throws Exception {
        REGISTRY.rejectAll(true);
        REGISTRY.await(r -> r.status() == 401, TIMEOUT);

        HttpResponse<String> health = sendTo(managementPort, "GET", "/actuator/health", Map.of(), null);
        assertThat(health.statusCode()).isEqualTo(200);
        assertThat(json(health).get("status").asString()).isEqualTo("UP");
        assertThat(send("GET", "/api/v1/jobs?size=5").statusCode()).isEqualTo(200);
        assertThat(upstreamsHit()).containsExactly("job");

        assertThat(output.getAll())
                .doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring(6));
    }
}
