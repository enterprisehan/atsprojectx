package com.handigital.talenthiring.interviewservice.client;

import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult.Kind;
import com.handigital.talenthiring.interviewservice.config.ServiceTokenKeyConfig.ServiceTokenSigningKey;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import com.handigital.talenthiring.interviewservice.testsupport.PanelOutcomeStub;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The real client over real HTTP against a loopback stub: what it sends, and how it reads every answer. */
class ApplicationPanelOutcomeClientTest {

    private static final PanelOutcomeStub STUB = new PanelOutcomeStub();

    private final UUID eventId = UUID.randomUUID();
    private final UUID interviewId = UUID.randomUUID();
    private final UUID applicationId = UUID.randomUUID();
    private final String payload = "{\"eventId\":\"" + eventId + "\",\"eventType\":\"InterviewPanelCompleted\","
            + "\"interviewId\":\"" + interviewId + "\",\"applicationId\":\"" + applicationId + "\"}";

    private ApplicationPanelOutcomeClient client;

    @BeforeEach
    void setUp() {
        STUB.reset();
        ServiceTokenIssuer issuer = new ServiceTokenIssuer(
                new ServiceTokenSigningKey(OutboxTestKeys.KEYS.getPrivate()), "test-key", Duration.ofSeconds(60));
        client = new ApplicationPanelOutcomeClient(RestClient.builder().baseUrl(STUB.baseUrl()).build(), issuer,
                JsonMapper.builder().build());
    }

    private ClaimedOutboxEvent event() {
        return new ClaimedOutboxEvent(eventId, "tenant-a", interviewId, applicationId, "InterviewPanelCompleted",
                payload, 0, OffsetDateTime.now());
    }

    // ------------------------------------------------------------ the request

    @Test
    void sendsTheStoredPayloadUnchanged_toTheRowsApplication_withAServiceTokenForThisEvent() {
        STUB.thenApplied();

        client.deliver(event());

        PanelOutcomeStub.Recorded request = STUB.requests().get(0);
        assertEquals("/internal/v1/applications/" + applicationId + "/interview-panel-outcome", request.path());
        assertEquals(payload, request.body());
        assertEquals(eventId.toString(), request.correlationId());
        Claims claims = Jwts.parser().verifyWith(OutboxTestKeys.KEYS.getPublic()).build()
                .parseSignedClaims(request.authorization().substring("Bearer ".length())).getPayload();
        assertEquals("interview-service", claims.getIssuer());
        assertEquals("interview-service", claims.getSubject());
        assertThat(claims.getAudience()).containsExactly("application-service");
        assertEquals("service", claims.get("type"));
        assertEquals("application.interview-panel-outcome:write", claims.get("scope"));
        assertEquals("tenant-a", claims.get("tenantId"));
        assertEquals(applicationId.toString(), claims.get("applicationId"));
        assertEquals(eventId.toString(), claims.get("eventId"));
    }

    @Test
    void aPayloadThatDoesNotMatchItsRow_isPermanent_andNeverSent() {
        ClaimedOutboxEvent corrupt = new ClaimedOutboxEvent(UUID.randomUUID(), "tenant-a", interviewId, applicationId,
                "InterviewPanelCompleted", payload, 0, OffsetDateTime.now());

        assertEquals(Kind.PERMANENT, client.deliver(corrupt).kind());
        assertThat(STUB.requests()).isEmpty();
    }

    @Test
    void anUnparseablePayload_isPermanent_andNeverSent() {
        ClaimedOutboxEvent corrupt = new ClaimedOutboxEvent(eventId, "tenant-a", interviewId, applicationId,
                "InterviewPanelCompleted", "not json", 0, OffsetDateTime.now());

        assertEquals(Kind.PERMANENT, client.deliver(corrupt).kind());
        assertThat(STUB.requests()).isEmpty();
    }

    // --------------------------------------------- event identity in the answer

