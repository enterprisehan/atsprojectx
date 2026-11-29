package com.handigital.talenthiring.auditservice.controller;

import com.handigital.talenthiring.auditservice.entity.AuditEvent;
import com.handigital.talenthiring.auditservice.repository.AuditEventRepository;
import com.handigital.talenthiring.auditservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class AuditEventSearchTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private AuditEventRepository repository;

    private Long alphaEvent1Id;
    private UUID alphaEvent1Uuid;

    @BeforeEach
    void setUpTestData() {
        repository.deleteAll();

        alphaEvent1Uuid = UUID.randomUUID();
        AuditEvent alpha1 = new AuditEvent(
                alphaEvent1Uuid,
                "tenant-alpha",
                10,
                "Alice Admin",
                "ADMIN",
                "JOB_CREATED",
                "JOB",
                "job",
                "101",
                null,
                "Senior Developer",
                "New opening",
                "Job 101 created by Alice",
                "SUCCESS",
                "job-service",
                "c-1",
                "10.0.0.1",
                "Chrome",
                Map.of("category", "Dev"),
                Instant.now().minusSeconds(100),
                Instant.now().minusSeconds(100)
        );
        alphaEvent1Id = repository.save(alpha1).getId();

        AuditEvent alpha2 = new AuditEvent(
                UUID.randomUUID(),
                "tenant-alpha",
                11,
                "Bob Recruiter",
                "RECRUITER",
                "CANDIDATE_CREATED",
                "CANDIDATE",
                "candidate",
                "202",
                null,
                null,
                null,
                "Candidate 202 created",
                "SUCCESS",
                "candidate-service",
                "c-2",
                "10.0.0.2",
                "Firefox",
                null,
                Instant.now().minusSeconds(50),
                Instant.now().minusSeconds(50)
        );
        repository.save(alpha2);

        // Event for a different tenant: tenant-beta
        AuditEvent beta1 = new AuditEvent(
                UUID.randomUUID(),
                "tenant-beta",
                20,
                "Charlie Admin",
                "ADMIN",
                "JOB_CREATED",
                "JOB",
                "job",
                "303",
                null,
                "Beta Job",
                null,
                "Job 303 created by Charlie",
                "SUCCESS",
                "job-service",
                "c-3",
                "10.0.0.3",
                "Safari",
                null,
                Instant.now().minusSeconds(10),
                Instant.now().minusSeconds(10)
        );
        repository.save(beta1);
    }

    @Test
    void searchWithoutAuthentication_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/audit"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void searchWithoutAuditViewPermission_returnsForbidden() throws Exception {
        // User has only candidate.view, not audit.view
        String token = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("candidate.view"));

        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }

    @Test
    void searchWithAuditView_enforcesTenantIsolationStrictly() throws Exception {
        // Alice from tenant-alpha
        String tokenAlpha = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                // Expect only the 2 events belonging to tenant-alpha; tenant-beta event MUST be excluded!
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].tenant_id").value("tenant-alpha"))
                .andExpect(jsonPath("$.data[1].tenant_id").value("tenant-alpha"))
                // Verifying frontend field compatibility
                .andExpect(jsonPath("$.data[0].created_at").isNotEmpty())
                .andExpect(jsonPath("$.data[0].actor_name").isNotEmpty())
                .andExpect(jsonPath("$.data[0].action").isNotEmpty())
                .andExpect(jsonPath("$.data[0].entity_type").isNotEmpty())
                .andExpect(jsonPath("$.data[0].detail").isNotEmpty());

        // Bob from tenant-beta
        String tokenBeta = TestJwtIssuer.accessToken(20, "charlie", "STAFF", "tenant-beta", Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenBeta))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                // Only 1 event belonging to tenant-beta
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].tenant_id").value("tenant-beta"))
                .andExpect(jsonPath("$.data[0].actor_name").value("Charlie Admin"));
    }

    @Test
    void searchSupportsFilters_actionAndEntityType() throws Exception {
        String tokenAlpha = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit?action=JOB_CREATED&entity_type=job")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].action").value("JOB_CREATED"))
                .andExpect(jsonPath("$.data[0].entity_type").value("job"));
    }

    @Test
    void getById_returnsEventForSameTenant() throws Exception {
        String tokenAlpha = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"));

        // Query by numeric ID
        mockMvc.perform(get("/api/v1/audit/" + alphaEvent1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(alphaEvent1Id))
                .andExpect(jsonPath("$.data.action").value("JOB_CREATED"));

        // Query by UUID
        mockMvc.perform(get("/api/v1/audit/" + alphaEvent1Uuid)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.event_id").value(alphaEvent1Uuid.toString()))
                .andExpect(jsonPath("$.data.tenant_id").value("tenant-alpha"));
    }

    @Test
    void getById_returnsNotFoundWhenQueriedByDifferentTenant() throws Exception {
        // Caller is from tenant-beta trying to access tenant-alpha's event
        String tokenBeta = TestJwtIssuer.accessToken(20, "charlie", "STAFF", "tenant-beta", Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit/" + alphaEvent1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenBeta))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void crossTenantAdmin_canSearchAcrossAllTenantsAndFilter() throws Exception {
        // Superadmin: userType = SUPER_ADMIN, tenantId = "system"
        String superAdminToken = TestJwtIssuer.accessToken(1, "superadmin", "SUPER_ADMIN", "system", Set.of("audit.view"));

        // Search without tenant parameter returns all events across tenants
        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(3)));

        // Superadmin can also filter by a specific tenant
        mockMvc.perform(get("/api/v1/audit?tenant_id=tenant-beta")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].tenant_id").value("tenant-beta"));
    }

    @Test
    void nullTenantSecurityEvent_accessibleOnlyByCrossTenantAdmin() throws Exception {
        AuditEvent nullTenantEvent = new AuditEvent(
                UUID.randomUUID(),
                null, // Unresolved tenant
                null,
                "unknown_attacker",
                null,
                "LOGIN_FAILED",
                "AUTH",
                "user",
                null,
                null,
                null,
                "Invalid password",
                "Login failed",
                "FAILURE",
                "auth-service",
                "corr-null-1",
                "198.51.100.1",
                "AttackBot",
                null,
                Instant.now(),
                Instant.now()
        );
        AuditEvent saved = repository.save(nullTenantEvent);

        // Regular user from tenant-alpha CANNOT retrieve null-tenant event (returns 404)
        String tokenAlpha = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"));
        mockMvc.perform(get("/api/v1/audit/" + saved.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isNotFound());

        // Superadmin CAN retrieve null-tenant event
        String superAdminToken = TestJwtIssuer.accessToken(1, "superadmin", "SUPER_ADMIN", "system", Set.of("audit.view"));
        mockMvc.perform(get("/api/v1/audit/" + saved.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.action").value("LOGIN_FAILED"))
                .andExpect(jsonPath("$.data.actor_name").value("unknown_attacker"));
    }

    @Test
    void searchWithParameterTampering_cannotBypassTenantIsolation() throws Exception {
        // Alice belongs to tenant-alpha, but maliciously provides query parameter tenant_id=tenant-beta
        String tokenAlpha = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit?tenant_id=tenant-beta")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenAlpha))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                // Parameter is ignored: effective tenant remains tenant-alpha (2 events), tenant-beta's event is NEVER leaked
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].tenant_id").value("tenant-alpha"))
                .andExpect(jsonPath("$.data[1].tenant_id").value("tenant-alpha"));
    }

    @Test
    void searchWithInvalidJwt_returnsUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid-tampered-token-xyz"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void searchWithExpiredJwt_returnsUnauthorized() throws Exception {
        // Issue token that expired 10 minutes ago (-600 seconds)
        String expiredToken = TestJwtIssuer.accessToken(10, "alice", "STAFF", "tenant-alpha", Set.of("audit.view"), -600);

        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredToken))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void searchWithMissingTenantClaim_returnsForbidden() throws Exception {
        // Token without tenant claim (null tenantId) for a non-cross-tenant staff user
        String tokenNoTenant = TestJwtIssuer.accessToken(10, "alice", "STAFF", null, Set.of("audit.view"));

        mockMvc.perform(get("/api/v1/audit")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenNoTenant))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("FORBIDDEN"));
    }
}
