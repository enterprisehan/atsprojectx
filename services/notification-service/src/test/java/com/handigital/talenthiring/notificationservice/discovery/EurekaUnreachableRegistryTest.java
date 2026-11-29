package com.handigital.talenthiring.notificationservice.discovery;

import com.handigital.talenthiring.notificationservice.testsupport.EurekaStub;
import com.handigital.talenthiring.notificationservice.testsupport.ServiceTokens;
import com.handigital.talenthiring.notificationservice.testsupport.TestNotificationTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

import java.security.KeyPair;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import static com.handigital.talenthiring.notificationservice.testsupport.TestNotificationTypes.TEST_TYPE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Registry unreachable (127.0.0.1:9 refuses connections): the service still
 * starts, stays healthy and keeps accepting notifications (no startup or runtime
 * dependency on Eureka), and the Eureka client's error log, which prints its
 * endpoint URL, shows no credentials, because they are a header and never part
 * of that URL.
 *
 * <p>notification-service forks a fresh JVM per test class (reuseForks=false), and
 * this class's Eureka-enabled context is also closed when it ends
 * ({@code @DirtiesContext}), so its Eureka client shuts down with it.
 */
@SpringBootTest(properties = {
        "test-support.eureka-stub=true",
        "eureka.client.enabled=true",
        "eureka.client.service-url.defaultZone=http://127.0.0.1:9/eureka/",
        "eureka-registry.username=" + EurekaUnreachableRegistryTest.USERNAME,
        "eureka-registry.password=${test.eureka-unreachable.password}"
})
@AutoConfigureMockMvc
@Import(TestNotificationTypes.class)
@ExtendWith(OutputCaptureExtension.class)
@DirtiesContext
class EurekaUnreachableRegistryTest {

    static final String USERNAME = "test-registry-client";
    private static final String PASSWORD = "pw-" + UUID.randomUUID();
    private static final KeyPair OFFER_SERVICE_KEYS = ServiceTokens.rsa(2048);

    static {
        System.setProperty("test.eureka-unreachable.password", PASSWORD);
    }

    @DynamicPropertySource
    static void offerServicePublicKey(DynamicPropertyRegistry registry) {
        registry.add("offer-service.jwt.public-key", () -> ServiceTokens.publicKeyPem(OFFER_SERVICE_KEYS));
    }

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JsonMapper jsonMapper;

    @Test
    void startsHealthyAndLogsTheEndpointWithoutCredentials(CapturedOutput output) throws Exception {
        awaitRegistryError(output);

        // The Netflix client's INFO error log prints the endpoint's full service URL: with
        // user info in defaultZone, the password would appear right here.
        assertThat(output.getAll())
                .contains("Request execution error. endpoint=")
                .contains("serviceUrl='http://127.0.0.1:9/eureka/")
                .doesNotContain(PASSWORD)
                .doesNotContain(EurekaStub.basic(USERNAME, PASSWORD).substring("Basic ".length()));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void intakeStillAcceptsServiceTokenRequestsAndStillRejectsAnonymousOnes(CapturedOutput output)
            throws Exception {
        awaitRegistryError(output);
        UUID eventId = UUID.randomUUID();
        Map<String, Object> claims = ServiceTokens.validClaims(eventId);
        String token = ServiceTokens.sign(claims, OFFER_SERVICE_KEYS.getPrivate());
        String body = jsonMapper.writeValueAsString(body(eventId));

        mockMvc.perform(post("/internal/v1/notifications")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mockMvc.perform(post("/internal/v1/notifications")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isUnauthorized());
    }

    /** Waits until the Eureka client has actually tried, and failed, to reach the registry. */
    private static void awaitRegistryError(CapturedOutput output) throws InterruptedException {
        long deadline = System.nanoTime() + 30_000_000_000L;
        while (!output.getAll().contains("Request execution error") && System.nanoTime() < deadline) {
            Thread.sleep(200);
        }
    }

    /** The same minimal valid intake body as NotificationIntakeIntegrationTest. */
    private static Map<String, Object> body(UUID eventId) {
        Map<String, Object> recipient = new LinkedHashMap<>();
        recipient.put("type", "CANDIDATE");
        recipient.put("id", "501");
        recipient.put("email", "candidate@example.com");
        recipient.put("name", "Test Candidate");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("eventId", eventId.toString());
        body.put("sourceService", "offer-service");
        body.put("notificationType", TEST_TYPE);
        body.put("templateVersion", 2);
        body.put("recipient", recipient);
        body.put("variables", Map.of("candidateName", "Test Candidate"));
        body.put("correlationId", "corr-eureka-unreachable");
        body.put("occurredAt", "2026-10-07T09:15:30+05:30");
        return body;
    }
}
