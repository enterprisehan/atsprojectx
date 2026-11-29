package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.*;
import com.handigital.talenthiring.jobservice.entity.ApprovalAction;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.JobApprovalHistory;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.JobStatusAction;
import com.handigital.talenthiring.jobservice.entity.JobStatusHistory;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobDistributionRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobStatusHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * Full integration test — real DB, real Spring Security filter chain
 * ({@code webAppContextSetup(...).apply(springSecurity())}, not
 * {@code standaloneSetup}) so every request is authenticated/authorized the
 * same way a real caller would be: via a signed Auth Service access token,
 * never via {@code X-Tenant-Id}/{@code X-User-Id} headers (which job-service
 * no longer reads at all).
 */
@SpringBootTest
class JobControllerTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private MockMvc mockMvc;

    private final JsonMapper objectMapper = new JsonMapper();

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private JobRepository jobRepository;

    @Autowired
    private JobRecruiterRepository jobRecruiterRepository;

    @Autowired
    private JobVersionRepository jobVersionRepository;

    @Autowired
    private JobApprovalHistoryRepository jobApprovalHistoryRepository;

    @Autowired
    private JobStatusHistoryRepository jobStatusHistoryRepository;

    @Autowired
    private JobDistributionRepository jobDistributionRepository;

    @BeforeEach
    void setUp() {

        jobApprovalHistoryRepository.deleteAll();
        jobStatusHistoryRepository.deleteAll();
        jobDistributionRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();

        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();
    }

    // ---------- token helpers ----------

    /** management: admin-tier (ALL_PERMS), so it still carries the retired job.approve. */
    private String adminToken(String tenantId, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "admin-user", "management", tenantId,
                Set.of("job.manage", "job.approve", "candidate.view"));
    }

    /** hiring_manager: job.approve (now unused by job-service) but never job.manage. */
    private String hiringManagerToken(String tenantId, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "hm-user", "hiring_manager", tenantId,
                Set.of("job.approve", "candidate.view"));
    }

    /** recruiter: per the canonical RBAC matrix, holds neither job.manage nor job.approve. */
    private String recruiterToken(String tenantId, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "recruiter-user", "recruiter", tenantId,
                Set.of("candidate.view", "candidate.screen"));
    }

    private Cookie authCookie(String token) {
        return new Cookie("auth_access", token);
    }

    private String createJob(String tenantId, CreateJobRequest request) throws Exception {

        var result = mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(tenantId, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andReturn();

        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    private CreateJobRequest sampleCreateRequest() {

        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build and maintain backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(1);
        request.setHiringManagerUserId(5);
        request.setClient("Acme Corp");

        return request;
    }

    // ---------- security: authentication ----------

    @Test
    void createJob_withoutAnyToken_shouldReturnUnauthorized() throws Exception {

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(sampleCreateRequest()))
                )
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("AUTH_ERROR"));
    }

    @Test
    void getJob_withoutAnyToken_shouldReturnUnauthorized() throws Exception {

        mockMvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anyEndpoint_withMalformedJwt_shouldReturnUnauthorized() throws Exception {

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie("not-a-real-jwt")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anyEndpoint_withTamperedJwt_shouldReturnUnauthorized() throws Exception {

        String token = adminToken(TENANT_A, 1);
        String tampered = token.substring(0, token.length() - 4) + "abcd";

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(tampered)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anyEndpoint_withExpiredJwt_shouldReturnUnauthorized() throws Exception {

        String expired = TestJwtIssuer.expiredAccessToken(1, "admin-user", "management", TENANT_A,
                Set.of("job.manage"));

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(expired)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anyEndpoint_withRefreshTokenInsteadOfAccessToken_shouldReturnUnauthorized() throws Exception {

        String refresh = TestJwtIssuer.refreshToken(1, TENANT_A);

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(refresh)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void bearerHeader_isAcceptedAsAnAlternativeToTheCookie() throws Exception {

        mockMvc.perform(get("/api/v1/jobs")
                        .header("Authorization", "Bearer " + adminToken(TENANT_A, 1)))
                .andExpect(status().isOk());
    }

    // ---------- security: forged headers are never trusted ----------

    @Test
    void forgedTenantHeader_isIgnored_tenantStillComesFromJwt() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        // A caller authenticated for tenant-a tries to read a tenant-a job while
        // also sending a forged X-Tenant-Id claiming to be tenant-b. The header
        // must have zero effect — the job is still found under the JWT's own
        // tenant (tenant-a).
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .header("X-Tenant-Id", TENANT_B))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tenantId").value(TENANT_A));
    }

    @Test
    void forgedUserIdHeader_isIgnored_actorStillComesFromJwt() throws Exception {

        // JWT says userId=1; a forged X-User-Id header claims to be user 999.
        // The persisted actor must be 1 (from the JWT), never 999.
        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .header("X-User-Id", "999")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(sampleCreateRequest()))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdByUserId").value(1));
    }

    @Test
    void crossTenantJwt_cannotReadAnotherTenantsJob_returns404NotForbidden() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        // A real, validly-signed token for tenant-b (not a forged header) —
        // the job must be invisible, reported as not-found (never leaking
        // that a job with this id exists in another tenant).
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());
    }

    // ---------- security: authorization (permission-gated actions) ----------

    @Test
    void createJob_asRecruiterWithoutJobManage_shouldReturnForbidden() throws Exception {

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(recruiterToken(TENANT_A, 2)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(sampleCreateRequest()))
                )
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void retiredApprovalActions_areNoLongerAvailable_andChangeNothing() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        for (String action : List.of("submit-for-approval", "approve", "request-changes")) {
            mockMvc.perform(post("/api/v1/jobs/{jobId}/" + action, jobId)
                            .cookie(authCookie(adminToken(TENANT_A, 1)))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"notes\":\"x\",\"reason\":\"x\"}"))
                    .andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.error").value("NOT_FOUND"));
        }

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertTrue(jobApprovalHistoryRepository.findAll().isEmpty());
        assertEquals(1, historyOf(jobId).size());
    }

    @Test
    void hiringManagerWithOnlyJobApprove_cannotChangeJobStatus() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(authCookie(hiringManagerToken(TENANT_A, 9)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("HOLD", null)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void archive_asRecruiterWithoutJobManage_shouldReturnForbidden() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2))))
                .andExpect(status().isForbidden());
    }

    @Test
    void assignRecruiter_asRecruiterWithoutJobManage_shouldReturnForbidden() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        AssignRecruiterRequest assign = new AssignRecruiterRequest();
        assign.setRecruiterUserId(11);

        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assign)))
                .andExpect(status().isForbidden());
    }

    @Test
    void reads_areAllowedForAnyAuthenticatedRole_regardlessOfPermissions() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        // Recruiter holds neither job.manage nor job.approve, but reads
        // (list requirements) require only authentication, matching Python.
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2))))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(recruiterToken(TENANT_A, 2))))
                .andExpect(status().isOk());
    }

    // ---------- creation ----------

    @Test
    void createJob_returnsThePersistedActiveJob_recordsCreation_andDistributesNothing() throws Exception {

        var result = mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(sampleCreateRequest()))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Backend Engineer"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.activatedAt").exists())
                .andExpect(jsonPath("$.publishedAt").doesNotExist())
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.hiringManagerUserId").value(5))
                .andExpect(jsonPath("$.createdByUserId").value(1))
                .andReturn();
        String jobId = objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();

        // What was persisted, not just what was returned.
        assertEquals(JobStatus.ACTIVE,
                jobRepository.findByIdAndTenantId(UUID.fromString(jobId), TENANT_A).orElseThrow().getStatus());

        List<JobStatusHistory> history = historyOf(jobId);
        assertEquals(1, history.size());
        assertEquals(JobStatusAction.CREATED, history.get(0).getAction());
        assertNull(history.get(0).getPreviousStatus());
        assertEquals("ACTIVE", history.get(0).getNewStatus());
        assertEquals(1, history.get(0).getChangedByUserId());
        assertEquals(TENANT_A, history.get(0).getTenantId());

        // ACTIVE is internal only: no channel is claimed as published.
        assertTrue(jobDistributionRepository.findByTenantIdAndJobId(TENANT_A, UUID.fromString(jobId)).isEmpty());
        mockMvc.perform(get("/api/v1/jobs/{jobId}/distributions", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].status").value("NOT_DISTRIBUTED"))
                .andExpect(jsonPath("$.data[1].status").value("NOT_DISTRIBUTED"));
    }

    @Test
    void createJob_consultantEmploymentType_isStored() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setEmploymentType(EmploymentType.CONSULTANT);

        String jobId = createJob(TENANT_A, request);

        assertEquals(EmploymentType.CONSULTANT,
                jobRepository.findByIdAndTenantId(UUID.fromString(jobId), TENANT_A).orElseThrow().getEmploymentType());
    }

    @Test
    void createJob_consultantWithContractDuration_isRejected() throws Exception {

        // Open question Q2 of the migration plan; the default is no duration for CONSULTANT.
        CreateJobRequest request = sampleCreateRequest();
        request.setEmploymentType(EmploymentType.CONSULTANT);
        request.setContractDurationMonths(6);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void createJob_everyEmploymentType_isStoredAndReturnedUnchanged() throws Exception {

        for (EmploymentType type : EmploymentType.values()) {
            CreateJobRequest request = sampleCreateRequest();
            request.setEmploymentType(type);
            if (type == EmploymentType.FREELANCER) {
                request.setEngagement(validEngagement()); // V19: required for freelancer jobs
            }

            String jobId = createJob(TENANT_A, request);

            assertEquals(type,
                    jobRepository.findByIdAndTenantId(UUID.fromString(jobId), TENANT_A).orElseThrow().getEmploymentType());
            mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.employmentType").value(type.name()));
        }
    }

    @Test
    void createJob_freelancerAndTemporary_stayDistinct() throws Exception {

        CreateJobRequest freelance = sampleCreateRequest();
        freelance.setEmploymentType(EmploymentType.FREELANCER);
        freelance.setEngagement(validEngagement());
        CreateJobRequest temporary = sampleCreateRequest();
        temporary.setEmploymentType(EmploymentType.TEMPORARY);

        String freelanceId = createJob(TENANT_A, freelance);
        String temporaryId = createJob(TENANT_A, temporary);

        assertEquals(EmploymentType.FREELANCER,
                jobRepository.findByIdAndTenantId(UUID.fromString(freelanceId), TENANT_A).orElseThrow().getEmploymentType());
        assertEquals(EmploymentType.TEMPORARY,
                jobRepository.findByIdAndTenantId(UUID.fromString(temporaryId), TENANT_A).orElseThrow().getEmploymentType());

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("employmentType", "FREELANCER"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(freelanceId));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("employmentType", "TEMPORARY"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(temporaryId));
    }

    @Test
    void createJob_freelancerOrTemporaryWithContractDuration_isRejected() throws Exception {

        // contractDurationMonths stays CONTRACT/INTERNSHIP-only (P0 approval).
        for (EmploymentType type : List.of(EmploymentType.FREELANCER, EmploymentType.TEMPORARY)) {
            CreateJobRequest request = sampleCreateRequest();
            request.setEmploymentType(type);
            request.setContractDurationMonths(6);

            mockMvc.perform(
                            post("/api/v1/jobs")
                                    .cookie(authCookie(adminToken(TENANT_A, 1)))
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(objectMapper.writeValueAsString(request))
                    )
                    .andExpect(status().isBadRequest());
        }
    }

    @Test
    void createJob_unknownEmploymentType_isRejected() throws Exception {

        String body = objectMapper.writeValueAsString(sampleCreateRequest())
                .replaceFirst("\"employmentType\":\"[A-Z_]+\"", "\"employmentType\":\"FREELANCE\"");

        mockMvc.perform(post("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isBadRequest());
    }

    @Test
    void updateJob_temporaryToFreelancer_isAReclassificationRecordedAsANewVersion() throws Exception {

        CreateJobRequest create = sampleCreateRequest();
        create.setEmploymentType(EmploymentType.TEMPORARY);
        String jobId = createJob(TENANT_A, create);

        UpdateJobRequest update = updateFrom(create);
        update.setEmploymentType(EmploymentType.FREELANCER);
        update.setEngagement(validEngagement());
        update.setChangeReason("HR reclassification after the TEMPORARY audit");

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 2)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(update))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employmentType").value("FREELANCER"));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/versions/{v}", jobId, 1)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employmentType").value("TEMPORARY"));
        mockMvc.perform(get("/api/v1/jobs/{jobId}/versions/{v}", jobId, 2)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.employmentType").value("FREELANCER"));
    }

    @Test
    void createJob_ignoresAClientSuppliedStatus() throws Exception {

        String body = objectMapper.writeValueAsString(sampleCreateRequest()).replaceFirst("\\{", "{\"status\":\"CLOSED\",");

        mockMvc.perform(post("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void createJob_withoutHiringManager_shouldCreateUnassignedJob() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setHiringManagerUserId(null);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.hiringManagerUserId").doesNotExist());
    }

    @Test
    void createJob_shouldRejectInvalidRequest() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setTitle("");

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void createJob_shouldRejectInvalidSalaryRange() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setMinSalary(new java.math.BigDecimal("100000"));
        request.setMaxSalary(new java.math.BigDecimal("50000"));
        request.setCurrency("USD");

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void createJob_shouldRejectInvalidExperienceRange() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setMinExperienceYears((short) 8);
        request.setMaxExperienceYears((short) 3);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest());
    }

    @Test
    void createJob_shouldPersistSkillsAndInterviewRounds() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setRequiredSkills(List.of("Java", "SQL"));
        request.setPreferredSkills(List.of("Kubernetes"));
        request.setInterviewRounds(List.of("Screening", "Technical", "HM Round"));

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.requiredSkills", containsInAnyOrder("Java", "SQL")))
                .andExpect(jsonPath("$.preferredSkills", containsInAnyOrder("Kubernetes")))
                .andExpect(jsonPath("$.interviewRounds[0]").value("Screening"))
                .andExpect(jsonPath("$.interviewRounds[2]").value("HM Round"));
    }

    // ---------- client ----------

    @Test
    void createJob_shouldPersistAndReturnClient() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setClient("Globex Corporation");

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.client").value("Globex Corporation"));
    }

    @Test
    void createJob_shouldRejectBlankClient() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setClient("");

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void getJob_shouldReturnClient() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setClient("Initech");
        String jobId = createJob(TENANT_A, request);

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client").value("Initech"));
    }

    @Test
    void listJobs_shouldIncludeClientField() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setClient("Umbrella Corp");
        createJob(TENANT_A, request);

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[0].client").value("Umbrella Corp"));
    }

    @Test
    void updateJob_shouldUpdateClient() throws Exception {

        CreateJobRequest create = sampleCreateRequest();
        create.setClient("Old Client");
        String jobId = createJob(TENANT_A, create);

        UpdateJobRequest update = updateFrom(create);
        update.setClient("New Client");

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(update))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client").value("New Client"));
    }

    @Test
    void updateJob_omittingClient_shouldPreserveExistingClient() throws Exception {

        CreateJobRequest create = sampleCreateRequest();
        create.setClient("Persisted Client");
        String jobId = createJob(TENANT_A, create);

        UpdateJobRequest update = updateFrom(create);
        // client left null, simulating an update payload that omits it entirely

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(update))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client").value("Persisted Client"));
    }

    @Test
    void client_isTenantScoped_likeTheRestOfTheJobEntity() throws Exception {

        CreateJobRequest tenantAJob = sampleCreateRequest();
        tenantAJob.setClient("Tenant A Client");
        String jobIdA = createJob(TENANT_A, tenantAJob);

        CreateJobRequest tenantBJob = sampleCreateRequest();
        tenantBJob.setClient("Tenant B Client");
        createJob(TENANT_B, tenantBJob);

        // Tenant B's JWT cannot read tenant A's job (or its client) at all.
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobIdA).cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());

        // Tenant A's own list only ever shows its own client value.
        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].client").value("Tenant A Client"));
    }

    @Test
    void versionSnapshots_shouldCaptureClientAtTheTimeOfEachEdit() throws Exception {

        CreateJobRequest create = sampleCreateRequest();
        create.setClient("Client At Creation");
        String jobId = createJob(TENANT_A, create);

        UpdateJobRequest update = updateFrom(create);
        update.setClient("Client After Update");
        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(update))
                )
                .andExpect(status().isOk());

        // Version 1 (initial creation) must still show the client as it was
        // at creation time, not the later, updated value.
        mockMvc.perform(get("/api/v1/jobs/{jobId}/versions/{v}", jobId, 1)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client").value("Client At Creation"));

        // Version 2 (the update) must show the new client.
        mockMvc.perform(get("/api/v1/jobs/{jobId}/versions/{v}", jobId, 2)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.client").value("Client After Update"));
    }

    // ---------- headcount ----------

    @Test
    void createJob_shouldRejectZeroOrNegativeNumberOfPositions() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setNumberOfPositions(0);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void createJob_shouldRejectMissingNumberOfPositions() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setNumberOfPositions(null);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void createJob_withValidPositiveNumberOfPositions_isPersisted() throws Exception {

        CreateJobRequest request = sampleCreateRequest();
        request.setNumberOfPositions(3);

        mockMvc.perform(
                        post("/api/v1/jobs")
                                .cookie(authCookie(adminToken(TENANT_A, 1)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(request))
                )
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.numberOfPositions").value(3));
    }

    // ---------- get / tenant isolation ----------

    @Test
    void getJob_shouldEnforceTenantIsolation() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());
    }

    @Test
    void getJob_shouldReturn404WhenNotFound() throws Exception {

        mockMvc.perform(get("/api/v1/jobs/{jobId}", UUID.randomUUID()).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isNotFound());
    }

    @Test
    void getRole_shouldReturnJobTitleAsRole() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(get("/api/v1/jobs/{jobId}/role", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("Backend Engineer"));
    }

    // ---------- update / versioning ----------

    @Test
    void updateJob_shouldApplyChangesAndCreateVersionTwo() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        UpdateJobRequest update = new UpdateJobRequest();
        update.setTitle("Senior Backend Engineer");
        update.setDescription("Own the platform");
        update.setEmploymentType(EmploymentType.CONTRACT);
        update.setWorkMode(WorkMode.REMOTE);
        update.setNumberOfPositions(2);
        update.setHiringManagerUserId(5);
        update.setContractDurationMonths(12);
        update.setChangeReason("Scope increased");
        update.setRequiredSkills(List.of("Java", "Kubernetes"));
        update.setPreferredSkills(List.of("Terraform"));

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 2)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(update))
                )
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Senior Backend Engineer"))
                .andExpect(jsonPath("$.employmentType").value("CONTRACT"));

        // Section 8: the version snapshot must preserve BOTH requiredSkills and
        // preferredSkills — previously only preferredSkills was captured.
        mockMvc.perform(get("/api/v1/jobs/{jobId}/versions/{v}", jobId, 2)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Senior Backend Engineer"))
                .andExpect(jsonPath("$.changeReason").value("Scope increased"))
                .andExpect(jsonPath("$.requiredSkills", containsInAnyOrder("Java", "Kubernetes")))
                .andExpect(jsonPath("$.preferredSkills", containsInAnyOrder("Terraform")));
    }

    @Test
    void updateJob_shouldRejectWhenJobIsClosed() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        forceStatus(jobId, TENANT_A, JobStatus.CLOSED);

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 2)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateFrom(sampleCreateRequest())))
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_NOT_EDITABLE"));
    }

    @Test
    void updateJob_shouldRejectWhenJobIsArchived() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        forceStatus(jobId, TENANT_A, JobStatus.ARCHIVED);

        mockMvc.perform(
                        put("/api/v1/jobs/{jobId}", jobId)
                                .cookie(authCookie(adminToken(TENANT_A, 2)))
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(updateFrom(sampleCreateRequest())))
                )
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("JOB_NOT_EDITABLE"));
    }

    // ---------- internal lifecycle: ACTIVE / HOLD / CLOSED ----------

    @Test
    void holdResumeAndClose_followTheLifecycle_andRecordHistoryWithActorAndReason() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        patchStatus(jobId, "HOLD", "Budget freeze", 7)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HOLD"))
                .andExpect(jsonPath("$.closedAt").doesNotExist());

        patchStatus(jobId, "ACTIVE", null, 7)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        patchStatus(jobId, "CLOSED", "Position filled", 8)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"))
                .andExpect(jsonPath("$.closedAt").exists());

        List<JobStatusHistory> history = historyOf(jobId);
        assertEquals(4, history.size());
        assertHistory(history.get(1), JobStatusAction.HOLD, "ACTIVE", "HOLD", "Budget freeze", 7);
        assertHistory(history.get(2), JobStatusAction.RESUME, "HOLD", "ACTIVE", null, 7);
        assertHistory(history.get(3), JobStatusAction.CLOSE, "ACTIVE", "CLOSED", "Position filled", 8);
    }

    @Test
    void holdToClosed_isAllowed() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        patchStatus(jobId, "HOLD", null, 1).andExpect(status().isOk());

        patchStatus(jobId, "CLOSED", null, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));
    }

    @Test
    void closedJob_cannotBeReactivatedThroughPatch_onlyThroughReopen() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        patchStatus(jobId, "CLOSED", null, 1).andExpect(status().isOk());

        patchStatus(jobId, "ACTIVE", null, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATUS_TRANSITION"));
        patchStatus(jobId, "HOLD", null, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATUS_TRANSITION"));

        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 5)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reason\":\"Client extended the requirement\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.closedAt").doesNotExist())
                .andExpect(jsonPath("$.activatedAt").exists());

        assertNull(jobRepository.findByIdAndTenantId(UUID.fromString(jobId), TENANT_A).orElseThrow().getClosedAt());
        List<JobStatusHistory> history = historyOf(jobId);
        assertEquals(3, history.size());
        assertHistory(history.get(2), JobStatusAction.REOPEN, "CLOSED", "ACTIVE",
                "Client extended the requirement", 5);
    }

    @Test
    void reopen_withoutBody_isAccepted() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        patchStatus(jobId, "CLOSED", null, 1).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
    }

    @Test
    void reopen_ofAHeldJob_isRejected_andOfAnActiveJob_isANoOp() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        assertEquals(1, historyOf(jobId).size());

        patchStatus(jobId, "HOLD", null, 1).andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATUS_TRANSITION"));
    }

    @Test
    void reopen_requiresJobManage_andIsTenantScoped() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        patchStatus(jobId, "CLOSED", null, 1).andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(hiringManagerToken(TENANT_A, 9))))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId)
                        .cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());

        assertEquals(JobStatus.CLOSED,
                jobRepository.findByIdAndTenantId(UUID.fromString(jobId), TENANT_A).orElseThrow().getStatus());
    }

    @Test
    void statusChange_requiresJobManage_andIsTenantScoped() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("HOLD", null)))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(authCookie(adminToken(TENANT_B, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("HOLD", null)))
                .andExpect(status().isNotFound());

        assertEquals(1, historyOf(jobId).size());
    }

    @Test
    void repeatingTheCurrentStatus_succeedsWithoutAnotherHistoryRow() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        patchStatus(jobId, "ACTIVE", null, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));
        patchStatus(jobId, "HOLD", null, 1).andExpect(status().isOk());
        patchStatus(jobId, "HOLD", "again", 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HOLD"));
        patchStatus(jobId, "CLOSED", null, 1).andExpect(status().isOk());
        patchStatus(jobId, "CLOSED", null, 1)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CLOSED"));

        assertEquals(3, historyOf(jobId).size()); // CREATED, HOLD, CLOSE
    }

    @Test
    void legacyStatusValues_areRejectedAsMalformed() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        for (String legacy : List.of("PUBLISHED", "ON_HOLD", "DRAFT", "PENDING_APPROVAL", "APPROVED")) {
            patchStatus(jobId, legacy, null, 1)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("MALFORMED_REQUEST_BODY"));
        }
        assertEquals(1, historyOf(jobId).size());
    }

    @Test
    void reasonLongerThanTheLimit_isRejected() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        patchStatus(jobId, "HOLD", "x".repeat(1001), 1)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void archivingIsNotAStatusChange_andArchivedJobsNeverChangeAgain() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        patchStatus(jobId, "ARCHIVED", null, 1)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATUS_TRANSITION"));

        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_A, 3))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));

        for (String target : List.of("ACTIVE", "HOLD", "CLOSED")) {
            patchStatus(jobId, target, null, 1)
                    .andExpect(status().isConflict())
                    .andExpect(jsonPath("$.error").value("INVALID_STATUS_TRANSITION"));
        }
        mockMvc.perform(post("/api/v1/jobs/{jobId}/reopen", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isConflict());

        List<JobStatusHistory> history = historyOf(jobId);
        assertEquals(2, history.size());
        assertHistory(history.get(1), JobStatusAction.ARCHIVE, "ACTIVE", "ARCHIVED", null, 3);
    }

    // ---------- legacy approval history stays readable ----------

    @Test
    void legacyApprovalHistory_withRetiredStatuses_isStillReadable() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());
        UUID id = UUID.fromString(jobId);
        jobApprovalHistoryRepository.saveAndFlush(new JobApprovalHistory(
                TENANT_A, id, ApprovalAction.SUBMITTED, "DRAFT", "PENDING_APPROVAL", null, 42));
        jobApprovalHistoryRepository.saveAndFlush(new JobApprovalHistory(
                TENANT_A, id, ApprovalAction.APPROVED, "PENDING_APPROVAL", "APPROVED", "Looks good", 9));
        jobApprovalHistoryRepository.saveAndFlush(new JobApprovalHistory(
                TENANT_A, id, ApprovalAction.CHANGES_REQUESTED, "PENDING_APPROVAL", "DRAFT", "Salary band", 9));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/approval-history", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content.length()").value(3))
                .andExpect(jsonPath("$.content[*].action",
                        containsInAnyOrder("SUBMITTED", "APPROVED", "CHANGES_REQUESTED")))
                .andExpect(jsonPath("$.content[*].previousStatus",
                        containsInAnyOrder("DRAFT", "PENDING_APPROVAL", "PENDING_APPROVAL")))
                .andExpect(jsonPath("$.content[*].newStatus",
                        containsInAnyOrder("PENDING_APPROVAL", "APPROVED", "DRAFT")))
                .andExpect(jsonPath("$.content[*].actedByUserId", containsInAnyOrder(42, 9, 9)));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/approval-history", jobId)
                        .cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());
    }

    // ---------- recruiters ----------

    @Test
    void recruiters_shouldAssignListAndRemove() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        AssignRecruiterRequest assign = new AssignRecruiterRequest();
        assign.setRecruiterUserId(11);

        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 3)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assign)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.recruiterUserId").value(11));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/recruiters", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));

        mockMvc.perform(delete("/api/v1/jobs/{jobId}/recruiters/{userId}", jobId, 11)
                        .cookie(authCookie(adminToken(TENANT_A, 3))))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/jobs/{jobId}/recruiters", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void recruiters_shouldRejectDuplicateAssignment() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        AssignRecruiterRequest assign = new AssignRecruiterRequest();
        assign.setRecruiterUserId(11);

        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 3)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assign)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 3)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assign)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DUPLICATE_RECRUITER_ASSIGNMENT"));
    }

    // ---------- archive ----------

    @Test
    void archive_shouldSetStatusToArchivedAndBeIdempotent() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));

        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ARCHIVED"));

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk());
    }

    // ---------- listing / filters ----------

    @Test
    void listJobs_shouldFilterByStatusEmploymentTypeAndPaginate() throws Exception {

        String job1 = createJob(TENANT_A, sampleCreateRequest());

        CreateJobRequest contractJob = sampleCreateRequest();
        contractJob.setTitle("Contract QA Engineer");
        contractJob.setEmploymentType(EmploymentType.CONTRACT);
        contractJob.setContractDurationMonths(6);
        String job2 = createJob(TENANT_A, contractJob);

        // Both jobs start ACTIVE; hold one so the status filter has something to exclude.
        patchStatus(job2, "HOLD", null, 1).andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("status", "ACTIVE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(job1))
                .andExpect(jsonPath("$.data.items[0].status").value("ACTIVE"));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("status", "HOLD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(job2));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("status", "PUBLISHED"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("employmentType", "CONTRACT"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("Contract QA Engineer"));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("page", "1").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(1))
                .andExpect(jsonPath("$.data.pages").value(2));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("page", "2").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.pages").value(2));
    }

    @Test
    void listJobs_pageZero_isRejectedAsInvalid() throws Exception {

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("page", "0"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void listJobs_emptyResult_returnsEmptyItemsZeroTotalAndZeroPages() throws Exception {

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("status", "CLOSED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.items").isArray())
                .andExpect(jsonPath("$.data.items.length()").value(0))
                .andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.pages").value(0));
    }

    @Test
    void listJobs_shouldFilterByRecruiter() throws Exception {

        String job1 = createJob(TENANT_A, sampleCreateRequest());
        createJob(TENANT_A, sampleCreateRequest());

        AssignRecruiterRequest assign = new AssignRecruiterRequest();
        assign.setRecruiterUserId(42);
        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", job1)
                .cookie(authCookie(adminToken(TENANT_A, 3)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(assign)));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("recruiterUserId", "42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(job1));
    }

    @Test
    void listJobs_shouldFilterByHiringLevelAndOpenToYears() throws Exception {

        CreateJobRequest fresherJob = sampleCreateRequest();
        fresherJob.setTitle("Junior Engineer");
        fresherJob.setMinExperienceYears((short) 0);
        fresherJob.setMaxExperienceYears((short) 1);
        String fresher = createJob(TENANT_A, fresherJob);

        CreateJobRequest experiencedJob = sampleCreateRequest();
        experiencedJob.setTitle("Staff Engineer");
        experiencedJob.setMinExperienceYears((short) 5);
        experiencedJob.setMaxExperienceYears((short) 10);
        createJob(TENANT_A, experiencedJob);

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("hiringLevel", "fresher"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(fresher));

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("openToYears", "6"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].title").value("Staff Engineer"));
    }

    @Test
    void listJobs_shouldRejectInvalidHiringLevel() throws Exception {

        mockMvc.perform(get("/api/v1/jobs")
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .param("hiringLevel", "senior"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void listJobs_shouldEnforceTenantIsolation() throws Exception {

        createJob(TENANT_A, sampleCreateRequest());
        createJob(TENANT_B, sampleCreateRequest());

        mockMvc.perform(get("/api/v1/jobs").cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1));
    }

    // ---------- status audit trail cannot be forged ----------

    @Test
    void statusHistory_recordsTheJwtActorIdNeverAForgedHeader() throws Exception {

        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 42)))
                        .header("X-User-Id", "1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(statusBody("HOLD", null)))
                .andExpect(status().isOk());

        assertEquals(42, historyOf(jobId).get(1).getChangedByUserId());
    }

    @Test
    void publishDistributions_success_updatesStatusAndReturnsChannels() throws Exception {
        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/distributions/publish", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channels\":[\"HAN_CAREERS\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data[?(@.channel=='HAN_CAREERS')].status").value("PUBLISHED"));

        mockMvc.perform(get("/api/v1/jobs/{jobId}/distributions", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.channel=='HAN_CAREERS')].status").value("PUBLISHED"));
    }

    @Test
    void withdrawDistributions_success_updatesStatusAndReturnsChannels() throws Exception {
        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/distributions/publish", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channels\":[\"HAN_CAREERS\"]}"))
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/distributions/withdraw", jobId)
                        .cookie(authCookie(adminToken(TENANT_A, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channels\":[\"HAN_CAREERS\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data[?(@.channel=='HAN_CAREERS')].status").value("WITHDRAWN"));
    }

    @Test
    void publishDistributions_withoutJobManagePermission_returns403() throws Exception {
        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(post("/api/v1/jobs/{jobId}/distributions/publish", jobId)
                        .cookie(authCookie(recruiterToken(TENANT_A, 2)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"channels\":[\"HAN_CAREERS\"]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void distributions_tenantIsolation_cannotAccessJobFromAnotherTenant() throws Exception {
        String jobId = createJob(TENANT_A, sampleCreateRequest());

        mockMvc.perform(get("/api/v1/jobs/{jobId}/distributions", jobId)
                        .cookie(authCookie(adminToken(TENANT_B, 1))))
                .andExpect(status().isNotFound());
    }

    @Test
    void publicJobDescription_isNoLongerUnauthenticated() throws Exception {
        UUID jobId = UUID.randomUUID();
        mockMvc.perform(get("/api/v1/jobs/{jobId}/public-description", jobId))
                .andExpect(status().isUnauthorized());
    }

    // ---------- helpers ----------

    /** A complete, valid V19 freelancer engagement using the default HOURLY / TIMESHEET options. */
    static com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest validEngagement() {
        return new com.handigital.talenthiring.jobservice.dto.engagement.EngagementRequest(
                "HOURLY", "TIMESHEET", "PROJECT_BASED", List.of("PART_TIME_AVAILABILITY"), 20,
                "Annotate a medical imaging dataset", "10k images, two labels", List.of("Labelled dataset"),
                List.of("98% agreement with the gold set"), List.of(),
                java.time.LocalDate.of(2026, 12, 1), null, true, "4h overlap with IST", null);
    }

    private UpdateJobRequest updateFrom(CreateJobRequest create) {

        UpdateJobRequest update = new UpdateJobRequest();
        update.setTitle(create.getTitle());
        update.setDescription(create.getDescription());
        update.setEmploymentType(create.getEmploymentType());
        update.setWorkMode(create.getWorkMode());
        update.setNumberOfPositions(create.getNumberOfPositions());
        update.setHiringManagerUserId(create.getHiringManagerUserId());

        return update;
    }

    private String statusBody(String status, String reason) {
        return reason == null
                ? "{\"status\":\"" + status + "\"}"
                : "{\"status\":\"" + status + "\",\"reason\":\"" + reason + "\"}";
    }

    private org.springframework.test.web.servlet.ResultActions patchStatus(
            String jobId, String status, String reason, Integer actorUserId) throws Exception {
        return mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                .cookie(authCookie(adminToken(TENANT_A, actorUserId)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(statusBody(status, reason)));
    }

    private List<JobStatusHistory> historyOf(String jobId) {
        return jobStatusHistoryRepository.findByTenantIdAndJobIdOrderByIdAsc(TENANT_A, UUID.fromString(jobId));
    }

    private static void assertHistory(JobStatusHistory row, JobStatusAction action, String from, String to,
                                      String reason, Integer actor) {
        assertEquals(action, row.getAction());
        assertEquals(from, row.getPreviousStatus());
        assertEquals(to, row.getNewStatus());
        assertEquals(reason, row.getReason());
        assertEquals(actor, row.getChangedByUserId());
    }

    private void forceStatus(String jobId, String tenantId, JobStatus status) {

        var job = jobRepository.findByIdAndTenantId(UUID.fromString(jobId), tenantId).orElseThrow();
        job.setStatus(status);
        jobRepository.saveAndFlush(job);
    }
}
