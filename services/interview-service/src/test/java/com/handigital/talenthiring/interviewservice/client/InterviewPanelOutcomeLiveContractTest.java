package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real client against a really running application-service. Skipped unless
 * panel-outcome.contract.base-url is set, and refuses anything but a loopback address:
 * <ol>
 *   <li>generate an RSA pair, and start a throwaway Postgres and a throwaway
 *       application-service with INTERVIEW_SERVICE_JWT_PUBLIC_KEY set to the public half;</li>
 *   <li>seed the applications named by the properties below into that database;</li>
 *   <li>run ./mvnw test -Dtest=InterviewPanelOutcomeLiveContractTest with
 *       -Dpanel-outcome.contract.base-url=http://127.0.0.1:PORT and -Dpanel-outcome.contract.private-key=PATH</li>
 * </ol>
 * Never point this at a shared or production environment.
 */
@EnabledIfSystemProperty(named = "panel-outcome.contract.base-url", matches = ".+")
class InterviewPanelOutcomeLiveContractTest {

    private static final String TENANT = "live-tenant-a";
    private static final UUID JOB = UUID.fromString(System.getProperty("panel-outcome.contract.job",
            "00000000-0000-0000-0000-000000000000"));

    private ApplicationPanelOutcomeClient client;

    @BeforeEach
    void setUp() throws Exception {
        String baseUrl = System.getProperty("panel-outcome.contract.base-url");
        String host = URI.create(baseUrl).getHost();
        assertTrue("127.0.0.1".equals(host) || "localhost".equals(host), "only a local throwaway application-service");
        String pem = Files.readString(Path.of(System.getProperty("panel-outcome.contract.private-key")))
                .replace("-----BEGIN PRIVATE KEY-----", "")
                .replace("-----END PRIVATE KEY-----", "")
                .replaceAll("\\s+", "");
        ServiceTokenIssuer issuer = new ServiceTokenIssuer(new ServiceTokenSigningKey(KeyFactory.getInstance("RSA")
                .generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(pem)))), "live-key", Duration.ofSeconds(60));
        client = new ApplicationPanelOutcomeClient(RestClient.builder().baseUrl(baseUrl).build(), issuer,
                JsonMapper.builder().build());
    }

    private static UUID application(String property) {
        return UUID.fromString(System.getProperty("panel-outcome.contract." + property));
    }

    private ClaimedOutboxEvent event(UUID eventId, UUID applicationId, int candidateId, String action) {
        UUID interviewId = UUID.randomUUID();
        String payload = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"InterviewPanelCompleted\",\"eventVersion\":1,"
                + "\"interviewId\":\"" + interviewId + "\",\"applicationId\":\"" + applicationId + "\","
                + "\"candidateId\":" + candidateId + ",\"jobId\":\"" + JOB + "\",\"action\":\"" + action + "\","
                + "\"occurredAt\":\"" + OffsetDateTime.now() + "\"}";
        return new ClaimedOutboxEvent(eventId, TENANT, interviewId, applicationId, "InterviewPanelCompleted", payload, 0,
                OffsetDateTime.now());
    }

    @Test
    void realEndpoint_appliesTheEvent_andConfirmsThisExactEventId_thenOnReplay() {
        UUID eventId = UUID.randomUUID();
        ClaimedOutboxEvent event = event(eventId, application("at-l1-schedule"), 501, "l1.feedback");

        OutcomeDeliveryResult first = client.deliver(event);
        assertEquals(OutcomeDeliveryResult.Kind.CONFIRMED, first.kind(), () -> "first: " + first.safeError());
        assertEquals(eventId, first.confirmedEventId());

        OutcomeDeliveryResult replay = client.deliver(event);
        assertEquals(OutcomeDeliveryResult.Kind.CONFIRMED, replay.kind(), () -> "replay: " + replay.safeError());
        assertEquals(eventId, replay.confirmedEventId());
    }

    @Test
    void realEndpoint_alreadyAtTheTarget_isSatisfiedOtherwise_neverConfirmed() {
        OutcomeDeliveryResult result = client.deliver(event(UUID.randomUUID(), application("at-l1-feedback"), 502, "l1.feedback"));

        assertEquals(OutcomeDeliveryResult.Kind.SATISFIED_OTHERWISE, result.kind(), () -> "was: " + result.safeError());
    }

    @Test
    void realEndpoint_notAtAnInterviewStage_isARetry() {
        OutcomeDeliveryResult result = client.deliver(event(UUID.randomUUID(), application("at-screening"), 503, "l1.feedback"));

        assertEquals(OutcomeDeliveryResult.Kind.RETRY, result.kind());
        assertEquals("HTTP 409 APPLICATION_NOT_IN_INTERVIEW_STAGE", result.safeError());
    }

    @Test
    void realEndpoint_anotherTenantsApplication_isPermanent() {
        UUID eventId = UUID.randomUUID();
        ClaimedOutboxEvent event = event(eventId, application("other-tenant"), 504, "l1.feedback");

        assertEquals(OutcomeDeliveryResult.Kind.PERMANENT, client.deliver(event).kind());
    }
}
