package com.handigital.talenthiring.interviewservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.exception.ExternalServiceException;
import com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository;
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

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class InterviewFeedbackIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);
    private static final OffsetDateTime END = START.plusHours(1);

    @Autowired
    private MockMvc mockMvc;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewFeedbackRepository feedbackRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    private String tokenWithFeedback;
    private String tokenWithoutFeedback;
    private String tenantBTokenWithFeedback;
    private String tokenUser12WithFeedback;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("delete from interview_feedback");
        jdbcTemplate.execute("delete from interview_attendees");
        jdbcTemplate.execute("delete from interview_outbox");
        jdbcTemplate.execute("delete from interviews");

        tokenWithFeedback = TestJwtIssuer.accessToken(9, "recruiter@example.com", "RECRUITER", TENANT_A,
                Set.of("interview.feedback", "interview.schedule", "candidate.view"));
        tokenWithoutFeedback = TestJwtIssuer.accessToken(9, "recruiter@example.com", "RECRUITER", TENANT_A,
                Set.of("interview.schedule", "candidate.view"));
        tenantBTokenWithFeedback = TestJwtIssuer.accessToken(15, "other@example.com", "RECRUITER", TENANT_B,
                Set.of("interview.feedback", "interview.schedule", "candidate.view"));
        tokenUser12WithFeedback = TestJwtIssuer.accessToken(12, "interviewer2@example.com", "INTERVIEWER", TENANT_A,
                Set.of("interview.feedback", "candidate.view"));
    }

    private Interview createInterview(String tenantId, String round) {
        Interview interview = new Interview(
                tenantId,
                UUID.randomUUID(),
                501,
                UUID.randomUUID(),
                9,
                "Backend Engineer — " + round,
                round,
                InterviewMode.ONLINE,
                START,
                END
        );
        // User 9 scheduled it and sits on the panel; these tests exercise the
        // scorecard itself. PanelistFeedbackAuthorizationIntegrationTest covers who may submit.
        interview.addAttendee("recruiter@example.com", 9);
        return interviewRepository.save(interview);
    }

    @Test
    void submitFeedback_validScorecard_returns201AndQueuesTheL1Event() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                5, 4, 4,
                "Strong system design and problem solving",
                "Needs more depth in Kafka internals",
                "Recommend moving to L2 round",
                HiringRecommendation.STRONG_HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.technicalRating", is(5)))
                .andExpect(jsonPath("$.data.domainRating", is(4)))
                .andExpect(jsonPath("$.data.communicationRating", is(4)))
                .andExpect(jsonPath("$.data.recommendation", is("STRONG_HIRE")))
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        assertEquals("l1.feedback", queuedAction(interview));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());

        InterviewFeedback saved = feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9).orElseThrow();
        assertEquals(5, saved.getTechnicalRating());
        assertEquals(HiringRecommendation.STRONG_HIRE, saved.getRecommendation());
    }

    @Test
    void submitFeedback_validScorecard_queuesTheL2Event() throws Exception {
        Interview interview = createInterview(TENANT_A, "L2 Interview");

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 5, 4,
                "Excellent architecture insights",
                "None noted",
                "Great fit for team",
                HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.recommendation", is("HIRE")));

        assertEquals("l2.feedback", queuedAction(interview));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void submitFeedback_permissionDenied_withoutInterviewFeedbackAuthority() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Good", "None", "Fine", HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithoutFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("PERMISSION_DENIED")));

        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void submitFeedback_tenantIsolation_cannotSubmitForOtherTenantInterview() throws Exception {
        Interview interviewInTenantA = createInterview(TENANT_A, "L1 Interview");
        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Good", "None", "Fine", HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interviewInTenantA.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tenantBTokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));

        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void submitFeedback_ratingBelow1OrAbove5_rejected() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1");

        // rating 0 < 1
        String payloadRating0 = """
                {
                    "technicalRating": 0,
                    "domainRating": 3,
                    "communicationRating": 3,
                    "strengths": "Good",
                    "recommendation": "HIRE"
                }
                """;

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadRating0))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));

        // rating 6 > 5
        String payloadRating6 = """
                {
                    "technicalRating": 6,
                    "domainRating": 3,
                    "communicationRating": 3,
                    "strengths": "Good",
                    "recommendation": "HIRE"
                }
                """;

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadRating6))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));
    }

    @Test
    void submitFeedback_invalidRecommendation_rejected() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1");
        String payloadInvalidRec = """
                {
                    "technicalRating": 4,
                    "domainRating": 4,
                    "communicationRating": 4,
                    "recommendation": "MAYBE"
                }
                """;

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payloadInvalidRec))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("MALFORMED_REQUEST_BODY")));
    }

    @Test
    void submitFeedback_missingRequiredFields_rejected() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1");
        String missingRatings = """
                {
                    "strengths": "Good"
                }
                """;

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(missingRatings))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("VALIDATION_FAILED")));
    }

    @Test
    void submitFeedback_cancelledInterview_rejected() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1");
        interview.cancel("Rescheduled", START.minusDays(1));
        interviewRepository.save(interview);

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Good", "None", "Fine", HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("INVALID_REQUEST_PARAMETER")));
    }

    @Test
    void getFeedback_returnsSavedScorecard() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1");
        OffsetDateTime now = OffsetDateTime.now(IST);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 5, 4, 3, "Superb skills", "Few minor gaps", "Solid candidate", HiringRecommendation.STRONG_HIRE, now
        );
        feedbackRepository.save(feedback);

        mockMvc.perform(get(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.technicalRating", is(5)))
                .andExpect(jsonPath("$.data.domainRating", is(4)))
                .andExpect(jsonPath("$.data.communicationRating", is(3)))
                .andExpect(jsonPath("$.data.strengths", is("Superb skills")))
                .andExpect(jsonPath("$.data.recommendation", is("STRONG_HIRE")));
    }

    @Test
    void getFeedback_tenantIsolation_returnsNotFoundForOtherTenant() throws Exception {
        Interview interviewInTenantA = createInterview(TENANT_A, "L1");
        OffsetDateTime now = OffsetDateTime.now(IST);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interviewInTenantA.getId(), interviewInTenantA.getApplicationId(), interviewInTenantA.getCandidateId(),
                9, 5, 4, 3, "Superb skills", "Few minor gaps", "Solid candidate", HiringRecommendation.STRONG_HIRE, now
        );
        feedbackRepository.save(feedback);

        mockMvc.perform(get(BASE + "/" + interviewInTenantA.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tenantBTokenWithFeedback))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
    }

    @Test
    void updateFeedback_editsExistingScorecardAndRecordsUpdatedByUserId() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        OffsetDateTime originalCreated = OffsetDateTime.now(IST).minusHours(2);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 3, 3, 3, "Initial strengths", "Initial weaknesses", "Initial comments", HiringRecommendation.HIRE, originalCreated
        );
        feedbackRepository.save(feedback);

        SubmitFeedbackRequest updateRequest = new SubmitFeedbackRequest(
                5, 5, 4,
                "Updated exceptional strengths",
                "Minor weaknesses",
                "Revised comments",
                HiringRecommendation.STRONG_HIRE
        );

        // The author edits their own scorecard
        mockMvc.perform(put(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.technicalRating", is(5)))
                .andExpect(jsonPath("$.data.strengths", is("Updated exceptional strengths")))
                .andExpect(jsonPath("$.data.recommendation", is("STRONG_HIRE")))
                .andExpect(jsonPath("$.data.creatorUserId", is(9)))
                .andExpect(jsonPath("$.data.updatedByUserId", is(9)))
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        InterviewFeedback updated = feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9).orElseThrow();
        assertEquals(5, updated.getTechnicalRating());
        assertEquals("Updated exceptional strengths", updated.getStrengths());
        assertEquals(9, updated.getCreatorUserId(), "Original creator must remain unchanged");
        assertEquals(9, updated.getUpdatedByUserId(), "Updated by user must be recorded");
        assertTrue(updated.getUpdatedAt().isAfter(originalCreated), "updated_at must be updated");
    }

    @Test
    void updateFeedback_tenantIsolation_cannotUpdateOtherTenantFeedback() throws Exception {
        Interview interviewInTenantA = createInterview(TENANT_A, "L1 Interview");
        OffsetDateTime now = OffsetDateTime.now(IST);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interviewInTenantA.getId(), interviewInTenantA.getApplicationId(), interviewInTenantA.getCandidateId(),
                9, 3, 3, 3, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE, now
        );
        feedbackRepository.save(feedback);

        SubmitFeedbackRequest updateRequest = new SubmitFeedbackRequest(
                5, 5, 4, "Updated", "None", "Revised", HiringRecommendation.STRONG_HIRE
        );

        // Caller from Tenant B attempts to update Tenant A's interview feedback
        mockMvc.perform(put(BASE + "/" + interviewInTenantA.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tenantBTokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(updateRequest)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
    }

    @Test
    void submitFeedback_feedbackPermissionAloneIsNotEnough_callerMustBeAnAttendee() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Good peer evaluator", "None", "Recommended", HiringRecommendation.HIRE
        );

        // User 12 holds interview.feedback but is neither the creator nor on the panel
        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenUser12WithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));

        assertEquals(0, feedbackRepository.findAll().size());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void submitFeedback_roundWithoutConfiguredFeedbackTransition_returnsNullSynchronizedAndNotApplicable() throws Exception {
        Interview interview = createInterview(TENANT_A, "Screening Interview");

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 3, 4, "Solid communication", "Basic tech only", "Proceed to next step", HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        // Crucial: a round without a transition reports nothing to application-service
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from interview_outbox", Integer.class));

        InterviewFeedback saved = feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9).orElseThrow();
        assertNull(saved.getStatusSynchronized());
        assertEquals("NOT_APPLICABLE", saved.getSyncStatus());
    }

    @Test
    void getFeedback_roundWithoutConfiguredFeedbackTransition_returnsNullSynchronizedAndNotApplicable() throws Exception {
        Interview interview = createInterview(TENANT_A, "Screening Interview");
        OffsetDateTime now = OffsetDateTime.now(IST);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 4, 3, 4, "Solid communication", "Basic tech only", "Proceed", HiringRecommendation.HIRE,
                null, "NOT_APPLICABLE", now
        );
        feedbackRepository.save(feedback);

        mockMvc.perform(get(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));
    }

    @Test
    void getFeedback_whenStatusSyncFailed_returnsFalseSynchronizedAndFailedStatus() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        OffsetDateTime now = OffsetDateTime.now(IST);
        InterviewFeedback feedback = new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE,
                false, "FAILED", now
        );
        feedbackRepository.save(feedback);

        mockMvc.perform(get(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status", is("success")))
                .andExpect(jsonPath("$.data.statusSynchronized", is(false)))
                .andExpect(jsonPath("$.data.syncStatus", is("FAILED")));
    }

    @Test
    void applicationServiceDown_doesNotReachThePanelist_feedbackSavedAndEventQueued() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        doThrow(new ExternalServiceException("Application service timed out"))
                .when(applicationServiceClient).updateApplicationStatus(any(), any(), any(), any());

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Strong", "None", "Passed", HiringRecommendation.HIRE
        );

        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        InterviewFeedback persisted = feedbackRepository.findByTenantIdAndInterviewIdAndCreatorUserId(TENANT_A, interview.getId(), 9).orElseThrow();
        assertEquals(4, persisted.getTechnicalRating());
        assertEquals(HiringRecommendation.HIRE, persisted.getRecommendation());
        assertEquals("l1.feedback", queuedAction(interview));
    }

    @Test
    void repeatedSubmission_doesNotDuplicateTheScorecardOrTheEvent() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                4, 4, 4, "Strong", "None", "Passed", HiringRecommendation.HIRE
        );

        for (int attempt = 0; attempt < 2; attempt++) {
            mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                            .header("Authorization", "Bearer " + tokenWithFeedback)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(request)))
                    .andExpect(status().isCreated());
        }

        assertEquals(1, feedbackRepository.findAll().size());
        assertEquals(1, jdbcTemplate.queryForObject("select count(*) from interview_outbox", Integer.class));
    }

    @Test
    void legacyFailedRow_isQueuedByItsNextEdit() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        feedbackRepository.save(new InterviewFeedback(
                TENANT_A, interview.getId(), interview.getApplicationId(), interview.getCandidateId(),
                9, 4, 4, 4, "Strengths", "Weaknesses", "Comments", HiringRecommendation.HIRE,
                false, "FAILED", OffsetDateTime.now(IST)
        ));

        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                5, 4, 4, "System design strong", "None", "Passed", HiringRecommendation.STRONG_HIRE
        );

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        assertEquals("l1.feedback", queuedAction(interview));
    }

    private String queuedAction(Interview interview) {
        return jdbcTemplate.queryForObject(
                "select payload ->> 'action' from interview_outbox where interview_id = ?", String.class, interview.getId());
    }

    @Test
    void repeatedRequests_doNotCreateDuplicateFeedbackRecords() throws Exception {
        Interview interview = createInterview(TENANT_A, "L1 Interview");
        SubmitFeedbackRequest request = new SubmitFeedbackRequest(
                5, 5, 5, "Flawless", "None", "Hire immediately", HiringRecommendation.STRONG_HIRE
        );

        // First call
        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        // Repeated call
        mockMvc.perform(post(BASE + "/" + interview.getId() + "/feedback")
                        .header("Authorization", "Bearer " + tokenWithFeedback)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        // Verify only 1 feedback row exists
        assertEquals(1, feedbackRepository.findAll().size());
    }
}
