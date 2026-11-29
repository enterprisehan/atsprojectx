package com.handigital.talenthiring.auditservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.auditservice.dto.AuditEventIngestRequest;
import com.handigital.talenthiring.auditservice.entity.AuditEvent;
import com.handigital.talenthiring.auditservice.repository.AuditEventRepository;
import com.handigital.talenthiring.auditservice.security.ServiceAuthenticationFilter;
import com.handigital.talenthiring.auditservice.security.ServicePrincipal;
import com.handigital.talenthiring.auditservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuditEventIngestionTest {

    private static final String INTERNAL_SECRET = "test-audit-secret-key-12345";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private AuditEventRepository repository;

    @BeforeEach
    void cleanUp() {
        repository.deleteAll();
    }

    @Test
    void ingestionWithInternalSecret_succeedsAndRedactsSensitiveData() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "USER_LOGIN",
                "AUTH",
                "user",
                "101",
                101,
                "alice",
                "RECRUITER",
                null,
                null,
                null,
                "User alice logged in successfully",
                "SUCCESS",
                "auth-service",
                "corr-123",
                "192.168.1.1",
                "Mozilla/5.0",
                Map.of("password", "raw_secret_pass", "apiKey", "super-secret-key", "nested", Map.of("jwtToken", "raw_token", "info", "ok")),
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .header(ServiceAuthenticationFilter.SOURCE_SERVICE_HEADER, "auth-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.event_id").value(eventId.toString()))
                .andExpect(jsonPath("$.data.tenant_id").value("tenant-alpha"))
                .andExpect(jsonPath("$.data.action").value("USER_LOGIN"))
                .andExpect(jsonPath("$.data.actor_name").value("alice"))
                .andExpect(jsonPath("$.data.metadata.password").value("[REDACTED]"))
                .andExpect(jsonPath("$.data.metadata.apiKey").value("[REDACTED]"))
                .andExpect(jsonPath("$.data.metadata.nested.jwtToken").value("[REDACTED]"))
                .andExpect(jsonPath("$.data.metadata.nested.info").value("ok"));

        Optional<AuditEvent> saved = repository.findByEventId(eventId);
        assertTrue(saved.isPresent());
        assertEquals("USER_LOGIN", saved.get().getAction());
        assertEquals("[REDACTED]", saved.get().getMetadata().get("password"));
    }

    @Test
    void ingestionWithServiceToken_succeeds() throws Exception {
        UUID eventId = UUID.randomUUID();
        String serviceToken = TestJwtIssuer.serviceToken("job-service", "tenant-alpha", ServicePrincipal.AUDIT_WRITE_SCOPE, 10);

        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "JOB_CREATED",
                "JOB",
                "job",
                "202",
                102,
                "bob",
                "HIRING_MANAGER",
                null,
                "Senior Java Engineer",
                "New job opening",
                "Job 202 created",
                "SUCCESS",
                "job-service",
                "corr-456",
                "10.0.0.1",
                "PostmanRuntime",
                Map.of("department", "Engineering"),
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.event_id").value(eventId.toString()))
                .andExpect(jsonPath("$.data.action").value("JOB_CREATED"));

        assertTrue(repository.findByEventId(eventId).isPresent());
    }

    @Test
    void ingestionIsIdempotent_duplicateEventIdReturnsExistingWithoutDuplication() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "APPLICATION_STATUS_CHANGED",
                "APPLICATION",
                "application",
                "303",
                101,
                "alice",
                "RECRUITER",
                "APPLIED",
                "SCREENING",
                "Candidate qualified",
                "Status moved to screening",
                "SUCCESS",
                "application-service",
                "corr-789",
                null,
                null,
                null,
                Instant.now()
        );

        // First ingestion
        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        assertEquals(1, repository.count());

        // Second ingestion with identical eventId
        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.event_id").value(eventId.toString()));

        // Count in database must still be exactly 1
        assertEquals(1, repository.count());
    }

    @Test
    void ingestionRejectsProducerCrossTenantSpoofing() throws Exception {
        UUID eventId = UUID.randomUUID();
        // Service token bound specifically to tenant-alpha
        String serviceToken = TestJwtIssuer.serviceToken("candidate-service", "tenant-alpha", ServicePrincipal.AUDIT_WRITE_SCOPE, 10);

        // Event attempts to record under tenant-beta
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-beta",
                "CANDIDATE_CREATED",
                "CANDIDATE",
                "candidate",
                "404",
                null,
                null,
                null,
                null,
                null,
                null,
                "Candidate created",
                "SUCCESS",
                "candidate-service",
                null,
                null,
                null,
                null,
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));

        assertTrue(repository.findByEventId(eventId).isEmpty());
    }

    @Test
    void ingestionWithoutAuthentication_isRejected() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "JOB_CREATED",
                "JOB",
                "job",
                "202",
                null,
                null,
                null,
                null,
                null,
                null,
                "Detail",
                "SUCCESS",
                "job-service",
                null,
                null,
                null,
                null,
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void ingestionWithMissingRequiredFields_returnsBadRequest() throws Exception {
        String invalidJson = """
                {
                  "action": "LOGIN",
                  "module": "AUTH"
                }
                """;

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PAYLOAD"))
                .andExpect(jsonPath("$.details").isArray());
    }

    @Test
    void persistAndRetrievePreviousAndNewValues_storesCorrectlyInPostgres() throws Exception {
        UUID eventId = UUID.randomUUID();
        String prevJson = "{\"status\": \"PENDING\", \"level\": \"MID\"}";
        String newJson = "{\"status\": \"APPROVED\", \"level\": \"SENIOR\"}";

        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "OFFER_STATUS_CHANGED",
                "OFFER",
                "offer",
                "offer-99",
                42,
                "recruiter-dan",
                "RECRUITER",
                prevJson,
                newJson,
                "Candidate accepted promotion",
                "Offer status updated to approved",
                "SUCCESS",
                "offer-service",
                "corr-offer-99",
                "10.1.2.3",
                "curl/7.88.1",
                Map.of("revision", 2),
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.previous_value").value(prevJson))
                .andExpect(jsonPath("$.data.new_value").value(newJson));

        Optional<AuditEvent> entityOpt = repository.findByEventId(eventId);
        assertTrue(entityOpt.isPresent());
        AuditEvent entity = entityOpt.get();
        assertEquals(prevJson, entity.getPreviousValue());
        assertEquals(newJson, entity.getNewValue());
    }

    @Test
    void ingestSecurityEventWithNullTenant_succeedsWithoutInventingDummyId() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                null, // Unresolved tenant: null
                "LOGIN_FAILED",
                "AUTH",
                "user",
                null,
                null,
                "unknown_intruder",
                null,
                null,
                null,
                "Bad credentials",
                "Login failed for unknown_intruder: Bad credentials",
                "FAILURE",
                "auth-service",
                "corr-sec-1",
                "203.0.113.42",
                "AttackTool/1.0",
                null,
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .header(ServiceAuthenticationFilter.SOURCE_SERVICE_HEADER, "auth-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.event_id").value(eventId.toString()))
                .andExpect(jsonPath("$.data.tenant_id").doesNotExist()) // null tenant
                .andExpect(jsonPath("$.data.action").value("LOGIN_FAILED"));

        Optional<AuditEvent> saved = repository.findByEventId(eventId);
        assertTrue(saved.isPresent());
        org.junit.jupiter.api.Assertions.assertNull(saved.get().getTenantId());
    }

    @Test
    void concurrentDuplicateSubmissions_safeDuplicateHandlingWithout500() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "JOB_STATUS_CHANGED",
                "JOB",
                "job",
                "505",
                101,
                "alice",
                "RECRUITER",
                "DRAFT",
                "PUBLISHED",
                "Job published",
                "Job 505 published",
                "SUCCESS",
                "job-service",
                "corr-race-1",
                null,
                null,
                null,
                Instant.now()
        );

        String payload = objectMapper.writeValueAsString(request);
        int threads = 10;
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch readyLatch = new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.CountDownLatch startLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> futures = new java.util.ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(executor.submit(() -> {
                readyLatch.countDown();
                startLatch.await();
                org.springframework.test.web.servlet.MvcResult res = mockMvc.perform(post("/api/v1/audit/events")
                                .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(payload))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }

        readyLatch.await();
        startLatch.countDown();

        for (java.util.concurrent.Future<Integer> f : futures) {
            int statusCode = f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            // Must be either 200 OK (idempotent duplicate) or 201 CREATED (initial winner) - NEVER 500!
            assertTrue(statusCode == 200 || statusCode == 201, "Expected HTTP 200 or 201, got: " + statusCode);
        }
        executor.shutdown();

        // Exactly one row must exist in the database despite 10 simultaneous requests
        assertEquals(1, repository.count());
    }

    @Test
    void ingestionWithUnauthorizedSourceService_returnsForbidden() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "TEST_ACTION",
                "TEST",
                "test",
                "1",
                null,
                null,
                null,
                null,
                null,
                null,
                "Test",
                "SUCCESS",
                "rogue-attacker-service",
                null,
                null,
                null,
                null,
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .header(ServiceAuthenticationFilter.SOURCE_SERVICE_HEADER, "rogue-attacker-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
    }

    @Test
    void ingestionWithMismatchedSourceService_returnsForbidden() throws Exception {
        UUID eventId = UUID.randomUUID();
        // Header identifies as job-service, but payload claims candidate-service
        AuditEventIngestRequest request = new AuditEventIngestRequest(
                eventId,
                "tenant-alpha",
                "TEST_ACTION",
                "TEST",
                "test",
                "1",
                null,
                null,
                null,
                null,
                null,
                null,
                "Test",
                "SUCCESS",
                "candidate-service",
                null,
                null,
                null,
                null,
                Instant.now()
        );

        mockMvc.perform(post("/api/v1/audit/events")
                        .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                        .header(ServiceAuthenticationFilter.SOURCE_SERVICE_HEADER, "job-service")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden());
    }

    @Test
    void concurrentSubmissions_multipleDistinctEventIds_allPersistCorrectly() throws Exception {
        int threads = 10;
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch readyLatch = new java.util.concurrent.CountDownLatch(threads);
        java.util.concurrent.CountDownLatch startLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.List<java.util.concurrent.Future<Integer>> futures = new java.util.ArrayList<>();

        for (int i = 0; i < threads; i++) {
            final int index = i;
            futures.add(executor.submit(() -> {
                UUID distinctEventId = UUID.randomUUID();
                AuditEventIngestRequest req = new AuditEventIngestRequest(
                        distinctEventId,
                        "tenant-alpha",
                        "CONCURRENT_DISTINCT_TEST",
                        "TEST",
                        "test",
                        String.valueOf(index),
                        100 + index,
                        "worker-" + index,
                        "RECRUITER",
                        null,
                        null,
                        null,
                        "Detail " + index,
                        "SUCCESS",
                        "job-service",
                        "corr-" + index,
                        null,
                        null,
                        null,
                        Instant.now()
                );
                String body = objectMapper.writeValueAsString(req);

                readyLatch.countDown();
                startLatch.await();
                org.springframework.test.web.servlet.MvcResult res = mockMvc.perform(post("/api/v1/audit/events")
                                .header(ServiceAuthenticationFilter.INTERNAL_KEY_HEADER, INTERNAL_SECRET)
                                .header(ServiceAuthenticationFilter.SOURCE_SERVICE_HEADER, "job-service")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(body))
                        .andReturn();
                return res.getResponse().getStatus();
            }));
        }

        readyLatch.await();
        startLatch.countDown();

        for (java.util.concurrent.Future<Integer> f : futures) {
            int statusCode = f.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertEquals(201, statusCode, "Expected HTTP 201 for distinct concurrent submission, got: " + statusCode);
        }
        executor.shutdown();

        // Exactly 10 distinct rows must exist in PostgreSQL
        assertEquals(10, repository.count());
    }
}
