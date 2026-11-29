package com.handigital.talenthiring.interviewservice.controller;

import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.ApplicationSummary;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.exception.ApplicationAccessDeniedException;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full stack: real security filter chain + JWTs, real controller/service, real
 * Testcontainers PostgreSQL (TestDatabaseIsolation). Only application-service
 * is mocked.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewControllerIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime DAY = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);

    private static final Set<String> SCHEDULER_PERMS =
            Set.of("interview.schedule", "interview.feedback", "candidate.view");
    private static final Set<String> PANELIST_PERMS =
            Set.of("interview.schedule", "interview.feedback", "candidate.view");

    private static final int RECRUITER_ID = 11;
    private static final int OTHER_RECRUITER_ID = 12;
    private static final int HR_ID = 20;
    private static final int PANELIST_ID = 30;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from interview_attendees");
        jdbcTemplate.update("delete from interview_outbox");
        jdbcTemplate.update("delete from interviews");
    }

    // ---------------------------------------------------------------- CREATE

    @Test
    void create_validRequest_returns201WithResolvedCandidateAndJob() throws Exception {
        String token = recruiterToken();
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(token, onlineBody(applicationId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(notNullValue()))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId").value(501))
                .andExpect(jsonPath("$.data.jobId").value(jobId.toString()))
                .andExpect(jsonPath("$.data.creatorUserId").value(RECRUITER_ID))
                .andExpect(jsonPath("$.data.subject").value("Backend engineer — L1"))
                .andExpect(jsonPath("$.data.round").value("L1 Interview"))
                .andExpect(jsonPath("$.data.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.scheduledAt").value("2026-10-12T10:00:00+05:30"))
                .andExpect(jsonPath("$.data.endAt").value("2026-10-12T11:00:00+05:30"))
                .andExpect(jsonPath("$.data.createdAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.cancelledAt").value(nullValue()));

        verify(applicationServiceClient).findApplication(applicationId, "Bearer " + token);
        assertEquals(1, count("select count(*) from interviews"));
    }

    @Test
    void create_applicationNotFound_returns400AndSavesNothing() throws Exception {
        when(applicationServiceClient.findApplication(eq(applicationId), anyString())).thenReturn(Optional.empty());

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_FOUND"));

        assertEquals(0, count("select count(*) from interviews"));
    }

    @Test
    void create_applicationFromAnotherTenant_isTreatedAsNotFound() throws Exception {
        stubApplication(applicationId, TENANT_B, 501, jobId);

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_FOUND"));

        assertEquals(0, count("select count(*) from interviews"));
    }

    @Test
    void create_applicationServiceUnavailable_returns503() throws Exception {
        when(applicationServiceClient.findApplication(any(), anyString()))
                .thenThrow(new ExternalServiceException("application-service is unavailable"));

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("SERVICE_UNAVAILABLE"));

        assertEquals(0, count("select count(*) from interviews"));
    }

    @Test
    void create_applicationServiceRefusesCaller_returns403() throws Exception {
        when(applicationServiceClient.findApplication(any(), anyString()))
                .thenThrow(new ApplicationAccessDeniedException("no access"));

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void create_invalidRequest_returns400WithDetails_andNeverCallsApplicationService() throws Exception {
        postInterview(recruiterToken(), """
                {"subject":"","startDate":"2026-10-12","startTime":"10:00","endTime":"11:00","mode":"ONLINE"}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details", hasItem("applicationId is required")))
                .andExpect(jsonPath("$.details", hasItem("subject is required")))
                .andExpect(jsonPath("$.details", hasItem("round is required")));

        verify(applicationServiceClient, never()).findApplication(any(), any());
    }

    @Test
    void create_unknownMode_returns400() throws Exception {
        postInterview(recruiterToken(), body(applicationId, "Hybrid", null, null, "10:00", "11:00", null, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("mode must be ONLINE or OFFLINE"));
    }

    @Test
    void create_endNotAfterStart_returns400InvalidSchedule() throws Exception {
        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "11:00", "11:00", null, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_SCHEDULE"));
        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "11:00", "10:00", null, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_SCHEDULE"));

        verify(applicationServiceClient, never()).findApplication(any(), any());
    }

    @Test
    void create_withEndDate_supportsInterviewPastMidnight() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "23:30", "00:30",
                "2026-10-13", "[]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.scheduledAt").value("2026-10-12T23:30:00+05:30"))
                .andExpect(jsonPath("$.data.endAt").value("2026-10-13T00:30:00+05:30"));
    }

    @Test
    void create_online_storesMeetingUrlAsJoinUrl() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(recruiterToken(), body(applicationId, "Online", null, "https://meet.example.com/abc",
                "10:00", "11:00", null, "[]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.mode").value("ONLINE"))
                .andExpect(jsonPath("$.data.joinUrl").value("https://meet.example.com/abc"))
                .andExpect(jsonPath("$.data.location").value(nullValue()));
    }

    @Test
    void create_onlineWithLocation_isRejected() throws Exception {
        postInterview(recruiterToken(), body(applicationId, "ONLINE", "Room A", null, "10:00", "11:00", null, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void create_offline_storesLocation() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(recruiterToken(), body(applicationId, "Offline", "Conference Room A", null,
                "10:00", "11:00", null, "[]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.mode").value("OFFLINE"))
                .andExpect(jsonPath("$.data.location").value("Conference Room A"))
                .andExpect(jsonPath("$.data.joinUrl").value(nullValue()));
    }

    @Test
    void create_offlineWithJoinUrl_isRejected() throws Exception {
        postInterview(recruiterToken(), body(applicationId, "OFFLINE", null, "https://meet.example.com/x",
                "10:00", "11:00", null, "[]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"));
    }

    @Test
    void create_tenantCreatorCandidateAndJobInBodyAreIgnored() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId, "L2_SELECTED");
        String body = """
                {"applicationId":"%s","subject":"S","startDate":"2026-10-12","startTime":"10:00","endTime":"11:00",
                 "round":"HR","mode":"ONLINE",
                 "tenantId":"tenant-b","creatorUserId":999,"candidateId":777,"jobId":"%s"}"""
                .formatted(applicationId, UUID.randomUUID());

        postInterview(recruiterToken(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creatorUserId").value(RECRUITER_ID))
                .andExpect(jsonPath("$.data.candidateId").value(501))
                .andExpect(jsonPath("$.data.jobId").value(jobId.toString()));

        Map<String, Object> row = jdbcTemplate.queryForMap("select tenant_id, creator_user_id from interviews");
        assertEquals(TENANT_A, row.get("tenant_id"));
        assertEquals(RECRUITER_ID, row.get("creator_user_id"));
    }

    @Test
    void create_applicationInInvalidStatus_returns400() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId, "APPLIED");

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_REQUEST_PARAMETER"))
                .andExpect(jsonPath("$.message").value(
                        "Cannot schedule interview for round 'L1 Interview' when application is in status APPLIED."));

        assertEquals(0, count("select count(*) from interviews"));
    }

    @Test
    void create_rescheduleL1FromCandidateReschedule_returns201() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId, "CANDIDATE_RESCHEDULE");

        postInterview(recruiterToken(), onlineBody(applicationId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.round").value("L1 Interview"));

        assertEquals(1, count("select count(*) from interviews"));
    }

    @Test
    void create_withoutInterviewSchedule_returns403() throws Exception {
        String token = TestJwtIssuer.accessToken(PANELIST_ID, "panel", "INTERVIEW_PANELIST", TENANT_A,
                Set.of("interview.feedback", "candidate.view"));

        postInterview(token, onlineBody(applicationId))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
        verify(applicationServiceClient, never()).findApplication(any(), any());
    }

    @Test
    void create_withoutCandidateView_returns403() throws Exception {
        String token = TestJwtIssuer.accessToken(RECRUITER_ID, "rec", "RECRUITER", TENANT_A,
                Set.of("interview.schedule"));

        postInterview(token, onlineBody(applicationId))
                .andExpect(status().isForbidden());
    }

    @Test
    void create_withoutToken_returns401() throws Exception {
        mockMvc.perform(post(BASE).contentType(MediaType.APPLICATION_JSON).content(onlineBody(applicationId)))
                .andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------- ATTENDEES

    @Test
    void create_attendeeEmailsAreNormalizedWithNoUserId() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "10:00", "11:00", null,
                "[\"  Panel.One@Example.com \", \"panel.two@example.com\"]"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attendees", hasSize(2)))
                .andExpect(jsonPath("$.data.attendees[0].email").value("panel.one@example.com"))
                .andExpect(jsonPath("$.data.attendees[0].userId").value(nullValue()))
                .andExpect(jsonPath("$.data.attendees[1].email").value("panel.two@example.com"));

        assertEquals(2, count("select count(*) from interview_attendees where tenant_id = 'tenant-a'"));
    }

    @Test
    void create_duplicateAttendeeEmails_returns400AndSavesNothing() throws Exception {
        stubApplication(applicationId, TENANT_A, 501, jobId);

        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "10:00", "11:00", null,
                "[\"panel@example.com\", \"PANEL@example.com\"]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Duplicate attendee email: panel@example.com"));

        assertEquals(0, count("select count(*) from interviews"));
    }

    @Test
    void create_invalidAttendeeEmail_returns400() throws Exception {
        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "10:00", "11:00", null,
                "[\"not-an-email\"]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Invalid attendee email: not-an-email"));
        postInterview(recruiterToken(), body(applicationId, "ONLINE", null, null, "10:00", "11:00", null,
                "[\"  \"]"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
        verify(applicationServiceClient, never()).findApplication(any(), any());
    }

    // ------------------------------------------------------------------- GET

    @Test
    void list_returnsPagedEnvelopeSortedBySchedule() throws Exception {
        Interview later = save(TENANT_A, RECRUITER_ID, DAY.plusDays(1));
        Interview earlier = save(TENANT_A, RECRUITER_ID, DAY);

        getList(recruiterToken(), "")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.pages").value(1))
                .andExpect(jsonPath("$.data.items[*].id",
                        contains(earlier.getId().toString(), later.getId().toString())));
    }

    @Test
    void list_pagination_isOneBased() throws Exception {
        save(TENANT_A, RECRUITER_ID, DAY);
        save(TENANT_A, RECRUITER_ID, DAY.plusDays(1));
        Interview third = save(TENANT_A, RECRUITER_ID, DAY.plusDays(2));

        getList(recruiterToken(), "?page=2&size=2")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(3))
                .andExpect(jsonPath("$.data.page").value(2))
                .andExpect(jsonPath("$.data.size").value(2))
                .andExpect(jsonPath("$.data.pages").value(2))
                .andExpect(jsonPath("$.data.items[*].id", contains(third.getId().toString())));
    }

    @Test
    void list_invalidPagingOrStatus_returns400() throws Exception {
        getList(recruiterToken(), "?page=0").andExpect(status().isBadRequest());
        getList(recruiterToken(), "?size=101").andExpect(status().isBadRequest());
        getList(recruiterToken(), "?status=DONE").andExpect(status().isBadRequest());
        getList(recruiterToken(), "?candidateId=abc").andExpect(status().isBadRequest());
    }

    @Test
    void list_isTenantIsolated_evenForTenantWideRoles() throws Exception {
        Interview mine = save(TENANT_A, RECRUITER_ID, DAY);
        save(TENANT_B, RECRUITER_ID, DAY);

        getList(hrToken(TENANT_A), "")
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(mine.getId().toString()));
    }

    @Test
    void list_filtersByCandidateApplicationJobAndStatus() throws Exception {
        UUID otherApplication = UUID.randomUUID();
        UUID otherJob = UUID.randomUUID();
        Interview target = interviewRepository.save(new Interview(TENANT_A, applicationId, 501, jobId, RECRUITER_ID,
                "Target", "L1 Interview", InterviewMode.ONLINE, DAY, DAY.plusHours(1)));
        Interview other = interviewRepository.save(new Interview(TENANT_A, otherApplication, 777, otherJob,
                RECRUITER_ID, "Other", "L2 Interview", InterviewMode.ONLINE, DAY, DAY.plusHours(1)));
        other.cancel("Moved", DAY.minusDays(1));
        interviewRepository.save(other);

        String targetId = target.getId().toString();
        getList(hrToken(TENANT_A), "?candidateId=501")
                .andExpect(jsonPath("$.data.items[*].id", contains(targetId)));
        getList(hrToken(TENANT_A), "?applicationId=" + applicationId)
                .andExpect(jsonPath("$.data.items[*].id", contains(targetId)));
        getList(hrToken(TENANT_A), "?jobId=" + jobId)
                .andExpect(jsonPath("$.data.items[*].id", contains(targetId)));
        getList(hrToken(TENANT_A), "?status=scheduled")
                .andExpect(jsonPath("$.data.items[*].id", contains(targetId)));
        getList(hrToken(TENANT_A), "?status=CANCELLED")
                .andExpect(jsonPath("$.data.items[*].id", contains(other.getId().toString())));
    }

    @Test
    void list_nonTenantWideCaller_seesOnlyCreatedOrAttendedByUserId() throws Exception {
        Interview own = save(TENANT_A, RECRUITER_ID, DAY);
        save(TENANT_A, OTHER_RECRUITER_ID, DAY.plusHours(2));

        Interview attendedByUserId = new Interview(TENANT_A, UUID.randomUUID(), 501, jobId, OTHER_RECRUITER_ID,
                "Panel", "Technical", InterviewMode.ONLINE, DAY.plusDays(1), DAY.plusDays(1).plusHours(1));
        attendedByUserId.addAttendee("panel@example.com", PANELIST_ID);
        interviewRepository.save(attendedByUserId);

        Interview attendedByEmailOnly = new Interview(TENANT_A, UUID.randomUUID(), 501, jobId, OTHER_RECRUITER_ID,
                "Email only", "Technical", InterviewMode.ONLINE, DAY.plusDays(2), DAY.plusDays(2).plusHours(1));
        attendedByEmailOnly.addAttendee("panel@example.com", null);
        interviewRepository.save(attendedByEmailOnly);

        getList(recruiterToken(), "")
                .andExpect(jsonPath("$.data.items[*].id", contains(own.getId().toString())));

        getList(panelistToken(), "")
                .andExpect(jsonPath("$.data.items[*].id", contains(attendedByUserId.getId().toString())));

        getList(hrToken(TENANT_A), "").andExpect(jsonPath("$.data.total").value(4));
    }

    @Test
    void list_withoutInterviewPermission_returns403() throws Exception {
        String token = TestJwtIssuer.accessToken(RECRUITER_ID, "rec", "RECRUITER", TENANT_A,
                Set.of("candidate.view"));

        getList(token, "").andExpect(status().isForbidden());
    }

    @Test
    void getById_returnsInterview() throws Exception {
        Interview interview = new Interview(TENANT_A, applicationId, 501, jobId, RECRUITER_ID, "Detail",
                "Final", InterviewMode.OFFLINE, DAY, DAY.plusHours(1));
        interview.setLocation("HQ");
        interview.addAttendee("panel@example.com", null);
        interviewRepository.save(interview);

        mockMvc.perform(get(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id").value(interview.getId().toString()))
                .andExpect(jsonPath("$.data.round").value("Final"))
                .andExpect(jsonPath("$.data.mode").value("OFFLINE"))
                .andExpect(jsonPath("$.data.location").value("HQ"))
                .andExpect(jsonPath("$.data.attendees[0].email").value("panel@example.com"));
    }

    @Test
    void getById_wrongTenant_returns404() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        mockMvc.perform(get(BASE + "/" + interview.getId())
                        .header("Authorization", "Bearer " + hrToken(TENANT_B)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("INTERVIEW_NOT_FOUND"));
    }

    @Test
    void getById_notVisibleToCaller_returns404() throws Exception {
        Interview interview = save(TENANT_A, OTHER_RECRUITER_ID, DAY);

        mockMvc.perform(get(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- CANCEL

    @Test
    void cancel_softCancelsAndKeepsTheRow() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        mockMvc.perform(delete(BASE + "/" + interview.getId())
                        .param("reason", "Candidate asked to reschedule")
                        .header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Interview cancelled"))
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.cancelledAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.cancellationReason").value("Candidate asked to reschedule"));

        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select status, cancelled_at from interviews where id = ?", interview.getId());
        assertEquals("CANCELLED", row.get("status"));
        assertEquals(1, count("select count(*) from interviews"));
        org.junit.jupiter.api.Assertions.assertNotNull(row.get("cancelled_at"));
    }

    @Test
    void cancel_withoutReason_isAllowed() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"))
                .andExpect(jsonPath("$.data.cancellationReason").value(nullValue()));
    }

    @Test
    void cancel_alreadyCancelled_returns409() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);
        String token = recruiterToken();

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());
        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_CANCELLATION"));
    }

    @Test
    void cancel_wrongTenant_returns404AndLeavesInterviewScheduled() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + hrToken(TENANT_B)))
                .andExpect(status().isNotFound());

        assertEquals("SCHEDULED", jdbcTemplate.queryForObject(
                "select status from interviews where id = ?", String.class, interview.getId()));
    }

    @Test
    void cancel_withoutInterviewSchedulePermission_returns403() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);
        String token = TestJwtIssuer.accessToken(RECRUITER_ID, "rec", "RECRUITER", TENANT_A,
                Set.of("interview.feedback", "candidate.view"));

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());

        assertEquals("SCHEDULED", jdbcTemplate.queryForObject(
                "select status from interviews where id = ?", String.class, interview.getId()));
    }

    @Test
    void cancel_attendeeWhoIsNotCreator_returns403() throws Exception {
        Interview interview = new Interview(TENANT_A, applicationId, 501, jobId, RECRUITER_ID, "Panel",
                "Technical", InterviewMode.ONLINE, DAY, DAY.plusHours(1));
        interview.addAttendee("panel@example.com", PANELIST_ID);
        interviewRepository.save(interview);

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + panelistToken()))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));
    }

    @Test
    void cancel_otherUsersInterview_returns404() throws Exception {
        Interview interview = save(TENANT_A, OTHER_RECRUITER_ID, DAY);

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void cancel_tenantWideRoleCanCancelAnyInterviewInTenant() throws Exception {
        Interview interview = save(TENANT_A, OTHER_RECRUITER_ID, DAY);

        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + hrToken(TENANT_A)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("CANCELLED"));
    }

    // --------------------------------------------------------------- helpers

    private String recruiterToken() {
        return TestJwtIssuer.accessToken(RECRUITER_ID, "rec", "RECRUITER", TENANT_A, SCHEDULER_PERMS);
    }

    private String panelistToken() {
        return TestJwtIssuer.accessToken(PANELIST_ID, "panel", "INTERVIEW_PANELIST", TENANT_A, PANELIST_PERMS);
    }

    private String hrToken(String tenantId) {
        return TestJwtIssuer.accessToken(HR_ID, "hr", "HR_MANAGER", tenantId, SCHEDULER_PERMS);
    }

    private void stubApplication(UUID id, String tenantId, Integer candidateId, UUID job) {
        stubApplication(id, tenantId, candidateId, job, "INTERVIEW_READY");
    }

    private void stubApplication(UUID id, String tenantId, Integer candidateId, UUID job, String status) {
        when(applicationServiceClient.findApplication(eq(id), anyString()))
                .thenReturn(Optional.of(new ApplicationSummary(id, tenantId, candidateId, job, status)));
    }

    private Interview save(String tenantId, Integer creatorUserId, OffsetDateTime start) {
        return interviewRepository.save(new Interview(tenantId, UUID.randomUUID(), 501, jobId, creatorUserId,
                "Interview", "L1 Interview", InterviewMode.ONLINE, start, start.plusHours(1)));
    }

    private ResultActions postInterview(String token, String body) throws Exception {
        return mockMvc.perform(post(BASE)
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions getList(String token, String query) throws Exception {
        return mockMvc.perform(get(BASE + query).header("Authorization", "Bearer " + token));
    }

    private long count(String sql) {
        return jdbcTemplate.queryForObject(sql, Long.class);
    }

    private static String onlineBody(UUID applicationId) {
        return body(applicationId, "ONLINE", null, "https://meet.example.com/abc", "10:00", "11:00", null, "[]");
    }

    private static String body(UUID applicationId, String mode, String location, String joinUrl,
                               String startTime, String endTime, String endDate, String attendeesJson) {
        return """
                {"applicationId":"%s","subject":"Backend engineer — L1","startDate":"2026-10-12",
                 "startTime":"%s","endTime":"%s",%s"round":"L1 Interview","mode":"%s",
                 "location":%s,"joinUrl":%s,"instructions":"Bring ID proof","attendees":%s}"""
                .formatted(applicationId, startTime, endTime,
                        endDate == null ? "" : "\"endDate\":\"" + endDate + "\",",
                        mode, json(location), json(joinUrl), attendeesJson);
    }

    private static String json(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

    @Test
    void reschedule_updatesScheduledAtAndEndAt_andReturns200() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        String rescheduleBody = """
                {"startDate":"2026-10-20","startTime":"14:00","endTime":"15:00",
                 "mode":"ONLINE","joinUrl":"https://meet.google.com/rescheduled-123",
                 "instructions":"Updated instructions","reason":"Candidate requested change"}
                """;

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + recruiterToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.message").value("Interview rescheduled"))
                .andExpect(jsonPath("$.data.status").value("SCHEDULED"))
                .andExpect(jsonPath("$.data.joinUrl").value("https://meet.google.com/rescheduled-123"))
                .andExpect(jsonPath("$.data.instructions").value("Updated instructions"));

        OffsetDateTime updatedScheduledAt = jdbcTemplate.queryForObject(
                "select scheduled_at from interviews where id = ?", OffsetDateTime.class, interview.getId());
        assertEquals(20, updatedScheduledAt.getDayOfMonth());
    }

    @Test
    void reschedule_whenCancelled_returns409() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);
        mockMvc.perform(delete(BASE + "/" + interview.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk());

        String rescheduleBody = """
                {"startDate":"2026-10-20","startTime":"14:00","endTime":"15:00"}
                """;

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + recruiterToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_CANCELLATION"));
    }

    @Test
    void reschedule_endTimeBeforeStartTime_returns400() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);

        String rescheduleBody = """
                {"startDate":"2026-10-20","startTime":"15:00","endTime":"14:00"}
                """;

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + recruiterToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_SCHEDULE"));
    }

    @Test
    void reschedule_withSameAttendees_doesNotThrowConstraintViolation() throws Exception {
        Interview interview = save(TENANT_A, RECRUITER_ID, DAY);
        interview.addAttendee("interviewer.alice@handigital.com", 101);
        interview.addAttendee("interviewer.bob@handigital.com", 102);
        interviewRepository.saveAndFlush(interview);

        String rescheduleBody = """
                {"startDate":"2026-10-26","startTime":"11:00","endTime":"12:00",
                 "mode":"ONLINE","joinUrl":"https://meet.google.com/test-meet-123",
                 "instructions":"Please join 5 mins early with IDE ready.",
                 "attendees":["interviewer.alice@handigital.com","interviewer.bob@handigital.com"]}
                """;

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + recruiterToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.attendees.length()").value(2));
    }
}
