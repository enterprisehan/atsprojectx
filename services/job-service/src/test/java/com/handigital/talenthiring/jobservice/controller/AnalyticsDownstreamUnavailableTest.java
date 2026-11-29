package com.handigital.talenthiring.jobservice.controller;

import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.Job;
import com.handigital.talenthiring.jobservice.entity.WorkMode;
import com.handigital.talenthiring.jobservice.repository.JobApprovalHistoryRepository;
import com.handigital.talenthiring.jobservice.repository.JobRecruiterRepository;
import com.handigital.talenthiring.jobservice.repository.JobRepository;
import com.handigital.talenthiring.jobservice.repository.JobVersionRepository;
import com.handigital.talenthiring.jobservice.security.TestJwtIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.util.Set;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The real clients, unmocked, pointed at the test-only unreachable port
 * (TestDatabaseIsolation): a report whose counts cannot be fetched fails with
 * 502 instead of rendering zeros.
 */
@SpringBootTest
class AnalyticsDownstreamUnavailableTest {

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

    @Test
    void unreachableApplicationService_failsTheReportWith502() throws Exception {
        jobApprovalHistoryRepository.deleteAll();
        jobRecruiterRepository.deleteAll();
        jobVersionRepository.deleteAll();
        jobRepository.deleteAll();
        Job job = new Job("unreachable-tenant", "Process Associate", "Description long enough.",
                EmploymentType.FULL_TIME, WorkMode.ONSITE, 1, 5, 1);
        job.setLocation("Chennai");
        jobRepository.save(job);
        MockMvc mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext).apply(springSecurity()).build();

        String token = TestJwtIssuer.accessToken(1, "boss", "management", "unreachable-tenant",
                Set.of("analytics.view"));

        mockMvc.perform(get("/api/v1/analytics/requirements-report").header("Authorization", "Bearer " + token))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error").value("DOWNSTREAM_UNAVAILABLE"));
    }
}
