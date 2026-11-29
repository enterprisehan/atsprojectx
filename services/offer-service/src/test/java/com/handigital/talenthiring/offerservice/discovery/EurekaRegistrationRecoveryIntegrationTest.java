package com.handigital.talenthiring.offerservice.discovery;

import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import com.handigital.talenthiring.offerservice.testsupport.EurekaStub;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The registry rejects the service at startup (as it would before its accounts
 * are in place) and accepts it later: the service stays healthy meanwhile, and the
 * Eureka client's background replication retries until a registration succeeds,
 * with no restart. The 1 s replication interval is for this test only; the
 * production default is 30 s.
 *
 * <p>offer-service forks a fresh JVM per test class (reuseForks=false), and
 * this class's Eureka-enabled context is also closed when it ends
 * ({@code @DirtiesContext}), so its Eureka client shuts down with it.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:${test.eureka-recovery.port}/eureka/",
        "eureka-registry.username=" + EurekaRegistrationRecoveryIntegrationTest.USERNAME,
        "eureka-registry.password=${test.eureka-recovery.password}",
        "eureka.instance.hostname=offer-service",
        "eureka.client.instance-info-replication-interval-seconds=1",
        "eureka.client.initial-instance-info-replication-interval-seconds=1",
        "eureka.instance.lease-renewal-interval-in-seconds=1"
})
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class EurekaRegistrationRecoveryIntegrationTest {

    static final String USERNAME = "test-registry-client";
    /** Random per run: no password is written in the repository. */
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final String APP_PATH = "/eureka/apps/OFFER-SERVICE";
    private static final Duration TIMEOUT = Duration.ofSeconds(30);

    private static final EurekaStub STUB = EurekaStub.start(USERNAME, PASSWORD);

    static {
        // Rejecting before the context (and its Eureka client) starts.
        STUB.rejectAll(true);
        System.setProperty("test.eureka-recovery.port", String.valueOf(STUB.port()));
        System.setProperty("test.eureka-recovery.password", PASSWORD);
    }

    @Autowired
    MockMvc mockMvc;

    @AfterAll
    static void stopStub() {
        STUB.close();
        System.clearProperty("test.eureka-recovery.port");
        System.clearProperty("test.eureka-recovery.password");
    }

    @Test
    void registersOnceTheRegistryAcceptsItWithoutARestart(CapturedOutput output) throws Exception {
        // Rejected at startup, yet up and healthy.
        STUB.await(r -> r.method().equals("POST") && r.path().equals(APP_PATH) && r.status() == 401, TIMEOUT);
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        // The API is served normally while the registry rejects the credentials.
        mockMvc.perform(get("/api/v1/offers").header("Authorization", "Bearer " + TestJwtIssuer.accessToken(
                        101, "hr.user", "HR_MANAGER", "tenant-a", Set.of("offer.view"))))
                .andExpect(status().isOk());
        assertThat(STUB.requests()).noneMatch(r -> r.status() == 204);

        STUB.rejectAll(false);

        // Every earlier response was a 401, so a 204 can only be a retry after the switch.
        EurekaStub.Request registration = STUB.await(
                r -> r.method().equals("POST") && r.path().equals(APP_PATH) && r.status() == 204, TIMEOUT);
        assertThat(registration.authorization()).isEqualTo(EurekaStub.basic(USERNAME, PASSWORD));
        assertThat(registration.body())
                .contains("\"app\":\"OFFER-SERVICE\"")
                .contains("\"hostName\":\"offer-service\"")
                .contains("\"port\":{\"$\":8087")
                .doesNotContain(PASSWORD);

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
        assertThat(output.getAll())
                .doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring("Basic ".length()));
    }
}
