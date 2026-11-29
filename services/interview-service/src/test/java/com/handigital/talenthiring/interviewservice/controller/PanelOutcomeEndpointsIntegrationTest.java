package com.handigital.talenthiring.interviewservice.controller;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.client.JobSummary;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import com.handigital.talenthiring.interviewservice.service.InterviewOutboxStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /{id}/panel-outcome and POST /{id}/panel-outcome/retry: who may use them, and every state they answer in. */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class PanelOutcomeEndpointsIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final Set<String> SCHEDULER = Set.of("interview.schedule", "candidate.view");
    private static final int CREATOR = 9;
    private static final int PANELIST = 21;
    private static final int OUTSIDER = 30;
    private static final int ASSIGNED_HM = 40;
    private final OffsetDateTime start = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, ZoneOffset.ofHoursMinutes(5, 30));

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewOutboxStore store;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private Interview interview;

    @BeforeEach
    void setUp() {
        jdbc.execute("delete from interview_outbox");
        jdbc.execute("delete from interview_feedback");
        jdbc.execute("delete from interview_attendees");
        jdbc.execute("delete from interviews");
        reset(jobServiceClient);
        interview = interview("L1 Interview");
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_A, ASSIGNED_HM)));
    }

    // ------------------------------------------------------------ authorization

    @Test
    void withoutInterviewSchedule_isRefused() throws Exception {
        String panelistOnly = TestJwtIssuer.accessToken(CREATOR, "c", "RECRUITER", TENANT_A, Set.of("interview.feedback"));

        call(get(path(interview)), panelistOnly)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("PERMISSION_DENIED")));
        call(post(path(interview) + "/retry"), panelistOnly).andExpect(status().isForbidden());
    }

    @Test
    void theCreator_mayUseThem_withNoJobLookup() throws Exception {
        call(get(path(interview)), creator()).andExpect(status().isOk());
        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void theTenantWideRoles_mayUseThem() throws Exception {
        for (String role : Set.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER")) {
            call(get(path(interview)), TestJwtIssuer.accessToken(OUTSIDER, "r", role, TENANT_A, SCHEDULER))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void theAssignedHiringManager_mayUseThem() throws Exception {
        call(get(path(interview)), TestJwtIssuer.accessToken(ASSIGNED_HM, "hm", "HIRING_MANAGER", TENANT_A, SCHEDULER))
                .andExpect(status().isOk());
    }

    @Test
    void anotherHiringManager_whoCanSeeTheInterview_gets403() throws Exception {
        call(get(path(interview)), TestJwtIssuer.accessToken(OUTSIDER, "hm", "HIRING_MANAGER", TENANT_A, SCHEDULER))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("PERMISSION_DENIED")));
    }

    @Test
    void aPanelistWithSchedulePermission_gets403_beingOnThePanelGrantsNothing() throws Exception {
        call(post(path(interview) + "/retry"), TestJwtIssuer.accessToken(PANELIST, "p", "RECRUITER", TENANT_A, SCHEDULER))
                .andExpect(status().isForbidden());
    }

    @Test
    void someoneWhoCannotSeeTheInterview_gets404() throws Exception {
        call(get(path(interview)), TestJwtIssuer.accessToken(OUTSIDER, "o", "RECRUITER", TENANT_A, SCHEDULER))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
    }

    @Test
    void anotherTenant_gets404_withNoJobLookup() throws Exception {
        call(get(path(interview)), TestJwtIssuer.accessToken(CREATOR, "c", "RECRUITER", TENANT_B, SCHEDULER))
                .andExpect(status().isNotFound());
        call(post(path(interview) + "/retry"), TestJwtIssuer.accessToken(1, "a", "SYSTEM_ADMIN", TENANT_B, SCHEDULER))
                .andExpect(status().isNotFound());
        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void aJobServiceOutage_is503_neverPermission() throws Exception {
        when(jobServiceClient.findJob(any(), anyString())).thenThrow(new ExternalServiceException("down"));

        call(get(path(interview)), TestJwtIssuer.accessToken(ASSIGNED_HM, "hm", "HIRING_MANAGER", TENANT_A, SCHEDULER))
                .andExpect(status().isServiceUnavailable());
    }

    // ---------------------------------------------------------------- GET states

    @Test
    void get_openInterviewWithNoEvent_isOpen() throws Exception {
        call(get(path(interview)), creator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state", is("OPEN")))
                .andExpect(jsonPath("$.data.eventId", nullValue()));
    }

    @Test
    void get_nonPipelineRound_isNotApplicable() throws Exception {
        call(get(path(interview("Technical"))), creator())
                .andExpect(jsonPath("$.data.state", is("NOT_APPLICABLE")));
    }

    @Test
    void get_closedWithNoOutboxRow_isLegacySynchronized() throws Exception {
        closeByBackfill(interview);

        call(get(path(interview)), creator())
                .andExpect(jsonPath("$.data.state", is("LEGACY_SYNCHRONIZED")));
    }

    @Test
    void get_pendingEvent_showsWhetherItIsInFlight() throws Exception {
        UUID eventId = enqueue(interview);

        call(get(path(interview)), creator())
                .andExpect(jsonPath("$.data.state", is("PENDING")))
                .andExpect(jsonPath("$.data.eventId", is(eventId.toString())))
                .andExpect(jsonPath("$.data.attempts", is(0)))
                .andExpect(jsonPath("$.data.inFlight", is(false)));

        jdbc.update("update interview_outbox set claimed_at = now(), next_attempt_at = now() + interval '2 minutes' where id = ?", eventId);

        call(get(path(interview)), creator())
                .andExpect(jsonPath("$.data.inFlight", is(true)));
    }

    @Test
    void get_failedEvent_showsItsSafeError_andNeverThePayload() throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'FAILED', attempts = 28, last_error = 'HTTP 404' where id = ?", eventId);

        call(get(path(interview)), creator())
                .andExpect(jsonPath("$.data.state", is("FAILED")))
                .andExpect(jsonPath("$.data.lastError", is("HTTP 404")))
                .andExpect(jsonPath("$.data.payload").doesNotExist())
                .andExpect(jsonPath("$.data.tenantId").doesNotExist());
    }

    @Test
    void get_alreadySatisfied_isDistinctFromDelivered() throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'ALREADY_SATISFIED', attempts = 1, satisfied_at = now() where id = ?", eventId);

        call(get(path(interview)), creator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state", is("ALREADY_SATISFIED")))
                .andExpect(jsonPath("$.data.appliedByThisEvent", is(false)))
                .andExpect(jsonPath("$.data.eventId", is(eventId.toString())))
                .andExpect(jsonPath("$.data.satisfiedAt").isNotEmpty())
                .andExpect(jsonPath("$.data.deliveredAt", nullValue()))
                .andExpect(jsonPath("$.data.inFlight", is(false)));
    }

    @Test
    void get_delivered_showsAppliedByThisEvent() throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'DELIVERED', attempts = 1, delivered_at = now() where id = ?", eventId);

        call(get(path(interview)), creator())
                .andExpect(jsonPath("$.data.state", is("DELIVERED")))
                .andExpect(jsonPath("$.data.appliedByThisEvent", is(true)))
                .andExpect(jsonPath("$.data.deliveredAt").isNotEmpty())
                .andExpect(jsonPath("$.data.satisfiedAt", nullValue()));
    }

    @Test
    void get_pendingOrFailed_saysNothingAboutWhichEventApplied() throws Exception {
        UUID eventId = enqueue(interview);
        call(get(path(interview)), creator()).andExpect(jsonPath("$.data.appliedByThisEvent", nullValue()));

        jdbc.update("update interview_outbox set status = 'FAILED' where id = ?", eventId);
        call(get(path(interview)), creator()).andExpect(jsonPath("$.data.appliedByThisEvent", nullValue()));
    }

    // -------------------------------------------------------------------- retry

    @Test
    void retry_failedEvent_requeuesIt_withTheSameIdAndPayload() throws Exception {
        UUID eventId = enqueue(interview);
        String payload = payload(eventId);
        jdbc.update("update interview_outbox set status = 'FAILED', attempts = 28, last_error = 'HTTP 404' where id = ?", eventId);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state", is("PENDING")))
                .andExpect(jsonPath("$.data.eventId", is(eventId.toString())))
                .andExpect(jsonPath("$.data.attempts", is(0)))
                .andExpect(jsonPath("$.data.lastError", nullValue()));

        assertEquals(payload, payload(eventId));
    }

    @Test
    void retry_pendingEvent_is409() throws Exception {
        enqueue(interview);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("ALREADY_PENDING")));
    }

    @Test
    void retry_deliveredEvent_is409() throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'DELIVERED' where id = ?", eventId);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("ALREADY_DELIVERED")));
    }

    @Test
    void retry_alreadySatisfied_is409_andRowUnchanged() throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'ALREADY_SATISFIED', attempts = 1, satisfied_at = now() where id = ?", eventId);
        java.util.Map<String, Object> before = jdbc.queryForMap("select * from interview_outbox where id = ?", eventId);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("ALREADY_SATISFIED")));

        assertEquals(before.toString(), jdbc.queryForMap("select * from interview_outbox where id = ?", eventId).toString());
    }

    @Test
    void retry_isAudited_withTheRequestingUser(CapturedOutput output) throws Exception {
        UUID eventId = enqueue(interview);
        jdbc.update("update interview_outbox set status = 'FAILED' where id = ?", eventId);

        call(post(path(interview) + "/retry"), creator()).andExpect(status().isOk());

        assertTrue(output.getOut().contains("Panel outcome retry queued: interviewId=" + interview.getId()
                + " eventId=" + eventId + " requestedByUserId=" + CREATOR), "the audit line must name who asked");
    }

    @Test
    void aRefusedRetry_isAuditedToo(CapturedOutput output) throws Exception {
        enqueue(interview);

        call(post(path(interview) + "/retry"), creator()).andExpect(status().isConflict());

        assertTrue(output.getOut().contains("Panel outcome retry refused: interviewId=" + interview.getId()
                + " code=ALREADY_PENDING requestedByUserId=" + CREATOR));
    }

    @Test
    void retry_closedWithNoOutboxRow_is409AlreadyAdvanced() throws Exception {
        closeByBackfill(interview);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("ALREADY_ADVANCED")));

        assertEquals(0, jdbc.queryForObject("select count(*) from interview_outbox", Integer.class));
    }

    @Test
    void retry_nonPipelineRound_is409NotApplicable() throws Exception {
        call(post(path(interview("Technical")) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("NOT_APPLICABLE")));
    }

    @Test
    void retry_openInterviewWithNoFeedback_is409NoFeedback() throws Exception {
        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error", is("NO_FEEDBACK")));
    }

    @Test
    void retry_openInterviewWithFeedback_createsTheEvent_andClosesThePanel() throws Exception {
        jdbc.update("""
                insert into interview_feedback (id, tenant_id, interview_id, application_id, candidate_id, creator_user_id,
                                                technical_rating, domain_rating, communication_rating, recommendation,
                                                status_synchronized, sync_status)
                values (gen_random_uuid(), ?, ?, ?, 501, ?, 4, 4, 4, 'HIRE', false, 'FAILED')
                """, TENANT_A, interview.getId(), interview.getApplicationId(), PANELIST);

        call(post(path(interview) + "/retry"), creator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.state", is("PENDING")));

        assertEquals(1, jdbc.queryForObject("select count(*) from interview_outbox", Integer.class));
        assertEquals(1, jdbc.queryForObject(
                "select count(*) from interviews where id = ? and panel_closed_at is not null", Integer.class, interview.getId()));
    }

    // ----------------------------------------------------------------- helpers

    private ResultActions call(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private static String path(Interview target) {
        return "/api/v1/interviews/" + target.getId() + "/panel-outcome";
    }

    private static String creator() {
        return TestJwtIssuer.accessToken(CREATOR, "creator", "RECRUITER", TENANT_A, SCHEDULER);
    }

    private Interview interview(String round) {
        Interview fresh = new Interview(TENANT_A, UUID.randomUUID(), 501, UUID.randomUUID(), CREATOR, "Subject", round,
                InterviewMode.ONLINE, start, start.plusHours(1));
        fresh.addAttendee("panelist@example.com", PANELIST);
        return interviewRepository.save(fresh);
    }

    private void closeByBackfill(Interview target) {
        jdbc.update("update interviews set panel_closed_at = now() where id = ?", target.getId());
    }

    private UUID enqueue(Interview target) {
        transaction.executeWithoutResult(status -> store.closePanelAndEnqueue(target, "l1.feedback", start));
        return jdbc.queryForObject("select id from interview_outbox where interview_id = ?", UUID.class, target.getId());
    }

    private String payload(UUID eventId) {
        return jdbc.queryForObject("select payload::text from interview_outbox where id = ?", String.class, eventId);
    }
}
