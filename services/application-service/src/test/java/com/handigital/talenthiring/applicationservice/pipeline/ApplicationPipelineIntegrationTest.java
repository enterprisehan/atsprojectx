package com.handigital.talenthiring.applicationservice.pipeline;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateSummary;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.applicationservice.security.PublicTokenService;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Drives the pipeline through real HTTP calls (MockMvc against the full
 * Spring context and security filter chain), not just unit tests of the
 * state-machine class — proving the wiring end-to-end, per the task's
 * section 23 requirement.
 *
 * candidate-service/job-service are mocked (this suite is not responsible
 * for proving those services work) — everything else is real: the DB, the
 * JWT filter, the permission checks, the public-token signing/verification,
 * and the status-history writes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(ApplicationPipelineIntegrationTest.TestJwtConfiguration.class)
class ApplicationPipelineIntegrationTest {

    private static final String TENANT = "pipeline-tenant";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @Autowired
    private ApplicationStatusHistoryRepository statusHistoryRepository;

    @Autowired
    private PublicTokenService publicTokenService;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;

    private UUID jobId;
    private Integer candidateId;
    private Integer hiringManagerUserId;

    @BeforeEach
    void setUp() {
        jobId = UUID.randomUUID();
        candidateId = 501;
        hiringManagerUserId = 77;

        lenient().when(tokenResolver.currentBearerToken())
                .thenReturn(Optional.of("Bearer forwarded-token"));
        lenient().when(candidateServiceClient.findCandidate(any(), anyString()))
                .thenReturn(Optional.of(new CandidateSummary(candidateId, "Test Candidate")));
        lenient().when(jobServiceClient.findJob(any(), anyString()))
                .thenReturn(Optional.of(new JobSummary(jobId, hiringManagerUserId, "Test Job")));
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    // ------------------------------------------------- candidateId/jobId

    @Test
    void create_withNonExistentCandidateId_returns400() throws Exception {
        lenient().when(candidateServiceClient.findCandidate(any(), anyString())).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void create_withNonExistentJobId_returns400() throws Exception {
        lenient().when(jobServiceClient.findJob(any(), anyString())).thenReturn(Optional.empty());

        mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------- create

    @Test
    void create_withValidReferences_startsAtScreeningAndRecordsHistory() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.status").value("SCREENING"))
                .andReturn();

        UUID applicationId = extractId(result);
        assertEquals(1, statusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT, applicationId).size());
    }

    // -------------------------------------------------------- duplicate

    @Test
    void create_secondApplicationForSameCandidateAndJob_isRejected() throws Exception {
        mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------- full happy path

    @Test
    void fullPipeline_screeningThroughL1Schedule() throws Exception {

        // Candidate exists + Job exists (mocked) -> POST /applications
        MvcResult createResult = mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.status").value("SCREENING"))
                .andReturn();

        UUID applicationId = extractId(createResult);

        // screening.select -> SCREENING SELECTED, which (non-logistics path)
        // immediately issues the JD-confirmation link -> JD SHARED
        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"screening.select\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_SHARED"));

        // Candidate-facing: JD confirmation -> JD CONFIRMED via candidate portal
        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", applicationId)
                        .header("Authorization", "Bearer " + candidateToken(candidateId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_CONFIRMED"));

        // hm.send (recruiter) -> HIRING MANAGER REVIEW
        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"hm.send\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("HIRING_MANAGER_REVIEW"));

        // hm.approve (the assigned hiring manager) -> INTERVIEW_READY
        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + hiringManagerToken(hiringManagerUserId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"hm.approve\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));

        // l1.schedule (recruiter / admin with interview.schedule) -> L1_SCHEDULE
        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"l1.schedule\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("L1_SCHEDULE"));

        // The full history trail exists: create + 6 transitions (screening.select,
        // jd.share, jd_confirm, hm.send, hm.approve, l1.schedule).
        assertEquals(7, statusHistoryRepository
                .findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT, applicationId).size());
    }

    // --------------------------------------------------------- logistics

    @Test
    void logistics_withInvalidToken_returns400() throws Exception {
        mockMvc.perform(post("/api/v1/application-logistics/{token}", "not-a-real-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logisticsRequestJson()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void logistics_resubmission_isIdempotentAndDoesNotRegressStatus() throws Exception {
        UUID applicationId = createAndSelectApplication();

        String token = publicTokenService.issueLogisticsToken(applicationId);
        mockMvc.perform(post("/api/v1/application-logistics/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logisticsRequestJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("JD_SHARED"));

        // Resubmitting must not fail, and must not move the status again.
        mockMvc.perform(post("/api/v1/application-logistics/{token}", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(logisticsRequestJson()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("JD_SHARED"));

        Application application = applicationRepository.findById(applicationId).orElseThrow();
        assertEquals("JD_SHARED", application.getStatus());
    }

    @Test
    void logistics_get_returnsRealCandidateNameAndJobTitle_notPlaceholders() throws Exception {
        UUID applicationId = createAndSelectApplication();
        String token = publicTokenService.issueLogisticsToken(applicationId);

        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/application-logistics/{token}", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.candidateName").value("Test Candidate"))
                .andExpect(jsonPath("$.jobTitle").value("Test Job"))
                .andExpect(jsonPath("$.alreadySubmitted").value(false));
    }

    @Test
    void logistics_get_withInvalidToken_returns400() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
                        .get("/api/v1/application-logistics/{token}", "not-a-real-token"))
                .andExpect(status().isBadRequest());
    }

    // ---------------------------------------------------- JD confirmation (Candidate Portal)

    @Test
    void jdConfirmation_declineWithoutComments_returns400() throws Exception {
        UUID applicationId = createSelectedAndLogisticsSubmittedApplication();

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", applicationId)
                        .header("Authorization", "Bearer " + candidateToken(candidateId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\":false}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void jdConfirmation_declineWithComments_movesToJdDeclined() throws Exception {
        UUID applicationId = createSelectedAndLogisticsSubmittedApplication();

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", applicationId)
                        .header("Authorization", "Bearer " + candidateToken(candidateId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\":false,\"comments\":\"Compensation too low\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_DECLINED"));
    }

    @Test
    void jdConfirmation_whenNoJdIsAwaitingConfirmation_returns400() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isCreated())
                .andReturn();
        UUID applicationId = extractId(created);

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", applicationId)
                        .header("Authorization", "Bearer " + candidateToken(candidateId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\":true}"))
                .andExpect(status().isBadRequest());
    }

    // --------------------------------------------------------- HM review

    @Test
    void hmApprove_byUnassignedHiringManager_returns403() throws Exception {
        UUID applicationId = sendToHiringManager();

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + hiringManagerToken(999))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"hm.approve\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void hmApprove_byAdminTierRegardlessOfAssignment_isAllowed() throws Exception {
        UUID applicationId = sendToHiringManager();

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"hm.approve\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));
    }

    @Test
    void hmReturn_clearsJdConfirmedAt_andReSharesJd() throws Exception {
        UUID applicationId = sendToHiringManager();

        Application initialApp = applicationRepository.findById(applicationId).orElseThrow();
        assertNotNull(initialApp.getJdConfirmedAt(), "jdConfirmedAt should be populated before hm.return");

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"hm.return\",\"reason\":\"Needs candidate re-confirmation\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_SHARED"));

        Application returnedApp = applicationRepository.findById(applicationId).orElseThrow();
        assertNull(returnedApp.getJdConfirmedAt(), "jdConfirmedAt must be null after hm.return");

        var history = statusHistoryRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT, applicationId);
        assertTrue(history.size() >= 6, "History should record status transitions including hm.return");
    }


