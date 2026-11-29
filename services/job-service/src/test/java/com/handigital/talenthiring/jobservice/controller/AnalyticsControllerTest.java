package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.jobservice.client.AuthUserLookupClient;
import com.handigital.talenthiring.jobservice.client.JobPipelineSummary;
import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.JobRecruiter;
import com.handigital.talenthiring.jobservice.entity.JobStatus;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.exception.DownstreamDataUnavailableException;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/v1/analytics/requirements-report}: real DB (Testcontainers),
 * real security chain, application-service and auth-service mocked at the
 * client boundary.
 */
@SpringBootTest
class AnalyticsControllerTest {

    private static final String TENANT = "analytics-tenant";
    private static final String OTHER_TENANT = "analytics-other-tenant";
    private static final String URL = "/api/v1/analytics/requirements-report";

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

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;
    @MockitoBean
    private AuthUserLookupClient authUserLookupClient;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        jobApprovalHistoryRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();
    }

    @Test
    void recruiterWithAnalyticsView_seesEveryJobInTheTenant_inSnakeCase_mostRecentlyUpdatedFirst() throws Exception {
        Job older = save(TENANT, "QA Lead", null, 1);
        Job newer = save(TENANT, "Process Associate", 5, 1);
        newer.setStatus(JobStatus.HOLD);
        newer = jobRepository.save(newer); // bump updatedAt
        jobRecruiterRepository.save(new JobRecruiter(TENANT, newer.getId(), 21, 1));
        jobRecruiterRepository.save(new JobRecruiter(TENANT, newer.getId(), 22, 1));
        save(OTHER_TENANT, "Foreign Job", 5, 1);

        when(applicationServiceClient.jobPipelineSummaries(anyString())).thenReturn(List.of(
                new JobPipelineSummary(newer.getId(), 8, 2, 3, 3, 2)));
        when(authUserLookupClient.findNames(anyCollection(), anyString())).thenReturn(Map.of(
                1, "Vikram S", 5, "Meera Iyer", 21, "Asha Rao"));

        // Not assigned to either job: the report is tenant-wide, like Python's.
        String token = TestJwtIssuer.accessToken(99, "other.recruiter", "recruiter", TENANT,
                Set.of("analytics.view", "candidate.view"));

        mockMvc.perform(get(URL).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].id").value(newer.getId().toString()))
                .andExpect(jsonPath("$.data[0].role").value("Process Associate"))
                .andExpect(jsonPath("$.data[0].client").value("Han Digital"))
                .andExpect(jsonPath("$.data[0].department").value("Annotation"))
                .andExpect(jsonPath("$.data[0].hiring_manager").value("Meera Iyer"))
                .andExpect(jsonPath("$.data[0].recruiter").value("Asha Rao, User #22"))
                .andExpect(jsonPath("$.data[0].posted_by").value("Vikram S"))
                .andExpect(jsonPath("$.data[0].job_status").value("HOLD"))
                .andExpect(jsonPath("$.data[0].no_of_positions").value(2))
                .andExpect(jsonPath("$.data[0].date_created").value(LocalDate.now().toString()))
                .andExpect(jsonPath("$.data[0].candidates").value(8))
                .andExpect(jsonPath("$.data[0].in_pipeline").value(2))
                .andExpect(jsonPath("$.data[0].progressed").value(3))
                .andExpect(jsonPath("$.data[0].rejected").value(3))
                .andExpect(jsonPath("$.data[0].hired").value(2))
                .andExpect(jsonPath("$.data[0].hiringManager").doesNotExist())
                .andExpect(jsonPath("$.data[1].id").value(older.getId().toString()))
                .andExpect(jsonPath("$.data[1].hiring_manager").value(""))
                .andExpect(jsonPath("$.data[1].recruiter").value(""))
                .andExpect(jsonPath("$.data[1].candidates").value(0))
                .andExpect(jsonPath("$.data[1].hired").value(0));

        // The caller's own token is what reaches the downstream services.
        verify(applicationServiceClient).jobPipelineSummaries(eq("Bearer " + token));
    }

    @Test
    void tenantWithoutJobs_returnsEmptyList() throws Exception {
        save(OTHER_TENANT, "Foreign Job", 5, 1);

        mockMvc.perform(get(URL).header("Authorization", "Bearer " + analyticsToken(TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void withoutAnalyticsView_isForbidden() throws Exception {
        String token = TestJwtIssuer.accessToken(1, "admin-user", "management", TENANT,
                Set.of("job.manage", "candidate.view"));

        mockMvc.perform(get(URL).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void withoutToken_isUnauthorized() throws Exception {
        mockMvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    @Test
    void applicationServiceFailure_is502_notZeros() throws Exception {
        save(TENANT, "Process Associate", 5, 1);
        when(applicationServiceClient.jobPipelineSummaries(anyString()))
                .thenThrow(new DownstreamDataUnavailableException("application-service down"));

        mockMvc.perform(get(URL).header("Authorization", "Bearer " + analyticsToken(TENANT)))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("DOWNSTREAM_UNAVAILABLE"));
    }

    @Test
    void authServiceFailure_is502_notBlankNames() throws Exception {
        save(TENANT, "Process Associate", 5, 1);
        when(applicationServiceClient.jobPipelineSummaries(anyString())).thenReturn(List.of());
        when(authUserLookupClient.findNames(anyCollection(), anyString()))
                .thenThrow(new DownstreamDataUnavailableException("auth-service down"));

        mockMvc.perform(get(URL).header("Authorization", "Bearer " + analyticsToken(TENANT)))
                .andExpect(status().isBadGateway());
    }

    private static String analyticsToken(String tenant) {
        return TestJwtIssuer.accessToken(1, "boss", "management", tenant, Set.of("analytics.view"));
    }

    private Job save(String tenant, String title, Integer hmId, Integer createdBy) {
        Job job = new Job(tenant, title, "Description long enough for a job.", EmploymentType.FULL_TIME,
                WorkMode.ONSITE, 2, hmId, createdBy);
        job.setClient("Han Digital");
        job.setDepartment("Annotation");
        job.setLocation("Chennai");
        return jobRepository.save(job);
    }
}
