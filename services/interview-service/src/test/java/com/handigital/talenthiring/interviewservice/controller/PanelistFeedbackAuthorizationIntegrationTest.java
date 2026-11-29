package com.handigital.talenthiring.interviewservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.client.JobSummary;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1 step 3: per-panelist feedback. Real DB (Testcontainers), real JWT filter;
 * application-service and job-service are mocked at the client boundary.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PanelistFeedbackAuthorizationIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);

    private static final Set<String> PANELIST_PERMS = Set.of("interview.feedback", "candidate.view");
    private static final Set<String> STAFF_PERMS = Set.of("interview.feedback", "interview.schedule", "candidate.view");

    private static final int CREATOR = 9;
    private static final int PANELIST_A = 21;
    private static final int PANELIST_B = 22;
    private static final int OUTSIDER = 30;
    private static final int LEGACY_AUTHOR = 33;
    private static final int ASSIGNED_HM = 40;
    private static final int OTHER_HM = 41;
    private static final int HR = 50;

    private static final SubmitFeedbackRequest A_SCORECARD = new SubmitFeedbackRequest(
            5, 5, 5, "A strengths", "A weaknesses", "A private comment", HiringRecommendation.STRONG_HIRE);
    private static final SubmitFeedbackRequest B_SCORECARD = new SubmitFeedbackRequest(
            1, 1, 1, "B strengths", "B weaknesses", "B private comment", HiringRecommendation.NO_HIRE);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewFeedbackRepository feedbackRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @MockitoBean
    private AuthServiceClient authServiceClient;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    private Interview interview;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("delete from interview_feedback");
        jdbcTemplate.execute("delete from interview_attendees");
        jdbcTemplate.execute("delete from interview_outbox");
        jdbcTemplate.execute("delete from interviews");
        reset(applicationServiceClient, jobServiceClient, authServiceClient);

        interview = saveInterview(TENANT_A, "L1 Interview", CREATOR, List.of(
                new Attendee("a@example.com", PANELIST_A),
                new Attendee("b@example.com", PANELIST_B)));
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_A, ASSIGNED_HM)));
    }

    // --------------------------------------------------- submit and edit own

    @Test
    void attendee_submitsAndEditsOwnFeedback() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creatorUserId", is(PANELIST_A)))
                .andExpect(jsonPath("$.data.recommendation", is("STRONG_HIRE")));

        send(put(feedback(interview)), panelistA(), new SubmitFeedbackRequest(
                2, 2, 2, "Revised", null, null, HiringRecommendation.HIRE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creatorUserId", is(PANELIST_A)))
                .andExpect(jsonPath("$.data.updatedByUserId", is(PANELIST_A)))
                .andExpect(jsonPath("$.data.strengths", is("Revised")));

        read(get(feedback(interview)), panelistA())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.recommendation", is("HIRE")));

        assertEquals(1, feedbackRepository.findAll().size());
    }

    @Test
    void twoPanelists_eachGetTheirOwnRecord_andEditingOneLeavesTheOtherAlone() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());
        send(post(feedback(interview)), panelistB(), B_SCORECARD).andExpect(status().isCreated());
        assertEquals(2, feedbackRepository.findAll().size());

        send(put(feedback(interview)), panelistB(), new SubmitFeedbackRequest(
                3, 3, 3, "B revised", null, null, HiringRecommendation.HIRE))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.creatorUserId", is(PANELIST_B)));

        InterviewFeedback a = row(interview, PANELIST_A);
        assertEquals("A strengths", a.getStrengths());
        assertEquals(HiringRecommendation.STRONG_HIRE, a.getRecommendation());
        assertNull(a.getUpdatedByUserId());

        read(get(feedback(interview)), panelistA())
                .andExpect(jsonPath("$.data.strengths", is("A strengths")));
        read(get(feedback(interview)), panelistB())
                .andExpect(jsonPath("$.data.strengths", is("B revised")));
    }

    // ------------------------------------------------------- non-attendees

    @Test
    void nonAttendee_cannotSubmit_404WhenInterviewIsNotVisible_403WhenItIs() throws Exception {
        send(post(feedback(interview)), token(OUTSIDER, "outsider@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS), A_SCORECARD)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
        send(post(feedback(interview)), creator(), A_SCORECARD)
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("PERMISSION_DENIED")));
        send(post(feedback(interview)), hr(TENANT_A), A_SCORECARD)
                .andExpect(status().isForbidden());
        send(post(feedback(interview)), assignedHm(), A_SCORECARD)
                .andExpect(status().isForbidden());

        assertEquals(0, feedbackRepository.findAll().size());
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    // ------------------------------------------- panelist vs panelist isolation

    @Test
    void panelist_withNoRecordOfTheirOwn_neverReachesAnotherPanelistsRecord() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());

        read(get(feedback(interview)), panelistB())
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("FEEDBACK_NOT_FOUND")))
                .andExpect(content().string(not(containsString("A private comment"))));

        send(put(feedback(interview)), panelistB(), B_SCORECARD)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("FEEDBACK_NOT_FOUND")));

        InterviewFeedback a = row(interview, PANELIST_A);
        assertEquals("A strengths", a.getStrengths());
        assertNull(a.getUpdatedByUserId());
        assertEquals(1, feedbackRepository.findAll().size());
    }

    @Test
    void panelist_cannotReadAllFeedback_andPanelMembershipGrantsNothing() throws Exception {
        seedBothPanelists();

        read(get(feedbacks(interview)), panelistA())
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error", is("PERMISSION_DENIED")))
                .andExpect(content().string(not(containsString("private comment"))));
    }

    // ------------------------------------------------- GET /{id}/feedbacks

    @Test
    void creator_readsAllFeedback_withoutAJobLookup() throws Exception {
        seedBothPanelists();

        read(get(feedbacks(interview)), creator())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].creatorUserId", containsInAnyOrder(PANELIST_A, PANELIST_B)));

        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void tenantWideRoles_readAllFeedback() throws Exception {
        seedBothPanelists();

        for (String userType : List.of("SYSTEM_ADMIN", "MANAGEMENT", "HR_MANAGER")) {
            read(get(feedbacks(interview)), token(HR, "hr@example.com", userType, STAFF_PERMS))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data", hasSize(2)));
        }
        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void assignedHiringManager_readsAllFeedback_usingTheirOwnToken() throws Exception {
        seedBothPanelists();
        String token = assignedHm();

        read(get(feedbacks(interview)), token)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));

        verify(jobServiceClient).findJob(interview.getJobId(), "Bearer " + token);
    }

    @Test
    void creatorOrAssignedHiringManager_whoIsAlsoAPanelist_readsAllThroughThatGrant() throws Exception {
        Interview panelInterview = saveInterview(TENANT_A, "L1 Interview", CREATOR, List.of(
                new Attendee("creator@example.com", CREATOR),
                new Attendee("hm@example.com", ASSIGNED_HM),
                new Attendee("a@example.com", PANELIST_A)));
        when(jobServiceClient.findJob(eq(panelInterview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_A, ASSIGNED_HM)));
        send(post(feedback(panelInterview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());

        read(get(feedbacks(panelInterview)), creator())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        read(get(feedbacks(panelInterview)), assignedHm())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(1)));
        read(get(feedbacks(panelInterview)), panelistA())
                .andExpect(status().isForbidden());
    }

    @Test
    void unassignedHiringManager_isRefused_althoughTheirRoleIsTenantWideForViewing() throws Exception {
        seedBothPanelists();

        read(get(feedbacks(interview)), token(OTHER_HM, "other-hm@example.com", "HIRING_MANAGER", STAFF_PERMS))
                .andExpect(status().isForbidden())
                .andExpect(content().string(not(containsString("private comment"))));
    }

    @Test
    void outsider_getsNotFound_soTheInterviewIsNotDisclosed() throws Exception {
        seedBothPanelists();

        read(get(feedbacks(interview)), token(OUTSIDER, "outsider@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
    }

    @Test
    void callerWithNeitherFeedbackNorSchedulePermission_isRefused() throws Exception {
        seedBothPanelists();

        read(get(feedbacks(interview)), token(ASSIGNED_HM, "hm@example.com", "HIRING_MANAGER", Set.of("candidate.view")))
                .andExpect(status().isForbidden());
        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void jobLookup_failsClosed_whateverItReturns() throws Exception {
        seedBothPanelists();

        // Job not found, or job-service refusing the caller.
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString())).thenReturn(Optional.empty());
        read(get(feedbacks(interview)), assignedHm()).andExpect(status().isForbidden());

        // A requisition with no hiring manager grants nothing.
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_A, null)));
        read(get(feedbacks(interview)), assignedHm()).andExpect(status().isForbidden());

        // A response from another tenant, or with no tenant at all, grants nothing.
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_B, ASSIGNED_HM)));
        read(get(feedbacks(interview)), assignedHm()).andExpect(status().isForbidden());
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(null, ASSIGNED_HM)));
        read(get(feedbacks(interview)), assignedHm()).andExpect(status().isForbidden());

        // job-service down: an error, never the data.
        when(jobServiceClient.findJob(eq(interview.getJobId()), anyString()))
                .thenThrow(new ExternalServiceException("job-service is unavailable"));
        read(get(feedbacks(interview)), assignedHm())
                .andExpect(status().isServiceUnavailable())
                .andExpect(content().string(not(containsString("private comment"))));
    }

    // ------------------------------------------------------ tenant isolation

    @Test
    void tenantIsolation_otherTenantCannotReachTheInterviewOrItsFeedback() throws Exception {
        seedBothPanelists();

        // The same user ID with an admin role, in another tenant.
        String otherTenantAdmin = TestJwtIssuer.accessToken(PANELIST_A, "a@example.com", "SYSTEM_ADMIN", TENANT_B, STAFF_PERMS);

        read(get(feedbacks(interview)), otherTenantAdmin)
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("INTERVIEW_NOT_FOUND")));
        read(get(feedback(interview)), otherTenantAdmin).andExpect(status().isNotFound());
        send(post(feedback(interview)), otherTenantAdmin, B_SCORECARD).andExpect(status().isNotFound());
        send(put(feedback(interview)), otherTenantAdmin, B_SCORECARD).andExpect(status().isNotFound());

        verify(jobServiceClient, never()).findJob(any(), any());
        assertEquals("A strengths", row(interview, PANELIST_A).getStrengths());
        assertEquals(2, feedbackRepository.findAll().size());
    }

    @Test
    void tenantIsolation_feedbacksNeverIncludesAnotherTenantsRows() throws Exception {
        seedBothPanelists();
        // A row carrying this interview's ID under another tenant must stay invisible
        // from tenant A, and tenant B's own view must not see tenant A's rows.
        insertRow(TENANT_B, interview, 77, "Tenant B row");

        read(get(feedbacks(interview)), hr(TENANT_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].tenantId", containsInAnyOrder(TENANT_A, TENANT_A)))
                .andExpect(content().string(not(containsString("Tenant B row"))));

        read(get(feedbacks(interview)), hr(TENANT_B))
                .andExpect(status().isNotFound());
    }

    @Test
    void tenantIsolation_summaryAndListDoNotCrossTenants() throws Exception {
        seedBothPanelists();

        read(get(BASE), hr(TENANT_B))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)));
        read(get(BASE + "/" + interview.getId()), hr(TENANT_B))
                .andExpect(status().isNotFound());
    }

    // --------------------------------------------------- identity resolution

    @Test
    void identity_nullUserIdAttendee_matchesOnEmail_andAuthorIsAlwaysTheUserId() throws Exception {
        Interview emailOnly = saveInterview(TENANT_A, "Technical", CREATOR, List.of(new Attendee("late@example.com", null)));
        String token = token(55, "LATE@Example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);
        when(authServiceClient.resolveAttendeeUserIds(anyString())).thenReturn(
                new AuthServiceClient.AttendeeDirectory(true, java.util.Map.of("late@example.com", 55), Set.of()));

        send(post(feedback(emailOnly)), token, A_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creatorUserId", is(55)));
        read(get(feedback(emailOnly)), token).andExpect(status().isOk());
        send(put(feedback(emailOnly)), token, B_SCORECARD).andExpect(status().isOk());

        assertEquals(55, row(emailOnly, 55).getCreatorUserId());
    }

    @Test
    void identity_emailNeverOverridesAStoredUserId() throws Exception {
        // Same address as panelist A's row, but a different account: not an attendee.
        String sameEmail = token(66, "a@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);

        send(post(feedback(interview)), sameEmail, A_SCORECARD).andExpect(status().isNotFound());
        read(get(feedback(interview)), sameEmail).andExpect(status().isNotFound());
        send(put(feedback(interview)), sameEmail, A_SCORECARD).andExpect(status().isNotFound());

        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void identity_storedUserIdMatches_evenWhenTheEmailDiffers() throws Exception {
        send(post(feedback(interview)), token(PANELIST_A, "renamed@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS), A_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creatorUserId", is(PANELIST_A)));
    }

    @Test
    void identity_noEmailOnTheToken_doesNotMatchANullUserIdAttendee() throws Exception {
        Interview emailOnly = saveInterview(TENANT_A, "Technical", CREATOR, List.of(new Attendee("late@example.com", null)));

        send(post(feedback(emailOnly)), token(55, "no-address", "INTERVIEW_PANELIST", PANELIST_PERMS), A_SCORECARD)
                .andExpect(status().isNotFound());
        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void identity_emailFallbackNeverGrantsReadingAllFeedback() throws Exception {
        Interview emailOnly = saveInterview(TENANT_A, "Technical", CREATOR, List.of(new Attendee("late@example.com", null)));
        when(jobServiceClient.findJob(eq(emailOnly.getJobId()), anyString()))
                .thenReturn(Optional.of(new JobSummary(TENANT_A, ASSIGNED_HM)));

        read(get(feedbacks(emailOnly)), token(55, "late@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------- endpoint parity

    @Test
    void parity_getPostPut_refuseTheSameCallersTheSameWay() throws Exception {
        seedBothPanelists();
        String outsider = token(OUTSIDER, "outsider@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);

        assertParity(outsider, 404);
        assertParity(creator(), 403);
        assertParity(hr(TENANT_A), 403);
        assertParity(assignedHm(), 403);
        assertParity(hr(TENANT_B), 404);

        assertEquals(2, feedbackRepository.findAll().size());
    }

    private void assertParity(String token, int expected) throws Exception {
        read(get(feedback(interview)), token).andExpect(status().is(expected));
        send(post(feedback(interview)), token, B_SCORECARD).andExpect(status().is(expected));
        send(put(feedback(interview)), token, B_SCORECARD).andExpect(status().is(expected));
    }

    @Test
    void parity_allThreeEndpointsActOnTheCallersOwnRow() throws Exception {
        seedBothPanelists();
        UUID aRow = row(interview, PANELIST_A).getId();

        read(get(feedback(interview)), panelistA()).andExpect(jsonPath("$.data.id", is(aRow.toString())));
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(jsonPath("$.data.id", is(aRow.toString())));
        send(put(feedback(interview)), panelistA(), A_SCORECARD).andExpect(jsonPath("$.data.id", is(aRow.toString())));
    }

    // ------------------------------------------------- duplicate prevention

    @Test
    void duplicate_repeatedPost_updatesTheSameRow() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());
        UUID id = row(interview, PANELIST_A).getId();

        send(post(feedback(interview)), panelistA(), B_SCORECARD).andExpect(status().isCreated());

        assertEquals(1, feedbackRepository.findAll().size());
        assertEquals(id, row(interview, PANELIST_A).getId());
        assertEquals(HiringRecommendation.NO_HIRE, row(interview, PANELIST_A).getRecommendation());
    }

    @Test
    void duplicate_concurrentPostsBySamePanelist_leaveOneRow_andTheLoserGetsConflict() throws Exception {
        int threads = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        String token = panelistA();
        String body = objectMapper.writeValueAsString(A_SCORECARD);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                Callable<Integer> call = () -> {
                    start.await();
                    return mockMvc.perform(post(feedback(interview))
                                    .header("Authorization", "Bearer " + token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getStatus();
                };
                results.add(pool.submit(call));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                int status = result.get();
                assertTrue(status == 201 || status == 409, "Unexpected status " + status);
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, feedbackRepository.findAll().size());
    }

    // -------------------------------------------------------- summary fields

    @Test
    void summary_panelistSeesOnlyTheirOwn_inListAndDetail() throws Exception {
        send(post(feedback(interview)), panelistB(), B_SCORECARD).andExpect(status().isCreated());

        // A has submitted nothing: B's row must not show through at all.
        read(get(BASE), panelistA())
                .andExpect(jsonPath("$.data.items[0].hasFeedback", is(false)))
                .andExpect(jsonPath("$.data.items[0].feedbackRecommendation", nullValue()))
                .andExpect(jsonPath("$.data.items[0].feedbackSubmittedByUserId", nullValue()));
        read(get(BASE + "/" + interview.getId()), panelistA())
                .andExpect(jsonPath("$.data.hasFeedback", is(false)))
                .andExpect(jsonPath("$.data.feedbackRecommendation", nullValue()))
                .andExpect(jsonPath("$.data.feedbackSubmittedByUserId", nullValue()));

        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());

        read(get(BASE), panelistA())
                .andExpect(jsonPath("$.data.items[0].feedbackRecommendation", is("STRONG_HIRE")))
                .andExpect(jsonPath("$.data.items[0].feedbackSubmittedByUserId", is(PANELIST_A)));
        read(get(BASE + "/" + interview.getId()), panelistB())
                .andExpect(jsonPath("$.data.feedbackRecommendation", is("NO_HIRE")))
                .andExpect(jsonPath("$.data.feedbackSubmittedByUserId", is(PANELIST_B)));
    }

    @Test
    void summary_creatorAndTenantWideRolesSeeTheLatestRow() throws Exception {
        seedBothPanelists();
        // B submitted last (seedBothPanelists); make the ordering unambiguous.
        jdbcTemplate.update("update interview_feedback set updated_at = updated_at - interval '1 hour' where creator_user_id = ?", PANELIST_A);

        for (String token : List.of(creator(), hr(TENANT_A))) {
            read(get(BASE + "/" + interview.getId()), token)
                    .andExpect(jsonPath("$.data.hasFeedback", is(true)))
                    .andExpect(jsonPath("$.data.feedbackRecommendation", is("NO_HIRE")));
            read(get(BASE), token)
                    .andExpect(jsonPath("$.data.items[0].hasFeedback", is(true)))
                    .andExpect(jsonPath("$.data.items[0].feedbackRecommendation", is("NO_HIRE")));
        }
    }

    @Test
    void summary_hiringManagers_assignedOrNot_seeOnlyTheirOwn_andListNeverCallsJobService() throws Exception {
        seedBothPanelists();

        for (String token : List.of(assignedHm(), token(OTHER_HM, "other-hm@example.com", "HIRING_MANAGER", STAFF_PERMS))) {
            read(get(BASE + "/" + interview.getId()), token)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.hasFeedback", is(false)))
                    .andExpect(jsonPath("$.data.feedbackRecommendation", nullValue()))
                    .andExpect(jsonPath("$.data.feedbackSubmittedByUserId", nullValue()));
            read(get(BASE), token)
                    .andExpect(jsonPath("$.data.items[0].hasFeedback", is(false)))
                    .andExpect(jsonPath("$.data.items[0].feedbackRecommendation", nullValue()));
        }
        verify(jobServiceClient, never()).findJob(any(), any());
    }

    @Test
    void summary_sameEmailOverADifferentStoredId_cannotSeeTheInterviewAtAll() throws Exception {
        seedBothPanelists();
        String sameEmail = token(66, "a@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);

        read(get(BASE + "/" + interview.getId()), sameEmail).andExpect(status().isNotFound());
        read(get(BASE), sameEmail)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)));
    }

    // ------------------------------------------------------- pipeline sync

    @Test
    void sync_firstSubmissionQueuesOneEvent_andTheEventCarriesNoScorecard() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        String payload = jdbcTemplate.queryForObject(
                "select payload::text from interview_outbox where interview_id = ?", String.class, interview.getId());
        assertTrue(payload.contains("l1.feedback"));
        assertFalse(payload.contains("A private comment"));
        assertFalse(payload.contains("A strengths"));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void sync_laterPanelistAddsNoEvent_orLearnsAnotherSubmitted() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());

        send(post(feedback(interview)), panelistB(), B_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.statusSynchronized", nullValue()))
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        send(put(feedback(interview)), panelistA(), A_SCORECARD)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from interview_outbox where interview_id = ?", Integer.class, interview.getId()));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void sync_legacyFailedRow_leavesThePanelOpen_soTheNextSubmissionQueuesTheEvent() throws Exception {
        insertRow(TENANT_A, interview, LEGACY_AUTHOR, "Historical row");
        jdbcTemplate.update("update interview_feedback set status_synchronized = false, sync_status = 'FAILED'");

        send(post(feedback(interview)), panelistB(), B_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from interview_outbox where interview_id = ?", Integer.class, interview.getId()));
    }

    // ----------------------------------------------------- historical rows

    @Test
    void historicalRowFromANonAttendee_isPreservedWithItsOriginalAuthor() throws Exception {
        insertRow(TENANT_A, interview, LEGACY_AUTHOR, "Historical row");

        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());

        read(get(feedbacks(interview)), hr(TENANT_A))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[*].creatorUserId", containsInAnyOrder(LEGACY_AUTHOR, PANELIST_A)));

        // The author cannot reach it through /feedback now that they are not an attendee.
        String legacyAuthor = token(LEGACY_AUTHOR, "legacy@example.com", "RECRUITER", STAFF_PERMS);
        read(get(feedback(interview)), legacyAuthor).andExpect(status().isNotFound());
        send(put(feedback(interview)), legacyAuthor, B_SCORECARD).andExpect(status().isNotFound());

        InterviewFeedback historical = row(interview, LEGACY_AUTHOR);
        assertEquals("Historical row", historical.getStrengths());
        assertEquals(LEGACY_AUTHOR, historical.getCreatorUserId());
        assertNull(historical.getUpdatedByUserId());
    }

    @Test
    void historicalSynchronizedRow_stopsAPanelistFromMovingTheApplicationAgain() throws Exception {
        insertRow(TENANT_A, interview, LEGACY_AUTHOR, "Historical row");
        jdbcTemplate.update("update interview_feedback set status_synchronized = true, sync_status = 'SYNCHRONIZED'");
        // What V5's backfill does to such an interview.
        jdbcTemplate.update("update interviews set panel_closed_at = now() where id = ?", interview.getId());

        send(post(feedback(interview)), panelistA(), A_SCORECARD)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.syncStatus", is("NOT_APPLICABLE")));

        assertEquals(0, jdbcTemplate.queryForObject(
                "select count(*) from interview_outbox where interview_id = ?", Integer.class, interview.getId()));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    // --------------------------------------------------------------- helpers

    private record Attendee(String email, Integer userId) {
    }

    private void seedBothPanelists() throws Exception {
        send(post(feedback(interview)), panelistA(), A_SCORECARD).andExpect(status().isCreated());
        send(post(feedback(interview)), panelistB(), B_SCORECARD).andExpect(status().isCreated());
    }

    private Interview saveInterview(String tenantId, String round, int creator, List<Attendee> attendees) {
        Interview saved = new Interview(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), creator,
                "Backend Engineer", round, InterviewMode.ONLINE, START, START.plusHours(1));
        attendees.forEach(attendee -> saved.addAttendee(attendee.email(), attendee.userId()));
        return interviewRepository.save(saved);
    }

    private void insertRow(String tenantId, Interview target, int author, String strengths) {
        feedbackRepository.save(new InterviewFeedback(tenantId, target.getId(), target.getApplicationId(),
                target.getCandidateId(), author, 3, 3, 3, strengths, null, null, HiringRecommendation.HIRE,
                OffsetDateTime.now(IST)));
    }

    private InterviewFeedback row(Interview target, int author) {
        return feedbackRepository
                .findByTenantIdAndInterviewIdAndCreatorUserId(target.getTenantId(), target.getId(), author)
                .orElseThrow();
    }

    private static String feedback(Interview target) {
        return BASE + "/" + target.getId() + "/feedback";
    }

    private static String feedbacks(Interview target) {
        return BASE + "/" + target.getId() + "/feedbacks";
    }

    private ResultActions read(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token, SubmitFeedbackRequest body) throws Exception {
        return mockMvc.perform(request
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(body)));
    }

    private static String token(int userId, String username, String userType, Set<String> permissions) {
        return TestJwtIssuer.accessToken(userId, username, userType, TENANT_A, permissions);
    }

    private static String panelistA() {
        return token(PANELIST_A, "a@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);
    }

    private static String panelistB() {
        return token(PANELIST_B, "b@example.com", "INTERVIEW_PANELIST", PANELIST_PERMS);
    }

    private static String creator() {
        return token(CREATOR, "creator@example.com", "RECRUITER", STAFF_PERMS);
    }

    private static String assignedHm() {
        return token(ASSIGNED_HM, "hm@example.com", "HIRING_MANAGER", STAFF_PERMS);
    }

    private static String hr(String tenantId) {
        return TestJwtIssuer.accessToken(HR, "hr@example.com", "HR_MANAGER", tenantId, STAFF_PERMS);
    }
}