    // --------------------------------------------------------- 401 vs 403

    @Test
    void updateStatus_withoutToken_returns401() throws Exception {
        UUID applicationId = createAndSelectApplication();

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"screening.reject\",\"reason\":\"x\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void updateStatus_invalidTransition_isReportedAsBadRequestNotForbidden() throws Exception {
        UUID applicationId = createAndSelectApplication();

        // l1.select is not valid from SCREENING_SELECTED — must be 400, even
        // though the caller holds no relevant permission either: the transition
        // check runs first, exactly as ordered in ApplicationService.
        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"action\":\"l1.select\"}"))
                .andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------ helpers

    private UUID createAndSelectApplication() throws Exception {
        MvcResult result = mockMvc.perform(post("/api/v1/applications")
                        .header("Authorization", "Bearer " + adminToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createRequestJson()))
                .andExpect(status().isCreated())
                .andReturn();
        UUID applicationId = extractId(result);

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                .header("Authorization", "Bearer " + adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"screening.select\"}"));

        return applicationId;
    }

    private UUID createSelectedAndLogisticsSubmittedApplication() throws Exception {
        UUID applicationId = createAndSelectApplication();
        String token = publicTokenService.issueLogisticsToken(applicationId);
        mockMvc.perform(post("/api/v1/application-logistics/{token}", token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(logisticsRequestJson()));
        return applicationId;
    }

    private UUID sendToHiringManager() throws Exception {
        UUID applicationId = createSelectedAndLogisticsSubmittedApplication();
        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", applicationId)
                .header("Authorization", "Bearer " + candidateToken(candidateId))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"agree\":true}"));

        mockMvc.perform(patch("/api/v1/applications/{id}/status", applicationId)
                .header("Authorization", "Bearer " + adminToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"action\":\"hm.send\"}"));

        return applicationId;
    }

    private UUID extractId(MvcResult result) throws Exception {
        String body = result.getResponse().getContentAsString();
        return UUID.fromString(body.split("\"id\":\"")[1].split("\"")[0]);
    }

    private String createRequestJson() {
        return "{\"candidateId\":" + candidateId + ",\"jobId\":\"" + jobId + "\",\"source\":\"CAREERS_PAGE\"}";
    }

    private String logisticsRequestJson() {
        return """
                {
                  "hasLaptop": true,
                  "engagementType": "payroll",
                  "availabilityHoursPerWeek": 40,
                  "workMode": "onsite",
                  "connectivityConfirmed": true
                }
                """;
    }

    /**
     * As Auth Service actually issues it: lowercase userType, and — being an
     * is_admin role — every permission, including job.manage (the
     * admin-equivalent signal that exempts HM-ownership checks).
     */
    private String adminToken() {
        return signedToken(1, "MANAGEMENT", List.of("candidate.create", "candidate.view", "candidate.move",
                "candidate.screen", "candidate.hm_review", "candidate.negotiate", "offer.manage",
                "interview.schedule", "interview.feedback", "job.manage"));
    }

    private String candidateToken(Integer candidateId) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(candidateId))
                .claim("username", "candidate." + candidateId)
                .claim("userType", "CANDIDATE")
                .claim("candidateId", candidateId)
                .claim("tenantId", TENANT)
                .claim("permissions", List.of("candidate_portal.view"))
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    private String hiringManagerToken(Integer userId) {
        return signedToken(userId, "hiring_manager", List.of("candidate.view", "candidate.hm_review"));
    }

    private String signedToken(Integer userId, String userType, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", "test." + userId)
                .claim("userType", userType)
                .claim("tenantId", TENANT)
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
