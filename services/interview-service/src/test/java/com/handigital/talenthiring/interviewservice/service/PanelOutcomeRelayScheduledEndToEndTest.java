package com.handigital.talenthiring.interviewservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import com.handigital.talenthiring.interviewservice.testsupport.ApplicationServiceProcess;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Nothing here calls the relay: the real schedule delivers a real POST /feedback to a running application-service. */
@EnabledIfSystemProperty(named = ApplicationServiceProcess.JAR_PROPERTY, matches = ".+")
@SpringBootTest(properties = {
        "test-support.relay-schedule=true",
        "interview.outbox.relay.enabled=true",
        "interview.outbox.relay.interval=200ms",
        "interview.outbox.relay.initial-delay=0s",
        "test-support.downstream-stubs=true",
        "application-service.base-url=${test.e2e.scheduled-application-url}",
        "candidate-service.base-url=${test.e2e.scheduled-application-url}",
        "auth-service.base-url=${test.e2e.scheduled-application-url}",
})
@AutoConfigureMockMvc
@DirtiesContext
class PanelOutcomeRelayScheduledEndToEndTest {

    private static final String TENANT = "e2e-scheduled-tenant";
    private static final ApplicationServiceProcess APPLICATION_SERVICE = new ApplicationServiceProcess();

    static {
        System.setProperty("test.e2e.scheduled-application-url", APPLICATION_SERVICE.baseUrl());
    }

    @DynamicPropertySource
    static void signingKey(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.private-key", OutboxTestKeys::privatePem);
    }

    @AfterAll
    static void stopEverything() throws Exception {
        APPLICATION_SERVICE.stopAll();
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void theRealSchedule_deliversARealSubmission() throws Exception {
        APPLICATION_SERVICE.ensureRunning(OutboxTestKeys.publicPem(OutboxTestKeys.KEYS), false);
        JdbcTemplate applicationDb = new JdbcTemplate(new DriverManagerDataSource(APPLICATION_SERVICE.database().getJdbcUrl(),
                APPLICATION_SERVICE.database().getUsername(), APPLICATION_SERVICE.database().getPassword()));
        UUID applicationId = UUID.randomUUID();
        UUID job = UUID.randomUUID();
        applicationDb.update("""
                insert into applications (id, tenant_id, candidate_id, job_id, source, status)
                values (?, ?, 501, ?, 'portal', 'L1_SCHEDULE')
                """, applicationId, TENANT, job);
        OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1);
        Interview fresh = new Interview(TENANT, applicationId, 501, job, 9, "Subject", "L1 Interview",
                InterviewMode.ONLINE, start, start.plusHours(1));
        fresh.addAttendee("panelist@example.com", 21);
        Interview interview = interviewRepository.save(fresh);

        mockMvc.perform(post("/api/v1/interviews/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + TestJwtIssuer.accessToken(21, "panelist", "INTERVIEW_PANELIST",
                                TENANT, Set.of("interview.feedback")))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(new ObjectMapper().writeValueAsString(new SubmitFeedbackRequest(
                                4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE))))
                .andExpect(status().isCreated());

        long deadline = System.nanoTime() + 30_000_000_000L;
        String outbox = "PENDING";
        while (!"DELIVERED".equals(outbox) && System.nanoTime() < deadline) {
            Thread.sleep(200);
            outbox = jdbc.queryForObject("select status from interview_outbox where interview_id = ?", String.class, interview.getId());
        }

        assertEquals("DELIVERED", outbox);
        assertEquals("L1_FEEDBACK", applicationDb.queryForObject("select status from applications where id = ?", String.class, applicationId));
        assertEquals(1, applicationDb.queryForObject(
                "select count(*) from application_status_history where application_id = ?", Integer.class, applicationId));
    }
}
