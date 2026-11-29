package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.AssignRecruiterRequest;
import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Candidate-portal accounts (userType CANDIDATE) against job-service's /api
 * surface, through the real security filter chain and the Testcontainers
 * database: nothing at all, not even with a role mistakenly granted staff
 * permissions. A candidate's application page gets the candidate-safe job view
 * through application-service and /internal (InternalCandidateJobViewTest).
 */
@SpringBootTest
class CandidateJobAccessTest {

    private static final String TENANT = "tenant-candidate-access";
    private static final String OTHER_TENANT = "tenant-candidate-access-other";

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

    private MockMvc mockMvc;
    private String jobId;

    @BeforeEach
    void setUp() throws Exception {
        jobApprovalHistoryRepository.deleteAll();
        jobStatusHistoryRepository.deleteAll();
        jobDistributionRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
        jobId = createJob(TENANT);
        AssignRecruiterRequest assign = new AssignRecruiterRequest();
        assign.setRecruiterUserId(21);
        mockMvc.perform(post("/api/v1/jobs/{jobId}/recruiters", jobId)
                        .cookie(cookie(adminToken(TENANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(assign)))
                .andExpect(status().isCreated());
    }

    // ---------- tokens ----------

    private static String candidateToken(String tenant) {
        return TestJwtIssuer.accessToken(900, "applicant", "CANDIDATE", tenant, Set.of("candidate_portal.view"));
    }

    /** A candidate account whose role was mistakenly granted every staff permission. */
    private static String overGrantedCandidateToken(String tenant) {
        return TestJwtIssuer.accessToken(902, "applicant3", "CANDIDATE", tenant,
                Set.of("job.manage", "candidate.view", "analytics.view", "candidate_portal.view"));
    }

    /** Admin-tier staff: every permission the job endpoints check. */
    private static String adminToken(String tenant) {
        return TestJwtIssuer.accessToken(1, "admin-user", "MANAGEMENT", tenant,
                Set.of("job.manage", "candidate.view", "analytics.view", "candidate_portal.view"));
    }

    /** Ordinary staff: no job.manage, yet allowed to read requisitions. */
    private static String recruiterToken(String tenant) {
        return TestJwtIssuer.accessToken(21, "recruiter-user", "RECRUITER", tenant,
                Set.of("candidate.view", "candidate.screen", "candidate_portal.view"));
    }

    private static Cookie cookie(String token) {
        return new Cookie("auth_access", token);
    }

    private String createJob(String tenant) throws Exception {
        var result = mockMvc.perform(post("/api/v1/jobs")
                        .cookie(cookie(adminToken(tenant)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validJob())))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    private static CreateJobRequest validJob() {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build and maintain backend services");
        request.setResponsibilities("Own the job APIs");
        request.setMustHave("Java");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.HYBRID);
        request.setLocation("Chennai");
        request.setNumberOfPositions(3);
        request.setHiringManagerUserId(5);
        request.setClient("Confidential Client Ltd");
        request.setDepartment("Platform");
        request.setMinSalary(new BigDecimal("1200000"));
        request.setMaxSalary(new BigDecimal("1800000"));
        request.setCurrency("INR");
        request.setShiftTimings("General");
        request.setMinExperienceYears((short) 3);
        request.setMaxExperienceYears((short) 6);
        return request;
    }

    // ---------- job detail: no candidate reads any job directly ----------

    @Test
    void candidate_cannotReadAJobDirectly_ownTenantsUnrelatedOrForeign() throws Exception {
        String foreignJob = createJob(OTHER_TENANT);

        for (String id : new String[]{jobId, UUID.randomUUID().toString(), foreignJob}) {
            mockMvc.perform(get("/api/v1/jobs/{jobId}", id).cookie(cookie(candidateToken(TENANT))))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"))
                    .andExpect(jsonPath("$.title").doesNotExist())
                    .andExpect(jsonPath("$.minSalary").doesNotExist());
        }
    }

    @Test
    void candidateUserType_isMatchedCaseInsensitively() throws Exception {
        String lowerCase = TestJwtIssuer.accessToken(901, "applicant2", "candidate", TENANT,
                Set.of("candidate_portal.view", "job.manage"));

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(cookie(lowerCase)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/jobs").cookie(cookie(lowerCase)))
                .andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/v1/jobs/{jobId}", jobId).cookie(cookie(lowerCase)))
                .andExpect(status().isForbidden());
    }

    // ---------- every read is staff-only ----------

    @ParameterizedTest(name = "candidate GET {0} -> 403")
    @CsvSource({
            "/api/v1/jobs",
            "/api/v1/jobs?status=ACTIVE",
            "/api/v1/jobs/{id}",
            "/api/v1/jobs/{id}/role",
            "/api/v1/jobs/{id}/report",
            "/api/v1/jobs/{id}/recruiters",
            "/api/v1/jobs/{id}/versions",
            "/api/v1/jobs/{id}/versions/1",
            "/api/v1/jobs/{id}/approval-history",
            "/api/v1/jobs/{id}/distributions",
            "/api/v1/analytics/requirements-report"
    })
    void candidate_isForbiddenFromStaffReads(String path) throws Exception {
        for (String token : new String[]{candidateToken(TENANT), overGrantedCandidateToken(TENANT)}) {
            mockMvc.perform(get(path.replace("{id}", jobId)).cookie(cookie(token)))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        }
    }

    // ---------- writes: refused to candidates, even with job.manage ----------

    @ParameterizedTest(name = "candidate {0} {1} -> 403")
    @CsvSource(delimiter = '|', value = {
            "POST   | /api/v1/jobs                                  | VALID_JOB",
            "PUT    | /api/v1/jobs/{id}                             | VALID_JOB",
            "PATCH  | /api/v1/jobs/{id}/status                      | {\"status\":\"HOLD\"}",
            "POST   | /api/v1/jobs/{id}/reopen                      | {}",
            "DELETE | /api/v1/jobs/{id}                             | ",
            "POST   | /api/v1/jobs/{id}/recruiters                  | {\"recruiterUserId\":7}",
            "DELETE | /api/v1/jobs/{id}/recruiters/21               | ",
            "POST   | /api/v1/jobs/{id}/distributions/publish       | {\"channels\":[\"HAN_CAREERS\"]}",
            "POST   | /api/v1/jobs/{id}/distributions/withdraw      | {\"channels\":[\"HAN_CAREERS\"]}"
    })
    void candidate_isForbiddenFromEveryWrite(String method, String path, String body) throws Exception {
        // A valid body, so the 403 is the authorization decision, not a 400 from validation.
        if ("VALID_JOB".equals(body)) {
            body = objectMapper.writeValueAsString(validJob());
        }
        for (String token : new String[]{candidateToken(TENANT), overGrantedCandidateToken(TENANT)}) {
            var call = request(HttpMethod.valueOf(method), path.replace("{id}", jobId))
                    .cookie(cookie(token))
                    .contentType(MediaType.APPLICATION_JSON);
            if (body != null) {
                call.content(body);
            }
            mockMvc.perform(call)
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        }

        // Nothing changed: still one job, ACTIVE, unedited, with its one recruiter.
        assertThat(jobRepository.count()).isEqualTo(1);
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(cookie(adminToken(TENANT))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.title").value("Backend Engineer"))
                .andExpect(jsonPath("$.recruiters.length()").value(1));
    }

    @Test
    void staffWithJobManage_stillWrites() throws Exception {
        // createJob and assignRecruiter in setUp are staff writes too.
        CreateJobRequest edit = validJob();
        edit.setTitle("Senior Backend Engineer");
        mockMvc.perform(put("/api/v1/jobs/{jobId}", jobId)
                        .cookie(cookie(adminToken(TENANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(edit)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Senior Backend Engineer"));
        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(cookie(adminToken(TENANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"HOLD\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("HOLD"));
        mockMvc.perform(delete("/api/v1/jobs/{jobId}/recruiters/21", jobId).cookie(cookie(adminToken(TENANT))))
                .andExpect(status().is2xxSuccessful());
    }

    @Test
    void staffWithoutJobManage_isStillRefusedWrites() throws Exception {
        mockMvc.perform(patch("/api/v1/jobs/{jobId}/status", jobId)
                        .cookie(cookie(recruiterToken(TENANT)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"status\":\"HOLD\"}"))
                .andExpect(status().isForbidden());
    }

    // ---------- staff behaviour is unchanged ----------

    @Test
    void staffWithoutJobManage_stillReadsTheFullJobAndItsInternals() throws Exception {
        String recruiter = recruiterToken(TENANT);

        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(cookie(recruiter)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.minSalary").value(1200000))
                .andExpect(jsonPath("$.maxSalary").value(1800000))
                .andExpect(jsonPath("$.currency").value("INR"))
                .andExpect(jsonPath("$.hiringManagerUserId").value(5))
                .andExpect(jsonPath("$.client").value("Confidential Client Ltd"))
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.recruiters[0].recruiterUserId").value(21));

        for (String path : new String[]{"/api/v1/jobs", "/api/v1/jobs/{id}/role", "/api/v1/jobs/{id}/recruiters",
                "/api/v1/jobs/{id}/versions", "/api/v1/jobs/{id}/versions/1", "/api/v1/jobs/{id}/approval-history",
                "/api/v1/jobs/{id}/distributions", "/api/v1/jobs/{id}/report"}) {
            mockMvc.perform(get(path.replace("{id}", jobId)).cookie(cookie(recruiter)))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void staff_tenantIsolationIsUnchanged() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{jobId}", jobId).cookie(cookie(recruiterToken(OTHER_TENANT))))
                .andExpect(status().isNotFound());
    }

    // ---------- unauthenticated behaviour is unchanged ----------

    @ParameterizedTest(name = "no token GET {0} -> 401")
    @CsvSource({"/api/v1/jobs", "/api/v1/jobs/{id}", "/api/v1/jobs/{id}/recruiters"})
    void unauthenticatedRequests_stillGet401(String path) throws Exception {
        mockMvc.perform(get(path.replace("{id}", jobId)))
                .andExpect(status().isUnauthorized());
    }
}
