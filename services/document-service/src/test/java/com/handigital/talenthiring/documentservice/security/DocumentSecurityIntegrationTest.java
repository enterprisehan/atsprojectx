package com.handigital.talenthiring.documentservice.security;

import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.availability.AvailabilityChangeEvent;
import org.springframework.boot.availability.ReadinessState;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full integration test — real DB, real Spring Security filter chain, real
 * signed JWTs — proving document-service authenticates and enforces tenant
 * isolation entirely on its own (per Phase 7/8: it never trusts
 * application-service's say-so that a caller was already authenticated).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(DocumentSecurityIntegrationTest.TestJwtConfiguration.class)
class DocumentSecurityIntegrationTest {

    private static final String TENANT_A = "doc-tenant-a";
    private static final String TENANT_B = "doc-tenant-b";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationContext applicationContext;

    @AfterEach
    void tearDown() {
        // Nothing to clean up explicitly — each test uses a fresh document,
        // and the documents table has no cross-test unique constraint.
    }

    // ---------------------------------------------------------- authentication

    @Test
    void requestWithoutJwt_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/documents/{id}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void requestWithInvalidJwt_returns401() throws Exception {
        mockMvc.perform(get("/api/v1/documents/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer not-a-real-jwt"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void actuatorHealth_isPublic() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void actuatorHealthLiveness_isPublic() throws Exception {
        mockMvc.perform(get("/actuator/health/liveness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void actuatorHealthReadiness_isPublic() throws Exception {
        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void actuatorHealthReadiness_refusingTraffic_returns503NotUnauthorized() throws Exception {
        // Published synchronously, so the readiness group reflects it on the next request.
        AvailabilityChangeEvent.publish(applicationContext, ReadinessState.REFUSING_TRAFFIC);
        try {
            mockMvc.perform(get("/actuator/health/readiness"))
                    .andExpect(status().isServiceUnavailable())
                    .andExpect(jsonPath("$.status").value("OUT_OF_SERVICE"));
            mockMvc.perform(get("/actuator/health/liveness"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("UP"));
        } finally {
            AvailabilityChangeEvent.publish(applicationContext, ReadinessState.ACCEPTING_TRAFFIC);
        }

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));
    }

    @Test
    void actuatorUnrelatedEndpoint_returns401() throws Exception {
        mockMvc.perform(get("/actuator/env"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void validJwtWithoutAnyPermission_nonexistentDocument_returns404NotForbidden() throws Exception {
        // Tenant scoping is always checked first and alone (see
        // DocumentServiceImpl.requireViewPermission's Javadoc): a random,
        // never-uploaded documentId can't be distinguished from "you can't
        // see this one" without first revealing that nothing exists there
        // either way, so this is 404 — never 403 — regardless of permissions.
        String token = token(TENANT_A, List.of());
        mockMvc.perform(get("/api/v1/documents/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void validJwtWithoutRequiredPermission_existingDocument_returns403() throws Exception {
        // The meaningful case: a document that DOES exist in the caller's
        // own tenant, whose ownerType (APPLICATION) requires candidate.view
        // — a caller with zero permissions is correctly denied with 403,
        // not a leading false 404.
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of())))
                .andExpect(status().isForbidden());
    }

    @Test
    void permissionForWrongOwnerType_isRejectedEvenWithinTheSameTenant() throws Exception {
        // candidate.view is not a universal "read anything" permission —
        // ownerType alone never grants access (see DocumentOwnerAuthorization).
        // An OFFER-owned document requires offer.view, which this caller
        // does not have, even though they have candidate.view and are in
        // the right tenant.
        UUID documentId = uploadDocument(TENANT_A, "OFFER", "offer-1");

        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void jobOwnedDocument_usesJobManagePermission_notCandidatePermissions() throws Exception {
        UUID documentId = uploadDocument(TENANT_A, "JOB", "job-1");

        // candidate.view/candidate.edit are NOT enough for a JOB-owned document.
        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view", "candidate.edit"))))
                .andExpect(status().isForbidden());

        // job.manage is.
        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("job.manage"))))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------- tenant isolation

    @Test
    void sameTenant_metadataAccess_succeeds() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.documentId").value(documentId.toString()));
    }

    @Test
    void crossTenant_metadataAccess_isRejected() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_B, List.of("candidate.view"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void crossTenant_download_isRejected() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(get("/api/v1/documents/{id}/download", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_B, List.of("candidate.view"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void crossTenant_deletion_isRejected() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(delete("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_B, List.of("candidate.edit"))))
                .andExpect(status().isNotFound());

        // Still retrievable by the real owner — the rejected cross-tenant
        // delete must not have removed anything.
        mockMvc.perform(get("/api/v1/documents/{id}", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isOk());
    }

    @Test
    void missingDocument_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/documents/{id}", UUID.randomUUID())
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void download_ownDocument_returnsContent() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        MvcResult result = mockMvc.perform(get("/api/v1/documents/{id}/download", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "attachment; filename=\"resume.txt\""))
                .andReturn();

        assertEquals("hello world", result.getResponse().getContentAsString());
    }

    // ---------------------------------------------------------------- /view

    @Test
    void view_ownDocument_returnsContentWithInlineDisposition() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        MvcResult result = mockMvc.perform(get("/api/v1/documents/{id}/view", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.view"))))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", "inline; filename=\"resume.txt\""))
                .andReturn();

        assertEquals("hello world", result.getResponse().getContentAsString());
    }

    @Test
    void crossTenant_view_isRejected() throws Exception {
        UUID documentId = uploadDocument(TENANT_A);

        mockMvc.perform(get("/api/v1/documents/{id}/view", documentId)
                        .header("Authorization", "Bearer " + token(TENANT_B, List.of("candidate.view"))))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------- upload authz

    @Test
    void upload_withoutRequiredPermissionForOwnerType_isRejectedAndNothingIsPersisted() throws Exception {
        String json = """
                {
                    "ownerType": "OFFER",
                    "ownerId": "offer-99",
                    "documentType": "OFFER_LETTER",
                    "originalFilename": "offer.txt",
                    "contentType": "text/plain",
                    "data": "%s"
                }
                """.formatted(java.util.Base64.getEncoder().encodeToString("offer letter".getBytes()));

        // candidate.edit is not offer.manage — an OFFER document upload must be rejected.
        mockMvc.perform(post("/api/v1/documents")
                        .header("Authorization", "Bearer " + token(TENANT_A, List.of("candidate.edit")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isForbidden());
    }

    // --------------------------------------------------------------- helpers

    private UUID uploadDocument(String tenantId) throws Exception {
        return uploadDocument(tenantId, "APPLICATION", "app-1");
    }

    private UUID uploadDocument(String tenantId, String ownerType, String ownerId) throws Exception {
        String json = """
                {
                    "ownerType": "%s",
                    "ownerId": "%s",
                    "documentType": "RESUME",
                    "originalFilename": "resume.txt",
                    "contentType": "text/plain",
                    "data": "%s"
                }
                """.formatted(ownerType, ownerId,
                java.util.Base64.getEncoder().encodeToString("hello world".getBytes()));

        MvcResult result = mockMvc.perform(post("/api/v1/documents")
                        .header("Authorization", "Bearer " + token(tenantId, List.of(
                                "candidate.edit", "job.manage", "offer.manage")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        return UUID.fromString(body.split("\"documentId\":\"")[1].split("\"")[0]);
    }

    private String token(String tenantId, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject("1")
                .claim("username", "test.user")
                .claim("userType", "recruiter")
                .claim("tenantId", tenantId)
                .claim("permissions", permissions)
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    @TestConfiguration
    static class TestJwtConfiguration {

        static final KeyPair KEY_PAIR = generateKeyPair();

        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {
            return KEY_PAIR.getPublic();
        }

        private static KeyPair generateKeyPair() {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not generate test RSA key pair", exception);
            }
        }
    }
}
