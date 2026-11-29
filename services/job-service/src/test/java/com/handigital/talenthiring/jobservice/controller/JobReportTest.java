package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.dto.CreateJobRequest;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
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

import java.util.Set;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * GET /jobs/{id}/report is the ONLY assignment-scoped job read — the Python
 * reference's {@code JobReportService._authorize}, with Java's user-ID
 * relationships (hiringManagerUserId, job_recruiters.recruiter_user_id) in
 * place of Python's username/name matching. Plain list/detail stay open to
 * any authenticated user. Real DB (P0-1 Testcontainers), real security chain.
 */
@SpringBootTest
class JobReportTest {

    private static final String TENANT = "report-tenant";
    private static final String OTHER_TENANT = "report-other-tenant";
    private static final int HM_ID = 5;
    private static final int RECRUITER_A = 21;
    private static final int RECRUITER_B = 22;
    private static final int UNASSIGNED_RECRUITER = 23;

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

    private final JsonMapper objectMapper = new JsonMapper();
    private MockMvc mockMvc;
    private String jobId;

    @BeforeEach
    void setUp() throws Exception {
        jobApprovalHistoryRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();

        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();

        jobId = createJob(TENANT, HM_ID);
        assignRecruiter(TENANT, jobId, RECRUITER_A);
        assignRecruiter(TENANT, jobId, RECRUITER_B);
    }

    // ---------------------------------------------------------------- allowed

    @Test
    void jobManageHolder_canReadTheReport() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(admin(TENANT, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.job.id").value(jobId))
                .andExpect(jsonPath("$.data.job.title").value("Backend Engineer"))
                .andExpect(jsonPath("$.data.job.hiringManagerUserId").value(HM_ID))
                .andExpect(jsonPath("$.data.recruiters[*].recruiterUserId", containsInAnyOrder(RECRUITER_A, RECRUITER_B)));
    }

    @Test
    void assignedHiringManager_canReadTheReport() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(hiringManager(TENANT, HM_ID))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.job.id").value(jobId));
    }

    @Test
    void everyAssignedRecruiter_canReadTheReport() throws Exception {
        for (int recruiter : new int[]{RECRUITER_A, RECRUITER_B}) {
            mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(recruiter(TENANT, recruiter))))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.job.id").value(jobId));
        }
    }

    @Test
    void reportNamesTheSectionsThatAreNotMigrated_insteadOfInventingData() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(admin(TENANT, 1))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unavailable[*].section", hasItem("totals")))
                .andExpect(jsonPath("$.data.unavailable[*].section", hasItem("offers")))
                .andExpect(jsonPath("$.data.unavailable[*].section", hasItem("activity")))
                .andExpect(jsonPath("$.data.totals").doesNotExist())
                .andExpect(jsonPath("$.data.funnel").doesNotExist());
    }

    // ---------------------------------------------------------------- refused

    @Test
    void unassignedRecruiter_isForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(recruiter(TENANT, UNASSIGNED_RECRUITER))))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void aDifferentHiringManager_isForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(hiringManager(TENANT, 99))))
                .andExpect(status().isForbidden());
    }

    @Test
    void unrelatedUserWithoutJobManage_isForbidden() throws Exception {
        String interviewer = TestJwtIssuer.accessToken(77, "interviewer", "interviewer", TENANT,
                Set.of("candidate.view", "interview.feedback"));
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(interviewer)))
                .andExpect(status().isForbidden());
    }

    @Test
    void anotherTenantsJob_isA404_evenForThatJobsOwnIds() throws Exception {
        // Same user IDs as this job's HM / recruiter / an admin — but in another tenant.
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(admin(OTHER_TENANT, 1))))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("JOB_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(hiringManager(OTHER_TENANT, HM_ID))))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId).cookie(cookie(recruiter(OTHER_TENANT, RECRUITER_A))))
                .andExpect(status().isNotFound());
    }

    @Test
    void reportRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/jobs/{id}/report", jobId)).andExpect(status().isUnauthorized());
    }

    // ------------------------------------- plain reads stay unscoped (Python parity)

    @Test
    void plainJobList_isNotRecruiterScoped() throws Exception {
        String otherJob = createJob(TENANT, 88);   // no recruiters, someone else's HM

        mockMvc.perform(get("/api/v1/jobs").cookie(cookie(recruiter(TENANT, UNASSIGNED_RECRUITER))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[*].id", containsInAnyOrder(jobId, otherJob)));
    }

    @Test
    void plainJobDetailAndRole_areNotRecruiterScoped() throws Exception {
        Cookie unassigned = cookie(recruiter(TENANT, UNASSIGNED_RECRUITER));

        mockMvc.perform(get("/api/v1/jobs/{id}", jobId).cookie(unassigned))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(jobId));
        mockMvc.perform(get("/api/v1/jobs/{id}/role", jobId).cookie(unassigned))
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------------------- helpers

    private String createJob(String tenant, Integer hiringManagerUserId) throws Exception {
        CreateJobRequest request = new CreateJobRequest();
        request.setTitle("Backend Engineer");
        request.setDescription("Build and maintain backend services");
        request.setEmploymentType(EmploymentType.FULL_TIME);
        request.setWorkMode(WorkMode.REMOTE);
        request.setNumberOfPositions(1);
        request.setHiringManagerUserId(hiringManagerUserId);
        request.setClient("Acme Corp");

        var result = mockMvc.perform(post("/api/v1/jobs")
                        .cookie(cookie(admin(tenant, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asString();
    }

    private void assignRecruiter(String tenant, String job, int recruiterUserId) throws Exception {
        mockMvc.perform(post("/api/v1/jobs/{id}/recruiters", job)
                        .cookie(cookie(admin(tenant, 1)))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"recruiterUserId\":" + recruiterUserId + "}"))
                .andExpect(status().isCreated());
    }

    private static String admin(String tenant, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "admin-user", "management", tenant,
                Set.of("job.manage", "job.approve", "candidate.view"));
    }

    private static String hiringManager(String tenant, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "hm-user", "hiring_manager", tenant,
                Set.of("job.approve", "candidate.view"));
    }

    private static String recruiter(String tenant, Integer userId) {
        return TestJwtIssuer.accessToken(userId, "recruiter-user", "recruiter", tenant,
                Set.of("candidate.view", "candidate.screen"));
    }

    private static Cookie cookie(String token) {
        return new Cookie("auth_access", token);
    }
}
