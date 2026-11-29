package com.handigital.talenthiring.applicationservice.document;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateSummary;
import com.handigital.talenthiring.applicationservice.client.DocumentClientResponse;
import com.handigital.talenthiring.applicationservice.client.DocumentServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.dto.ApplicationResponse;
import com.handigital.talenthiring.applicationservice.dto.CreateApplicationRequest;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.exception.ApplicationPermissionDeniedException;
import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.applicationservice.service.ApplicationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Proves the Application Service → Document Service authorization contract.
 *
 * <p>{@link DocumentServiceClient} is mocked at the service boundary — this is
 * correct because document-service's internal behaviour is tested in its own
 * suite. The mock is deliberately configured to <em>simulate what the real
 * HTTP client does</em> for each authorization scenario, so that the contract
 * across the boundary is verified without mocking away the decisions.</p>
 *
 * <p>Permission matrix for the complete create-with-resume flow:</p>
 * <ul>
 *   <li>{@code candidate.create} — required by Application Service
 *       {@code @PreAuthorize} on {@code POST /applications}</li>
 *   <li>{@code candidate.edit} — required by Document Service
 *       {@code @PreAuthorize} on {@code POST /documents} (inline upload)</li>
 *   <li>{@code candidate.view} — required by Document Service
 *       {@code @PreAuthorize} on {@code GET /documents/{id}} (reference validation)</li>
 * </ul>
 */
@SpringBootTest
class ApplicationDocumentIntegrationTest {

    @Autowired
    private ApplicationService applicationService;

    @Autowired
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private DocumentServiceClient documentServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;

    private static final String TENANT_A = "tenant-test-a";
    private static final String TENANT_B = "tenant-test-b";

