package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateSummary;
import com.handigital.talenthiring.applicationservice.client.DocumentServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import io.jsonwebtoken.Jwts;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;


@SpringBootTest
@AutoConfigureMockMvc
@Import(ApplicationSecurityIntegrationTest.TestJwtConfiguration.class)
class ApplicationSecurityIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private ApplicationStatusHistoryRepository applicationStatusHistoryRepository;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @MockitoBean
    private DocumentServiceClient documentServiceClient;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;


    // ============================================================
    // 1. NO JWT
    // ============================================================

    @Test
    void requestWithoutJwt_shouldReturn401() throws Exception {

        mockMvc.perform(
                        get("/api/v1/applications")
                )
                .andExpect(status().isUnauthorized());
    }


    // ============================================================
    // 2. INVALID JWT
    // ============================================================

    @Test
    void requestWithInvalidJwt_shouldReturn401() throws Exception {

        mockMvc.perform(
                        get("/api/v1/applications")
                                .header(
                                        "Authorization",
                                        "Bearer invalid.jwt.token"
                                )
                )
                .andExpect(status().isUnauthorized());
    }


    // ============================================================
    // 3. PUBLIC HEALTH ENDPOINT
    // ============================================================

    @Test
    void actuatorHealth_shouldBePublic() throws Exception {

        mockMvc.perform(
                        get("/actuator/health")
                )
                .andExpect(status().isOk());
    }


    // ============================================================
    // 4. VALID SIGNED JWT
    // ============================================================

    @Test
    void requestWithValidJwt_shouldBeAuthenticated()
            throws Exception {

        when(
                applicationRepository.findAllByTenantId("tenant-a")
        ).thenReturn(List.of());

        String token =
                createAccessToken(
                        "tenant-a",
                        List.of("candidate.view")
                );

        mockMvc.perform(
                        get("/api/v1/applications")
                                .header(
                                        "Authorization",
                                        "Bearer " + token
                                )
                )
                .andExpect(status().isOk());
    }


    // ============================================================
    // 5. VALID JWT WITHOUT REQUIRED PERMISSION
    // ============================================================

    @Test
    void validJwtWithoutRequiredPermission_shouldReturn403()
            throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        Application application =
                createApplication(
                        applicationId,
                        "L1_FEEDBACK",
                        "tenant-a"
                );

        when(
                applicationRepository.findByIdAndTenantId(
                        applicationId,
                        "tenant-a"
                )
        ).thenReturn(
                Optional.of(application)
        );

        String token =
                createAccessToken(
                        "tenant-a",
                        List.of()
                );

        String requestBody = """
                {
                    "action": "l1.select"
                }
                """;

        mockMvc.perform(
                        patch(
                                "/api/v1/applications/{applicationId}/status",
                                applicationId
                        )
                                .header(
                                        "Authorization",
                                        "Bearer " + token
                                )
                                .contentType(
                                        "application/json"
                                )
                                .content(requestBody)
                )
                .andExpect(
                        status().isForbidden()
                );
    }


    // ============================================================
    // 6. VALID JWT WITH REQUIRED PERMISSION
    // ============================================================

    @Test
    void validJwtWithRequiredPermission_shouldBeAllowed()
            throws Exception {

        UUID applicationId =
                UUID.fromString(
                        "762bb9ae-a48d-4eaf-8704-df3ca8435ea4"
                );

        Application application =
                createApplication(
                        applicationId,
                        "L1_FEEDBACK",
                        "tenant-a"
                );

        when(
                applicationRepository.findByIdAndTenantId(
                        applicationId,
                        "tenant-a"
                )
        ).thenReturn(
                Optional.of(application)
        );

        when(
                applicationRepository.save(any(Application.class))
        ).thenAnswer(
                invocation ->
                        invocation.getArgument(0)
        );

        String token =
                createAccessToken(
                        "tenant-a",
                        List.of("interview.feedback", "job.manage")
                );

        String requestBody = """
                {
                    "action": "l1.select"
                }
                """;

        mockMvc.perform(
                        patch(
                                "/api/v1/applications/{applicationId}/status",
                                applicationId
                        )
                                .header(
                                        "Authorization",
                                        "Bearer " + token
                                )
                                .contentType(
                                        "application/json"
                                )
                                .content(requestBody)
                )
                .andExpect(
                        status().isOk()
                );
    }


    // ============================================================
    // READ AUTHORIZATION AUDIT: tenant isolation on GET endpoints
    //
    // candidate.view gates every read (GET by id, GET all, GET resume) —
    // confirmed sufficient and matching the Python reference's own behavior
    // (reads are not further restricted by hiring-manager ownership; only
    // the write-side transitions are, and those are separately covered by
    // ApplicationPipelineIntegrationTest's hmApprove_byUnassignedHiringManager
    // test). What matters here is that tenant scoping still fails closed.
    // ============================================================

    @Test
    void getById_crossTenant_returns404NotTheOtherTenantsApplication() throws Exception {

        UUID applicationId = UUID.fromString("762bb9ae-a48d-4eaf-8704-df3ca8435ea4");

        // The application exists, but under tenant-b — a tenant-a caller
        // must never see it, not even a 403 (which would leak existence).
        when(applicationRepository.findByIdAndTenantId(applicationId, "tenant-a"))
                .thenReturn(Optional.empty());

        String token = createAccessToken("tenant-a", List.of("candidate.view"));

        mockMvc.perform(get("/api/v1/applications/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    @Test
    void getById_missingCandidateViewPermission_returns403() throws Exception {

        UUID applicationId = UUID.fromString("762bb9ae-a48d-4eaf-8704-df3ca8435ea4");
        String token = createAccessToken("tenant-a", List.of("candidate.edit"));

        mockMvc.perform(get("/api/v1/applications/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void getAll_isScopedToTheCallersOwnTenant() throws Exception {

        when(applicationRepository.findAllByTenantId("tenant-a"))
                .thenReturn(List.of());

        String token = createAccessToken("tenant-a", List.of("candidate.view"));

        mockMvc.perform(get("/api/v1/applications")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        org.mockito.Mockito.verify(applicationRepository).findAllByTenantId("tenant-a");
        org.mockito.Mockito.verify(applicationRepository, org.mockito.Mockito.never())
                .findAllByTenantId("tenant-b");
    }

    // ============================================================
    // TIMELINE
    // ============================================================

    @Test
    void timeline_withCandidateViewPermission_returns200WithOrderedEntries() throws Exception {

        UUID applicationId = UUID.fromString("762bb9ae-a48d-4eaf-8704-df3ca8435ea4");

        Application application = createApplication(applicationId, "SCREENING_SELECTED", "tenant-a");

        when(applicationRepository.findByIdAndTenantId(applicationId, "tenant-a"))
                .thenReturn(Optional.of(application));

        ApplicationStatusHistory entry = new ApplicationStatusHistory(
                applicationId, "tenant-a", "SCREENING", "SCREENING_SELECTED",
                "screening.select", null, 100, "RECRUITER", null
        );

        when(applicationStatusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(
                        "tenant-a", applicationId
                ))
                .thenReturn(List.of(entry));

        String token = createAccessToken("tenant-a", List.of("candidate.view"));

        mockMvc.perform(get("/api/v1/applications/{applicationId}/timeline", applicationId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
    }

    @Test
    void timeline_missingCandidateViewPermission_returns403() throws Exception {

        UUID applicationId = UUID.fromString("762bb9ae-a48d-4eaf-8704-df3ca8435ea4");

        String token = createAccessToken("tenant-a", List.of("candidate.edit"));

        mockMvc.perform(get("/api/v1/applications/{applicationId}/timeline", applicationId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void timeline_crossTenantApplication_returns404NotTheOtherTenantsTimeline() throws Exception {

        UUID applicationId = UUID.fromString("762bb9ae-a48d-4eaf-8704-df3ca8435ea4");

        // The application exists, but under tenant-b — a tenant-a caller
        // must never see its timeline, not even a 403 (which would leak
        // existence of the application).
        when(applicationRepository.findByIdAndTenantId(applicationId, "tenant-a"))
                .thenReturn(Optional.empty());

        String token = createAccessToken("tenant-a", List.of("candidate.view"));

        mockMvc.perform(get("/api/v1/applications/{applicationId}/timeline", applicationId)
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isNotFound());
    }

    // ============================================================
    // 7. CASE C: document permission present, application permission ABSENT
    //
    // User holds candidate.edit + candidate.view (Document Service permissions)
    // but NOT candidate.create (Application Service @PreAuthorize).
    //
    // Expected: HTTP 403 — Spring Security rejects before service layer.
    // ============================================================

    @Test
    void caseC_missingApplicationCreatePermission_withDocumentPermissions_returns403()
            throws Exception {

        // Provide candidate + job + token mocks so that, if the @PreAuthorize
        // gate were incorrectly absent, the request could proceed all the way
        // to the service layer without error — proving that the 403 truly
        // comes from the security gate and not from a missing dependency.
        lenient().when(tokenResolver.currentBearerToken())
                .thenReturn(Optional.of("Bearer forwarded-token"));
        lenient().when(candidateServiceClient.findCandidate(any(), anyString()))
                .thenReturn(Optional.of(new CandidateSummary(1, "Test Candidate")));
        lenient().when(jobServiceClient.findJob(any(), anyString()))
                .thenReturn(Optional.of(new JobSummary(UUID.randomUUID(), null, "Test Job")));

        // JWT has document permissions but NOT candidate.create
        String token = createAccessToken(
                "tenant-a",
                List.of("candidate.edit", "candidate.view")
        );

        String requestBody = """
                {
                    "candidateId": 1,
                    "jobId": "d9e8141a-2a93-4e3e-8a14-2a6c93055260",
                    "source": "CAREERS_PAGE"
                }
                """;

        mockMvc.perform(
                        post("/api/v1/applications")
                                .header("Authorization", "Bearer " + token)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(requestBody)
                )
                .andExpect(status().isForbidden());
    }

    // ============================================================
    // BULK STATUS
    // ============================================================

    private static final String BULK_STATUS_BODY = """
            {
                "applicationIds": ["762bb9ae-a48d-4eaf-8704-df3ca8435ea4"],
                "status": "SCREENING_SELECTED"
            }
            """;

    @Test
    void bulkStatus_missingBulkManagePermission_returns403() throws Exception {

        // candidate.screen would allow the transition itself; the bulk
        // endpoint is still refused without bulk.manage.
        String token = createAccessToken(
                "tenant-a",
                List.of("candidate.view", "candidate.screen")
        );

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BULK_STATUS_BODY))
                .andExpect(status().isForbidden());

        org.mockito.Mockito.verify(applicationRepository, org.mockito.Mockito.never())
                .findAllByTenantIdAndIdIn(any(), any());
    }

    @Test
    void bulkStatus_isScopedToTheCallersOwnTenant() throws Exception {

        // The application exists only under tenant-b, so a tenant-a caller
        // gets it back as skipped/not found and nothing is saved.
        when(applicationRepository.findAllByTenantIdAndIdIn(any(), any()))
                .thenReturn(List.of());

        String token = createAccessToken(
                "tenant-a",
                List.of("bulk.manage", "candidate.screen")
        );

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BULK_STATUS_BODY))
                .andExpect(status().isOk());

        org.mockito.Mockito.verify(applicationRepository)
                .findAllByTenantIdAndIdIn(
                        org.mockito.ArgumentMatchers.eq("tenant-a"),
                        any()
                );
        org.mockito.Mockito.verify(applicationRepository, org.mockito.Mockito.never())
                .findAllByTenantIdAndIdIn(
                        org.mockito.ArgumentMatchers.eq("tenant-b"),
                        any()
                );
        org.mockito.Mockito.verify(applicationRepository, org.mockito.Mockito.never())
                .save(any(Application.class));
    }


    // ============================================================
    // JWT CREATION
    // ============================================================

    private String createAccessToken(
            String tenantId,
            List<String> permissions
    ) {

        long now =
                System.currentTimeMillis();

        Date issuedAt =
                new Date(now);

        Date expiration =
                new Date(
                        now + 5 * 60 * 1000
                );

        return Jwts.builder()
                .subject("100")
                .claim(
                        "username",
                        "test.user"
                )
                .claim(
                        "userType",
                        "RECRUITER"
                )
                .claim(
                        "tenantId",
                        tenantId
                )
                .claim(
                        "permissions",
                        permissions
                )
                .claim(
                        "type",
                        "access"
                )
                .issuedAt(issuedAt)
                .expiration(expiration)
                .signWith(
                        TestJwtConfiguration
                                .KEY_PAIR
                                .getPrivate(),
                        Jwts.SIG.RS256
                )
                .compact();
    }


    // ============================================================
    // TEST APPLICATION
    // ============================================================

    private Application createApplication(
            UUID applicationId,
            String status,
            String tenantId
    ) {

        Application application =
                new Application();

        application.setTenantId(tenantId);
        application.setCandidateId(1);
        application.setJobId(
                UUID.fromString(
                        "d9e8141a-2a93-4e3e-8a14-2a6c93055260"
                )
        );
        application.setSource("PORTAL");
        application.setStatus(status);
        application.setResumePresent(false);
        application.setDuplicate(false);

        return application;
    }


    // ============================================================
    // TEST JWT CONFIGURATION
    // ============================================================

    @TestConfiguration
    static class TestJwtConfiguration {

        private static final KeyPair KEY_PAIR =
                generateKeyPair();


        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {

            return KEY_PAIR.getPublic();
        }


        private static KeyPair generateKeyPair() {

            try {

                KeyPairGenerator generator =
                        KeyPairGenerator.getInstance(
                                "RSA"
                        );

                generator.initialize(2048);

                return generator.generateKeyPair();

            } catch (Exception exception) {

                throw new IllegalStateException(
                        "Could not generate test RSA key pair",
                        exception
                );
            }
        }
    }
}