    @Test
    void applied_namingThisEvent_isConfirmed_withThatEventId() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(eventId.toString(), applicationId.toString(), true, false, true));

        OutcomeDeliveryResult result = client.deliver(event());

        assertEquals(Kind.CONFIRMED, result.kind());
        assertEquals(eventId, result.confirmedEventId());
        assertEquals(applicationId, result.confirmedApplicationId());
    }

    @Test
    void aReplayOfThisEvent_isConfirmed() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(eventId.toString(), applicationId.toString(), false, true, true));

        assertEquals(Kind.CONFIRMED, client.deliver(event()).kind());
    }

    @Test
    void alreadyThereByAnotherRoute_isSatisfiedOtherwise_andConfirmsNothing() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(eventId.toString(), applicationId.toString(), false, true, false));

        OutcomeDeliveryResult result = client.deliver(event());

        assertEquals(Kind.SATISFIED_OTHERWISE, result.kind());
        assertNull(result.confirmedEventId());
    }

    @Test
    void anAnswerNamingAnotherEvent_isNeverConfirmed() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(UUID.randomUUID().toString(), applicationId.toString(), true, false, true));

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void anAnswerNamingAnotherApplication_isNeverConfirmed() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(eventId.toString(), UUID.randomUUID().toString(), true, false, true));

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void anAnswerWithoutTheIdentityFields_isNeverConfirmed() {
        STUB.thenAnswer(200, "{\"applied\":true,\"alreadyApplied\":false,\"applicationStatus\":\"L1_FEEDBACK\"}");

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void anAnswerSayingNeitherAppliedNorAlreadyApplied_isARetry() {
        STUB.thenAnswer(200, PanelOutcomeStub.ack(eventId.toString(), applicationId.toString(), false, false, true));

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void theSharedContractResponse_parsesAsConfirmed() throws Exception {
        String contract = new ClassPathResource("contracts/interview-panel-outcome-response.json")
                .getContentAsString(StandardCharsets.UTF_8);
        UUID contractEvent = UUID.fromString("6c4f1c2e-8f0b-4a53-9d11-0f6a1b7d2e01");
        UUID contractApplication = UUID.fromString("9b2d4c66-3e1a-4f8b-a7c5-7d3e0f1a2b03");
        String body = "{\"eventId\":\"" + contractEvent + "\",\"eventType\":\"InterviewPanelCompleted\","
                + "\"interviewId\":\"" + interviewId + "\",\"applicationId\":\"" + contractApplication + "\"}";
        STUB.thenAnswer(200, contract);

        OutcomeDeliveryResult result = client.deliver(new ClaimedOutboxEvent(contractEvent, "tenant-a", interviewId,
                contractApplication, "InterviewPanelCompleted", body, 0, OffsetDateTime.now()));

        assertEquals(Kind.CONFIRMED, result.kind());
    }

    // ---------------------------------------------------------- classification

    @Test
    void notInInterviewStage_isARetry() {
        STUB.thenAnswer(409, "{\"error\":\"APPLICATION_NOT_IN_INTERVIEW_STAGE\"}");

        OutcomeDeliveryResult result = client.deliver(event());

        assertEquals(Kind.RETRY, result.kind());
        assertEquals("HTTP 409 APPLICATION_NOT_IN_INTERVIEW_STAGE", result.safeError());
    }

    @ParameterizedTest
    @ValueSource(strings = {"EVENT_ID_CONFLICT", "PANEL_OUTCOME_CONFLICT", "SOMETHING_NEW"})
    void anyOther409_isPermanent(String code) {
        STUB.thenAnswer(409, "{\"error\":\"" + code + "\"}");

        assertEquals(Kind.PERMANENT, client.deliver(event()).kind());
    }

    @ParameterizedTest
    @ValueSource(ints = {400, 404})
    void aBadRequestOrMissingApplication_isPermanent(int status) {
        STUB.thenAnswer(status, "{}");

        assertEquals(Kind.PERMANENT, client.deliver(event()).kind());
    }

    @ParameterizedTest
    @ValueSource(ints = {401, 403, 500, 502, 503})
    void authAndServerErrors_areRetried(int status) {
        STUB.thenAnswer(status, "{}");

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void anUnreadable2xx_isARetry() {
        STUB.thenAnswer(200, "not json");

        assertEquals(Kind.RETRY, client.deliver(event()).kind());
    }

    @Test
    void anUnreachableService_isARetry() {
        ServiceTokenIssuer issuer = new ServiceTokenIssuer(
                new ServiceTokenSigningKey(OutboxTestKeys.KEYS.getPrivate()), "test-key", Duration.ofSeconds(60));
        ApplicationPanelOutcomeClient unreachable = new ApplicationPanelOutcomeClient(
                RestClient.builder().baseUrl("http://127.0.0.1:9").build(), issuer, JsonMapper.builder().build());

        assertEquals(Kind.RETRY, unreachable.deliver(event()).kind());
    }

    @Test
    void anErrorBodyIsNeverCopiedIntoTheSafeError() {
        STUB.thenAnswer(500, "{\"error\":\"lower case secret text\",\"message\":\"boom\"}");

        assertEquals("HTTP 500", client.deliver(event()).safeError());
    }
}