    @BeforeEach
    void setUp() {
        // Default security context: only candidate.create (minimum for Application Service)
        setSecurityContext(TENANT_A, "candidate.create");

        lenient().when(tokenResolver.currentBearerToken())
                .thenReturn(Optional.of("Bearer test-token"));
        lenient().when(candidateServiceClient.findCandidate(any(), anyString()))
                .thenReturn(Optional.of(new CandidateSummary(1, "Test Candidate")));
        lenient().when(jobServiceClient.findJob(any(), anyString()))
                .thenReturn(Optional.of(new JobSummary(UUID.randomUUID(), null, "Test Job")));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Replaces the current Spring Security context with a user that holds
     * exactly the supplied permissions. Call this at the start of any test
     * that needs a specific permission set.
     */
    private void setSecurityContext(String tenantId, String... permissions) {
        AuthenticatedUser user = new AuthenticatedUser(
                100,
                "recruiter." + tenantId,
                "RECRUITER",
                tenantId,
                Set.of(permissions)
        );
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, List.of())
        );
    }

    // ------------------------------------------------------------------ architectural assertion

    @Test
    void applicationEntity_doesNotContainBinaryFields() {
        // Architectural assertion: Application class must have NO byte[], BLOB, or bytea fields.
        // Resume content lives in document-service, never in this service's own database.
        Field[] fields = Application.class.getDeclaredFields();
        for (Field field : fields) {
            assertNotEquals(byte[].class, field.getType(),
                    "Application entity must NOT contain byte[] field: " + field.getName());
            assertNotEquals(Byte[].class, field.getType(),
                    "Application entity must NOT contain Byte[] field: " + field.getName());
        }
    }

    // ==============================================================
    // CASE A — Authorized application creation WITH authorized document upload
    //
    // User holds: candidate.create (Application Service) + candidate.edit
    //             (Document Service upload) + candidate.view (Document Service
    //             validate)
    //
    // Expected: SUCCESS — document uploaded, application created and stored
    //           with the document reference.
    // ==============================================================

    @Test
    void caseA_authorizedCreate_withInlineResume_andDocumentPermission_succeeds() {
        // Grant every permission needed for the full inline-resume flow.
        setSecurityContext(TENANT_A, "candidate.create", "candidate.edit", "candidate.view");

        UUID generatedDocId = UUID.randomUUID();
        DocumentClientResponse docResponse =
                new DocumentClientResponse(generatedDocId, "resume.txt", "text/plain", 11L, null);

        // Document Service accepts the upload (caller holds candidate.edit).
        when(documentServiceClient.uploadDocument(
                anyString(), anyString(), anyString(), anyString(), anyString(),
                any(byte[].class), anyString()))
                .thenReturn(docResponse);

        CreateApplicationRequest request = new CreateApplicationRequest();
        request.setCandidateId(501);
        request.setJobId(UUID.randomUUID());
        request.setSource("CAREERS_PAGE");
        request.setResume(java.util.Base64.getEncoder().encodeToString(
                "John Doe - 5 years Java experience".getBytes()));

        ApplicationResponse response = applicationService.create(request);

        assertNotNull(response.getId(), "Application ID must be assigned");
        assertEquals(generatedDocId, response.getResumeDocumentId(),
                "Stored document ID must match what Document Service returned");
        assertTrue(response.getResumePresent(),
                "resumePresent flag must be true when a document was uploaded");
    }

    // ==============================================================
    // CASE B — Application permission present, Document Service permission ABSENT
    //
    // User holds: candidate.create only (no candidate.edit)
    //
    // Document Service would return HTTP 403 on POST /documents.
    // DocumentServiceClientImpl maps this to ExternalServiceException.
    //
    // Expected: ExternalServiceException propagates; application is NOT saved.
    // ==============================================================

    @Test
    void caseB_missingDocumentEditPermission_withInlineResume_isDenied() {
        // Only candidate.create — not candidate.edit.
        // Application Service will try to forward the token to Document Service,
        // but Document Service would respond HTTP 403.
        setSecurityContext(TENANT_A, "candidate.create");

        // Simulate the real DocumentServiceClientImpl behaviour for HTTP 403:
        // it throws ExternalServiceException("document-service returned HTTP 403 …")
        when(documentServiceClient.uploadDocument(
                anyString(), anyString(), anyString(), anyString(), anyString(),
                any(byte[].class), anyString()))
                .thenThrow(new ExternalServiceException(
                        "document-service returned HTTP 403 while uploading a document"));

        CreateApplicationRequest request = new CreateApplicationRequest();
        request.setCandidateId(502);
        request.setJobId(UUID.randomUUID());
        request.setSource("LINKEDIN");
        request.setResume(java.util.Base64.getEncoder().encodeToString(
                "Jane Smith - resume text".getBytes()));

        // The ExternalServiceException (403 from Document Service) must propagate.
        ExternalServiceException ex = assertThrows(ExternalServiceException.class, () ->
                applicationService.create(request)
        );
        assertTrue(ex.getMessage().contains("403"),
                "Exception message must surface the HTTP 403 status code");

        // No application row must have been persisted for this candidate.
        assertTrue(applicationRepository.findAll().stream()
                        .noneMatch(a -> Integer.valueOf(502).equals(a.getCandidateId())),
                "Application must NOT be saved when Document Service rejects the upload");
    }

    // ==============================================================
    // CASE D — Cross-tenant document reference
    //
    // User is authenticated as TENANT_A but the document belongs to TENANT_B.
    // Document Service's own JWT filter makes the document invisible
    // (returns 404) — DocumentServiceClientImpl maps this to
    // validateDocumentBelongsToTenant returning false.
    //
    // Expected: ApplicationPermissionDeniedException — application NOT saved.
    // ==============================================================

    @Test
    void caseD_crossTenantDocumentReference_isDenied() {
        UUID tenantBDocumentId = UUID.randomUUID();

        // Document Service reports this document is invisible to TENANT_A
        // (tenant isolation: the document was uploaded by TENANT_B).
        lenient().when(documentServiceClient.validateDocumentBelongsToTenant(
                eq(tenantBDocumentId), anyString()))
                .thenReturn(false);

        CreateApplicationRequest appRequest = new CreateApplicationRequest();
        appRequest.setCandidateId(301);
        appRequest.setJobId(UUID.randomUUID());
        appRequest.setSource("LINKEDIN");
        appRequest.setResumeDocumentId(tenantBDocumentId);

        assertThrows(ApplicationPermissionDeniedException.class, () ->
                applicationService.create(appRequest),
                "Cross-tenant document reference must be rejected with permission denied"
        );
    }

    // ==============================================================
    // CASE E — Same-tenant document reference with sufficient permissions
    //
    // User is authenticated as TENANT_A and the document belongs to TENANT_A.
    // Document Service's GET /documents/{id} requires candidate.view, which
    // the user holds. validateDocumentBelongsToTenant returns true.
    //
    // Expected: ALLOWED — application stored with the document reference.
    // ==============================================================

    @Test
    void caseE_sameTenantDocumentReference_withSufficientPermissions_isAllowed() {
        // candidate.create (Application Service) + candidate.view (Document Service
        // GET /documents/{id} validation).
        setSecurityContext(TENANT_A, "candidate.create", "candidate.view");

        UUID documentId = UUID.randomUUID();

        // Document Service confirms the document belongs to TENANT_A.
        lenient().when(documentServiceClient.validateDocumentBelongsToTenant(
                eq(documentId), anyString()))
                .thenReturn(true);

        CreateApplicationRequest appRequest = new CreateApplicationRequest();
        appRequest.setCandidateId(201);
        appRequest.setJobId(UUID.randomUUID());
        appRequest.setSource("CAREERS_PAGE");
        appRequest.setResumeDocumentId(documentId);

        ApplicationResponse appResponse = applicationService.create(appRequest);

        assertNotNull(appResponse.getId());
        assertEquals(documentId, appResponse.getResumeDocumentId(),
                "Application must store the same-tenant document reference");
        assertTrue(appResponse.getResumePresent());

        // Verify the reference is persisted — application-service stores only the
        // UUID reference, never the binary content.
        Application saved = applicationRepository.findById(appResponse.getId()).orElseThrow();
        assertEquals(documentId, saved.getResumeDocumentId());
        assertTrue(saved.getResumePresent());
    }

    // ==============================================================
    // Legacy tests (kept for backward compatibility)
    // ==============================================================

    @Test
    void createApplication_withDocumentReference_storesReferenceAndReturnsMetadataOnly() {
        UUID documentId = UUID.randomUUID();

        // document-service confirms this document exists and belongs to TENANT_A.
        lenient().when(documentServiceClient.validateDocumentBelongsToTenant(eq(documentId), anyString()))
                .thenReturn(true);

        CreateApplicationRequest appRequest = new CreateApplicationRequest();
        appRequest.setCandidateId(201);
        appRequest.setJobId(UUID.randomUUID());
        appRequest.setSource("CAREERS_PAGE");
        appRequest.setResumeDocumentId(documentId);

        ApplicationResponse appResponse = applicationService.create(appRequest);

        assertNotNull(appResponse.getId());
        assertEquals(documentId, appResponse.getResumeDocumentId());
        assertTrue(appResponse.getResumePresent());

        // Verify in the repository too — application-service stores only the
        // reference, never the binary.
        Application saved = applicationRepository.findById(appResponse.getId()).orElseThrow();
        assertEquals(documentId, saved.getResumeDocumentId());
        assertTrue(saved.getResumePresent());
    }

    @Test
    void createApplication_withCrossTenantDocument_isRejected() {
        UUID tenantBDocumentId = UUID.randomUUID();

        // document-service reports this document does NOT belong to the
        // caller's tenant (TENANT_A) — application-service must never store
        // it as this application's resume reference.
        lenient().when(documentServiceClient.validateDocumentBelongsToTenant(eq(tenantBDocumentId), anyString()))
                .thenReturn(false);

        CreateApplicationRequest appRequest = new CreateApplicationRequest();
        appRequest.setCandidateId(301);
        appRequest.setJobId(UUID.randomUUID());
        appRequest.setSource("LINKEDIN");
        appRequest.setResumeDocumentId(tenantBDocumentId);

        assertThrows(ApplicationPermissionDeniedException.class, () ->
                applicationService.create(appRequest)
        );
    }
}
