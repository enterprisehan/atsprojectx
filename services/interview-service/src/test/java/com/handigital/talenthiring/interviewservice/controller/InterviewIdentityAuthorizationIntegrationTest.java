package com.handigital.talenthiring.interviewservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.ApplicationSummary;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory;
import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewFeedback;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.TestJwtIssuer;
import com.handigital.talenthiring.interviewservice.service.InterviewFeedbackCoordinator;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1 Part A: who an attendee row belongs to. A stored user ID decides alone; email
 * is a fallback only for a row with no user ID, and that row is bound to the first
 * confirmed submitter. Real DB (Testcontainers), real JWT filter; auth-service is
 * mocked at the client boundary, and AuthServiceClientTenantIsolationTest covers
 * the client itself.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewIdentityAuthorizationIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);

    private static final Set<String> STAFF_PERMS = Set.of("interview.feedback", "interview.schedule", "candidate.view");
    private static final Set<String> PANELIST_PERMS = Set.of("interview.feedback", "candidate.view");

    private static final int CREATOR = 9;
    private static final int STORED_PANELIST = 21;
    private static final int SAME_EMAIL_OTHER_ACCOUNT = 66;
    private static final int EMAIL_ONLY_PANELIST = 55;
    private static final String STORED_EMAIL = "stored@example.com";
    private static final String EMAIL_ONLY = "late@example.com";

    private static final SubmitFeedbackRequest SCORECARD = new SubmitFeedbackRequest(
            4, 4, 4, "Strong", "None", "Good", HiringRecommendation.HIRE);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private InterviewFeedbackRepository feedbackRepository;

    @Autowired
    private InterviewFeedbackCoordinator feedbackCoordinator;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private AuthServiceClient authServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("delete from interview_feedback");
        jdbcTemplate.execute("delete from interview_attendees");
        jdbcTemplate.execute("delete from interview_outbox");
        jdbcTemplate.execute("delete from interviews");
        reset(applicationServiceClient, authServiceClient, jobServiceClient);
        when(authServiceClient.resolveAttendeeUserIds(any())).thenReturn(AttendeeDirectory.unavailable());
        when(jobServiceClient.findJob(any(), anyString())).thenReturn(Optional.empty());
    }

    // ---------------------------------------------- stored user ID decides

    @Test
    void sameEmail_differentStoredId_getsNotFoundEverywhere() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", STORED_EMAIL, STORED_PANELIST);
        String sameEmail = staffToken(SAME_EMAIL_OTHER_ACCOUNT, STORED_EMAIL);

        read(get(BASE), sameEmail)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)));
        read(get(BASE + "/" + interview.getId()), sameEmail).andExpect(status().isNotFound());
        read(delete(BASE + "/" + interview.getId()), sameEmail).andExpect(status().isNotFound());
        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + sameEmail)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody(STORED_EMAIL)))
                .andExpect(status().isNotFound());
        read(get(feedback(interview)), sameEmail).andExpect(status().isNotFound());
        send(post(feedback(interview)), sameEmail).andExpect(status().isNotFound());
        send(put(feedback(interview)), sameEmail).andExpect(status().isNotFound());
        read(get(BASE + "/" + interview.getId() + "/feedbacks"), sameEmail).andExpect(status().isNotFound());

        assertEquals(0, feedbackRepository.findAll().size());
        assertEquals(STORED_PANELIST, attendeeUserId(interview, STORED_EMAIL));
        assertEquals("SCHEDULED", jdbcTemplate.queryForObject(
                "select status from interviews where id = ?", String.class, interview.getId()));
    }

    @Test
    void storedId_matches_evenWhenTheEmailDiffers() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", STORED_EMAIL, STORED_PANELIST);
        String renamed = panelistToken(STORED_PANELIST, "renamed@example.com");

        read(get(BASE), renamed).andExpect(jsonPath("$.data.items[*].id", contains(interview.getId().toString())));
        read(get(BASE + "/" + interview.getId()), renamed).andExpect(status().isOk());
        send(post(feedback(interview)), renamed).andExpect(status().isCreated());

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void nullIdRow_stillMatchesByEmail_inListAndDetail() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);
        String token = panelistToken(EMAIL_ONLY_PANELIST, "LATE@Example.com");

        read(get(BASE), token).andExpect(jsonPath("$.data.items[*].id", contains(interview.getId().toString())));
        read(get(BASE + "/" + interview.getId()), token).andExpect(status().isOk());
    }

    // ------------------------------------------- resolving IDs when scheduling

    @Test
    void create_emailOutsideTheCallersTenant_storesNoUserId() throws Exception {
        stubApplication();
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of("own@example.com", 31), Set.of()));

        postInterview(STAFF_CREATE_ATTENDEES("own@example.com", "other-tenant@example.com"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attendees[0].userId", is(31)))
                .andExpect(jsonPath("$.data.attendees[1].userId", nullValue()));
    }

    @Test
    void create_forwardsTheCallersOwnToken() throws Exception {
        stubApplication();
        String token = staffToken(CREATOR, "creator@example.com");

        mockMvc.perform(post(BASE)
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createBody("[\"own@example.com\"]")))
                .andExpect(status().isCreated());

        verify(authServiceClient).resolveAttendeeUserIds("Bearer " + token);
    }

    @Test
    void create_ambiguousEmail_is400_andSavesNothing() throws Exception {
        stubApplication();
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of(), Set.of("twin@example.com")));

        postInterview(STAFF_CREATE_ATTENDEES("Twin@Example.com"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error", is("INVALID_REQUEST_PARAMETER")));

        assertEquals(0, count("select count(*) from interviews"));
        assertEquals(0, count("select count(*) from interview_attendees"));
        verify(applicationServiceClient, never()).updateApplicationStatus(any(), any(), any(), any());
    }

    @Test
    void create_whenAuthServiceFails_storesNoUserId_ratherThanAnEarlierAnswer() throws Exception {
        stubApplication();
        when(authServiceClient.resolveAttendeeUserIds(anyString())).thenReturn(AttendeeDirectory.unavailable());

        postInterview(STAFF_CREATE_ATTENDEES("own@example.com"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.attendees[0].userId", nullValue()));
    }

    @Test
    void reschedule_addingAnAmbiguousEmail_is400_andChangesNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", STORED_EMAIL, STORED_PANELIST);
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of(), Set.of("twin@example.com")));

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + staffToken(CREATOR, "creator@example.com"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody("twin@example.com")))
                .andExpect(status().isBadRequest());

        assertEquals(1, count("select count(*) from interview_attendees"));
        assertEquals(STORED_PANELIST, attendeeUserId(interview, STORED_EMAIL));
    }

    @Test
    void reschedule_addingAnEmail_resolvesIt_andKeepsExistingRows() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", STORED_EMAIL, STORED_PANELIST);
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of("new@example.com", 77, STORED_EMAIL, 999), Set.of()));

        mockMvc.perform(put(BASE + "/" + interview.getId() + "/reschedule")
                        .header("Authorization", "Bearer " + staffToken(CREATOR, "creator@example.com"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(rescheduleBody(STORED_EMAIL, "new@example.com")))
                .andExpect(status().isOk());

        assertEquals(77, attendeeUserId(interview, "new@example.com"));
        assertEquals(STORED_PANELIST, attendeeUserId(interview, STORED_EMAIL), "a stored ID is never replaced");
    }

    // -------------------------------------------------------- safe null-ID binding

    @Test
    void binding_firstConfirmedSubmission_bindsTheRow_toTheAuthenticatedUser() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);
        String token = panelistToken(EMAIL_ONLY_PANELIST, "LATE@Example.com");

        send(post(feedback(interview)), token)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.creatorUserId", is(EMAIL_ONLY_PANELIST)));

        assertEquals(EMAIL_ONLY_PANELIST, attendeeUserId(interview, EMAIL_ONLY));
        verify(authServiceClient).resolveAttendeeUserIds("Bearer " + token);
    }

    @Test
    void binding_afterwardsASecondAccountWithTheSameEmail_isRefused() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);
        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY)).andExpect(status().isCreated());

        String second = panelistToken(SAME_EMAIL_OTHER_ACCOUNT, EMAIL_ONLY);
        send(post(feedback(interview)), second).andExpect(status().isNotFound());
        read(get(feedback(interview)), second).andExpect(status().isNotFound());
        read(get(BASE + "/" + interview.getId()), second).andExpect(status().isNotFound());

        assertEquals(1, feedbackRepository.findAll().size());
        assertEquals(EMAIL_ONLY_PANELIST, attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void binding_putBindsTheAuthorOfAnExistingRecord() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        feedbackRepository.save(new InterviewFeedback(TENANT_A, interview.getId(), interview.getApplicationId(),
                interview.getCandidateId(), EMAIL_ONLY_PANELIST, 3, 3, 3, "Earlier", null, null,
                HiringRecommendation.HIRE, OffsetDateTime.now(IST)));
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);

        send(put(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY)).andExpect(status().isOk());

        assertEquals(EMAIL_ONLY_PANELIST, attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void binding_putWithNoRecord_bindsNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);

        send(put(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("FEEDBACK_NOT_FOUND")));

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void binding_get_confirmsTheCaller_butNeverBinds() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);

        read(get(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error", is("FEEDBACK_NOT_FOUND")));

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
        verify(authServiceClient).resolveAttendeeUserIds(anyString());
    }

    @Test
    void binding_ambiguousEmail_isRefused_andSavesNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of(), Set.of(EMAIL_ONLY)));

        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isNotFound());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void binding_emailBelongingToAnotherAccount_isRefused() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, 999);

        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isNotFound());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void binding_callerNotListedInTheirTenant_isRefused() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        when(authServiceClient.resolveAttendeeUserIds(anyString())).thenReturn(directory(Map.of(), Set.of()));

        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isNotFound());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void binding_whenAuthServiceFails_is503_andSavesNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        when(authServiceClient.resolveAttendeeUserIds(anyString())).thenReturn(AttendeeDirectory.unavailable());

        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isServiceUnavailable());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void binding_cancelledInterview_bindsNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        interview.cancel("Stopped", START.minusDays(1));
        interviewRepository.save(interview);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);

        send(post(feedback(interview)), panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY))
                .andExpect(status().isBadRequest());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void binding_anotherTenant_getsNotFound_andBindsNothing() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        String otherTenant = TestJwtIssuer.accessToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY, "INTERVIEW_PANELIST",
                TENANT_B, PANELIST_PERMS);

        send(post(feedback(interview)), otherTenant).andExpect(status().isNotFound());

        assertNull(attendeeUserId(interview, EMAIL_ONLY));
        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void binding_nullIdRowOfAnotherEmail_isNotTouched_byACallerAlreadyOnThePanel() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", STORED_EMAIL, STORED_PANELIST);
        interview.addAttendee(EMAIL_ONLY, null);
        interviewRepository.save(interview);

        send(post(feedback(interview)), panelistToken(STORED_PANELIST, EMAIL_ONLY)).andExpect(status().isCreated());

        assertNull(attendeeUserId(interview, EMAIL_ONLY), "already on the panel by ID: nothing to bind");
        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void bindUpdate_neverOverwrites_andChecksTenantAndEmail() {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        UUID attendeeId = attendeeRowId(interview, EMAIL_ONLY);

        assertFalse(feedbackCoordinator.bindAttendee(attendeeId, TENANT_B, EMAIL_ONLY, 70), "wrong tenant");
        assertFalse(feedbackCoordinator.bindAttendee(attendeeId, TENANT_A, "other@example.com", 70), "wrong email");
        assertNull(attendeeUserId(interview, EMAIL_ONLY));

        assertTrue(feedbackCoordinator.bindAttendee(attendeeId, TENANT_A, EMAIL_ONLY, 70));
        assertFalse(feedbackCoordinator.bindAttendee(attendeeId, TENANT_A, EMAIL_ONLY, 71), "already bound");
        assertEquals(70, attendeeUserId(interview, EMAIL_ONLY));
    }

    @Test
    void bindUpdate_concurrentAccounts_onlyOneWins() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        UUID attendeeId = attendeeRowId(interview, EMAIL_ONLY);
        int threads = 8;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                int userId = 100 + i;
                results.add(pool.submit(() -> {
                    start.await();
                    return feedbackCoordinator.bindAttendee(attendeeId, TENANT_A, EMAIL_ONLY, userId);
                }));
            }
            start.countDown();
            int winners = 0;
            for (Future<Boolean> result : results) {
                if (result.get()) {
                    winners++;
                }
            }
            assertEquals(1, winners);
        } finally {
            pool.shutdownNow();
        }
        Integer bound = attendeeUserId(interview, EMAIL_ONLY);
        assertTrue(bound != null && bound >= 100 && bound < 100 + threads);
    }

    @Test
    void binding_concurrentSubmissionsByTheSameUser_endWithThatUserBound() throws Exception {
        Interview interview = saveInterview(TENANT_A, "Technical", EMAIL_ONLY, null);
        confirm(EMAIL_ONLY, EMAIL_ONLY_PANELIST);
        String token = panelistToken(EMAIL_ONLY_PANELIST, EMAIL_ONLY);
        String body = objectMapper.writeValueAsString(SCORECARD);
        int threads = 6;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return mockMvc.perform(post(feedback(interview))
                                    .header("Authorization", "Bearer " + token)
                                    .contentType(MediaType.APPLICATION_JSON)
                                    .content(body))
                            .andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> result : results) {
                int code = result.get();
                assertTrue(code == 201 || code == 409, "Unexpected status " + code);
            }
        } finally {
            pool.shutdownNow();
        }
        assertEquals(EMAIL_ONLY_PANELIST, attendeeUserId(interview, EMAIL_ONLY));
        assertEquals(1, feedbackRepository.findAll().size());
    }

    // --------------------------------------------------------------- helpers

    private static AttendeeDirectory directory(Map<String, Integer> userIds, Set<String> ambiguous) {
        return new AttendeeDirectory(true, userIds, ambiguous);
    }

    private void confirm(String email, int userId) {
        when(authServiceClient.resolveAttendeeUserIds(anyString()))
                .thenReturn(directory(Map.of(email, userId), Set.of()));
    }

    private void stubApplication() {
        when(applicationServiceClient.findApplication(any(), anyString()))
                .thenAnswer(call -> Optional.of(new ApplicationSummary(call.getArgument(0), TENANT_A, 501,
                        UUID.randomUUID(), "INTERVIEW_READY")));
    }

    private Interview saveInterview(String tenantId, String round, String email, Integer userId) {
        Interview interview = new Interview(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), CREATOR,
                "Backend Engineer", round, InterviewMode.ONLINE, START, START.plusHours(1));
        interview.addAttendee(email, userId);
        return interviewRepository.save(interview);
    }

    private Integer attendeeUserId(Interview interview, String email) {
        return jdbcTemplate.queryForObject(
                "select user_id from interview_attendees where interview_id = ? and email = ?",
                Integer.class, interview.getId(), email);
    }

    private UUID attendeeRowId(Interview interview, String email) {
        return jdbcTemplate.queryForObject(
                "select id from interview_attendees where interview_id = ? and email = ?",
                UUID.class, interview.getId(), email);
    }

    private int count(String sql) {
        return jdbcTemplate.queryForObject(sql, Integer.class);
    }

    private static String feedback(Interview interview) {
        return BASE + "/" + interview.getId() + "/feedback";
    }

    private ResultActions read(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request.header("Authorization", "Bearer " + token));
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String token) throws Exception {
        return mockMvc.perform(request
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(SCORECARD)));
    }

    private ResultActions postInterview(String body) throws Exception {
        return mockMvc.perform(post(BASE)
                .header("Authorization", "Bearer " + staffToken(CREATOR, "creator@example.com"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private static String STAFF_CREATE_ATTENDEES(String... emails) {
        return createBody(jsonArray(emails));
    }

    private static String createBody(String attendees) {
        return """
                {"applicationId":"%s","subject":"Backend engineer","round":"L1 Interview",
                 "startDate":"2026-12-01","startTime":"10:00","endTime":"11:00","mode":"ONLINE",
                 "joinUrl":"https://meet.example.com/abc","attendees":%s}
                """.formatted(UUID.randomUUID(), attendees);
    }

    private static String rescheduleBody(String... emails) {
        return """
                {"startDate":"2026-12-02","startTime":"11:00","endTime":"12:00","mode":"ONLINE",
                 "joinUrl":"https://meet.example.com/abc","attendees":%s}
                """.formatted(jsonArray(emails));
    }

    private static String jsonArray(String... values) {
        return "[\"" + String.join("\",\"", values) + "\"]";
    }

    private static String staffToken(int userId, String email) {
        return TestJwtIssuer.accessToken(userId, email, "RECRUITER", TENANT_A, STAFF_PERMS);
    }

    private static String panelistToken(int userId, String email) {
        return TestJwtIssuer.accessToken(userId, email, "INTERVIEW_PANELIST", TENANT_A, PANELIST_PERMS);
    }
}
