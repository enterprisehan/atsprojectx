package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import com.handigital.talenthiring.interviewservice.testsupport.PanelOutcomeStub;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A retry can only ever send what was first stored. The real relay and client over
 * real HTTP to a loopback stub, on real PostgreSQL with the real trigger.
 */
@SpringBootTest(properties = {
        "test-support.downstream-stubs=true",
        "application-service.base-url=${test.panel-outcome.stub-url}",
        "candidate-service.base-url=${test.panel-outcome.stub-url}",
        "auth-service.base-url=${test.panel-outcome.stub-url}",
})
class InterviewOutboxPayloadImmutabilityTest {

    private static final PanelOutcomeStub STUB = new PanelOutcomeStub();
    private static final String TENANT = "tenant-immutable";

    static {
        System.setProperty("test.panel-outcome.stub-url", STUB.baseUrl());
    }

    @DynamicPropertySource
    static void wiring(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.private-key", OutboxTestKeys::privatePem);
    }

    @Autowired
    private InterviewOutboxStore store;

    @Autowired
    private InterviewPanelOutcomeRelay relay;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    private final JsonMapper json = JsonMapper.builder().build();
    private final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);

    private Interview interview;
    private UUID eventId;

    @BeforeEach
    void setUp() {
        STUB.reset();
        jdbc.execute("delete from interview_outbox");
        jdbc.execute("delete from interview_feedback");
        jdbc.execute("delete from interview_attendees");
        jdbc.execute("delete from interviews");
        Interview fresh = new Interview(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 9, "Original subject",
                "L1 Interview", InterviewMode.ONLINE, now, now.plusHours(1));
        fresh.addAttendee("a@example.com", 21);
        interview = interviewRepository.save(fresh);
        transaction.executeWithoutResult(status -> store.closePanelAndEnqueue(interview, "l1.feedback", now));
        eventId = jdbc.queryForObject("select id from interview_outbox where interview_id = ?", UUID.class, interview.getId());
    }

    /** Runs the relay far enough ahead that a retried event is due. */
    private InterviewPanelOutcomeRelay.RunSummary runWhenDue() {
        return relay.runOnce(OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(5));
    }

    @Test
    void payloadHasEveryFieldTheContractRequires() throws Exception {
        STUB.thenApplied();
        relay.runOnce(now);

        JsonNode sent = json.readTree(STUB.requests().get(0).body());
        JsonNode contract = json.readTree(new ClassPathResource("contracts/interview-panel-outcome-event.json")
                .getContentAsString(StandardCharsets.UTF_8));

        Set<String> sentFields = new HashSet<>(sent.propertyNames());
        Set<String> contractFields = new HashSet<>(contract.propertyNames());
        assertEquals(contractFields, sentFields);
        assertThat(sentFields).doesNotContain("tenantId");
        assertEquals(eventId.toString(), sent.get("eventId").asString());
        assertEquals("InterviewPanelCompleted", sent.get("eventType").asString());
        assertEquals(1, sent.get("eventVersion").asInt());
        assertEquals(interview.getId().toString(), sent.get("interviewId").asString());
        assertEquals(interview.getApplicationId().toString(), sent.get("applicationId").asString());
        assertEquals(501, sent.get("candidateId").asInt());
        assertEquals(interview.getJobId().toString(), sent.get("jobId").asString());
        assertEquals("l1.feedback", sent.get("action").asString());
        assertEquals(OffsetDateTime.parse(sent.get("occurredAt").asString()).toInstant(), now.toInstant());
    }

    @Test
    void retriesSendTheIdenticalBody_afterInterviewRoundAndAttendeesChange() {
        STUB.thenAnswer(503, "{}");
        assertEquals(1, relay.runOnce(now).retrying());

        jdbc.update("update interviews set round = 'L2 Interview', subject = 'Changed', status = 'CANCELLED', cancelled_at = now() where id = ?",
                interview.getId());
        jdbc.update("delete from interview_attendees where interview_id = ?", interview.getId());
        STUB.thenApplied();
        assertEquals(1, runWhenDue().delivered());

        List<PanelOutcomeStub.Recorded> sent = STUB.requests();
        assertEquals(2, sent.size());
        assertEquals(sent.get(0).body(), sent.get(1).body());
        assertThat(sent.get(1).body()).contains("l1.feedback").doesNotContain("l2.feedback");
    }

    @Test
    void retriesSendTheIdenticalBody_afterApplicationStatusChanges() {
        STUB.thenAnswer(409, "{\"error\":\"APPLICATION_NOT_IN_INTERVIEW_STAGE\"}");
        assertEquals(1, relay.runOnce(now).retrying());
        STUB.thenApplied();
        assertEquals(1, runWhenDue().delivered());

        List<PanelOutcomeStub.Recorded> sent = STUB.requests();
        assertEquals(sent.get(0).body(), sent.get(1).body());
    }

    @Test
    void manualRetry_sendsTheIdenticalBody_andKeepsTheEventId() {
        STUB.thenAnswer(400, "{}");
        assertEquals(1, relay.runOnce(now).failed());

        store.requeueOrCreate(TENANT, interview.getId(), OffsetDateTime.now(ZoneOffset.UTC));

        assertEquals(eventId, jdbc.queryForObject(
                "select id from interview_outbox where interview_id = ?", UUID.class, interview.getId()));
        assertEquals(1, jdbc.queryForObject("select count(*) from interview_outbox", Integer.class));
        STUB.thenApplied();
        assertEquals(1, runWhenDue().delivered());

        List<PanelOutcomeStub.Recorded> sent = STUB.requests();
        assertEquals(sent.get(0).body(), sent.get(1).body());
        assertEquals(eventId.toString(), sent.get(1).correlationId());
    }

    @Test
    void tokenIsBuiltFromTheRowsColumns() {
        // Even after the interview row is changed under it.
        jdbc.update("update interviews set tenant_id = 'tenant-moved' where id = ?", interview.getId());
        STUB.thenApplied();

        relay.runOnce(now);

        Claims claims = Jwts.parser().verifyWith(OutboxTestKeys.KEYS.getPublic()).build()
                .parseSignedClaims(STUB.requests().get(0).authorization().substring("Bearer ".length()))
                .getPayload();
        assertEquals(TENANT, claims.get("tenantId"));
        assertEquals(interview.getApplicationId().toString(), claims.get("applicationId"));
        assertEquals(eventId.toString(), claims.get("eventId"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "id = gen_random_uuid()",
            "tenant_id = 'another-tenant'",
            "interview_id = gen_random_uuid()",
            "application_id = gen_random_uuid()",
            "event_type = 'Other'",
            "event_version = 2",
            "payload = '{\"action\":\"l2.feedback\"}'::jsonb",
            "created_at = created_at + interval '1 second'"
    })
    void databaseRefusesChangingAnEventsIdentityOrPayload(String change) {
        Map<String, Object> before = rowIdentity();

        assertThrows(DataAccessException.class,
                () -> jdbc.update("update interview_outbox set " + change + " where id = ?", eventId));

        assertEquals(before, rowIdentity());

        // A finished row is held to the same rule.
        jdbc.update("update interview_outbox set status = 'ALREADY_SATISFIED' where id = ?", eventId);
        assertThrows(DataAccessException.class,
                () -> jdbc.update("update interview_outbox set " + change + " where id = ?", eventId));
        assertEquals(before, rowIdentity());
    }

    @Test
    void databaseAllowsStatusAndRetryColumns() {
        assertEquals(1, jdbc.update("""
                update interview_outbox
                set status = 'FAILED', attempts = 3, next_attempt_at = now(), claimed_at = now(),
                    last_error = 'x', delivered_at = now(), satisfied_at = now(), abandoned_claims = 2
                where id = ?
                """, eventId));
    }

    @Test
    void corruptPayload_isMarkedFailed_neverRebuilt() {
        // The trigger refuses this as an update, so it can only arrive as a bad insert.
        Interview other = interviewRepository.save(new Interview(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 9,
                "Other", "L1 Interview", InterviewMode.ONLINE, now.plusDays(1), now.plusDays(1).plusHours(1)));
        UUID corruptId = UUID.randomUUID();
        String corrupt = "{\"eventId\":\"" + UUID.randomUUID() + "\",\"action\":\"l1.feedback\"}";
        jdbc.update("""
                insert into interview_outbox (id, tenant_id, interview_id, application_id, event_type, event_version,
                                              payload, status, attempts, next_attempt_at)
                values (?, ?, ?, ?, 'InterviewPanelCompleted', 1, ?::jsonb, 'PENDING', 0, now() - interval '1 hour')
                """, corruptId, TENANT, other.getId(), other.getApplicationId(), corrupt);
        String stored = jdbc.queryForObject("select payload::text from interview_outbox where id = ?", String.class, corruptId);
        jdbc.update("update interview_outbox set status = 'DELIVERED' where id = ?", eventId);

        assertEquals(1, relay.runOnce(now).failed());

        assertThat(STUB.requests()).isEmpty();
        Map<String, Object> row = jdbc.queryForMap("select status, payload::text as payload, last_error from interview_outbox where id = ?", corruptId);
        assertEquals("FAILED", row.get("status"));
        assertEquals(stored, row.get("payload"));
        assertEquals("stored payload does not match its outbox row", row.get("last_error"));
    }

    @Test
    void relayNeverLoadsTheInterview() {
        List<Class<?>> dependencies = new ArrayList<>();
        for (Class<?> type : List.of(InterviewPanelOutcomeRelay.class, ApplicationPanelOutcomeClient.class)) {
            for (Constructor<?> constructor : type.getConstructors()) {
                dependencies.addAll(List.of(constructor.getParameterTypes()));
            }
        }
        assertThat(dependencies).doesNotContain(InterviewRepository.class, Interview.class);
    }

    private Map<String, Object> rowIdentity() {
        return jdbc.queryForMap("""
                select id, tenant_id, interview_id, application_id, event_type, event_version, payload::text as payload, created_at
                from interview_outbox where id = ?
                """, eventId);
    }
}
