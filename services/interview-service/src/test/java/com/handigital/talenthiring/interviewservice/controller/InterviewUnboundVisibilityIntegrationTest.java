package com.handigital.talenthiring.interviewservice.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.handigital.talenthiring.interviewservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient;
import com.handigital.talenthiring.interviewservice.client.AuthServiceClient.AttendeeDirectory;
import com.handigital.talenthiring.interviewservice.client.JobServiceClient;
import com.handigital.talenthiring.interviewservice.dto.SubmitFeedbackRequest;
import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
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
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F4: an email only counts for an attendee row with no user ID once auth-service
 * confirms that it belongs to exactly one active staff account in the caller's
 * tenant, and that account is the caller. Real DB (Testcontainers), real JWT filter;
 * auth-service is mocked at the client boundary here, and for real failures in
 * InterviewUnboundVisibilityAuthOutageIntegrationTest.
 */
@SpringBootTest
@AutoConfigureMockMvc
class InterviewUnboundVisibilityIntegrationTest {

    private static final String BASE = "/api/v1/interviews";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final OffsetDateTime START = OffsetDateTime.of(2026, 10, 12, 10, 0, 0, 0, IST);

    private static final Set<String> STAFF_PERMS = Set.of("interview.feedback", "interview.schedule", "candidate.view");

    private static final int CREATOR = 9;
    private static final int CALLER = 55;
    private static final String EMAIL = "late@example.com";

    private static final SubmitFeedbackRequest SCORECARD = new SubmitFeedbackRequest(
            4, 4, 4, "Strong", "None", "Good", HiringRecommendation.HIRE);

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

    // ------------------------------------------------------------- confirmed

    @Test
    void confirmedCaller_seesTheRowInListAndDetail_andViewingBindsNothing() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(EMAIL, CALLER), Set.of()));

        read(get(BASE), caller()).andExpect(jsonPath("$.data.items[*].id", contains(id(interview))));
        read(get(detail(interview)), caller()).andExpect(status().isOk());

        assertNull(attendeeUserId(interview));
    }

    @Test
    void confirmedCaller_isMatchedIgnoringLetterCase() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(EMAIL, CALLER), Set.of()));

        read(get(detail(interview)), token(CALLER, "LATE@Example.COM")).andExpect(status().isOk());
    }

    @Test
    void list_makesOneAuthCall_howeverManyUnboundRowsMatch() throws Exception {
        Interview first = save(TENANT_A, CREATOR, EMAIL, null);
        Interview second = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(EMAIL, CALLER), Set.of()));

        read(get(BASE), caller())
                .andExpect(jsonPath("$.data.items[*].id", containsInAnyOrder(id(first), id(second))));

        verify(authServiceClient, times(1)).resolveAttendeeUserIds(anyString());
    }

    // ------------------------------------------------------- duplicate emails

    @Test
    void duplicateActiveAccounts_hideTheRowEverywhere() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(), Set.of(EMAIL)));

        assertHiddenEverywhere(interview);
    }

    // ------------------------------------------------------- inactive accounts

    @Test
    void inactiveCaller_whoIsSkippedByTheDirectory_isHiddenEverywhere() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(), Set.of()));

        assertHiddenEverywhere(interview);
    }

    @Test
    void inactiveCaller_besideAnActiveAccountWithTheSameEmail_isHidden_andTheActiveOneIsNot() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        // The directory skips the inactive account, so the email resolves to the active one.
        answer(directory(Map.of(EMAIL, 77), Set.of()));

        assertHiddenEverywhere(interview);
        read(get(detail(interview)), token(77, EMAIL)).andExpect(status().isOk());
    }

    @Test
    void emailBelongingToAnotherAccount_isHiddenEverywhere() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(directory(Map.of(EMAIL, 999), Set.of()));

        assertHiddenEverywhere(interview);
    }

    private void assertHiddenEverywhere(Interview interview) throws Exception {
        read(get(BASE), caller())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(0)));
        read(get(detail(interview)), caller()).andExpect(status().isNotFound());
        read(delete(detail(interview)), caller()).andExpect(status().isNotFound());
        mockMvc.perform(put(detail(interview) + "/reschedule")
                        .header("Authorization", "Bearer " + caller())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"startDate":"2026-12-02","startTime":"11:00","endTime":"12:00","mode":"ONLINE",
                                 "joinUrl":"https://meet.example.com/abc"}
                                """))
                .andExpect(status().isNotFound());
        read(get(detail(interview) + "/feedback"), caller()).andExpect(status().isNotFound());
        send(post(detail(interview) + "/feedback"), caller()).andExpect(status().isNotFound());
        send(put(detail(interview) + "/feedback"), caller()).andExpect(status().isNotFound());
        read(get(detail(interview) + "/feedbacks"), caller()).andExpect(status().isNotFound());

        assertNull(attendeeUserId(interview));
        assertEquals(0, feedbackRepository.findAll().size());
        assertEquals("SCHEDULED", jdbcTemplate.queryForObject(
                "select status from interviews where id = ?", String.class, interview.getId()));
    }

    // -------------------------------------------- auth-service failure (mocked)

    @Test
    void authFailure_list_hidesUnboundRows_butKeepsRowsWithAStoredId() throws Exception {
        save(TENANT_A, CREATOR, EMAIL, null);
        Interview bound = save(TENANT_A, CREATOR, "other@example.com", CALLER);
        answer(AttendeeDirectory.unavailable());

        read(get(BASE), caller())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].id", contains(id(bound))));
    }

    @Test
    void authFailure_singleInterviewCalls_return503_andSaveNothing() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        answer(AttendeeDirectory.unavailable());

        read(get(detail(interview)), caller()).andExpect(status().isServiceUnavailable());
        read(get(detail(interview) + "/feedback"), caller()).andExpect(status().isServiceUnavailable());
        send(post(detail(interview) + "/feedback"), caller()).andExpect(status().isServiceUnavailable());
        send(put(detail(interview) + "/feedback"), caller()).andExpect(status().isServiceUnavailable());

        assertNull(attendeeUserId(interview));
        assertEquals(0, feedbackRepository.findAll().size());
    }

    @Test
    void authFailure_doesNotAffectStoredIdAccess() throws Exception {
        Interview bound = save(TENANT_A, CREATOR, "other@example.com", CALLER);
        answer(AttendeeDirectory.unavailable());

        read(get(detail(bound)), caller()).andExpect(status().isOk());
        send(post(detail(bound) + "/feedback"), caller()).andExpect(status().isCreated());
    }

    // --------------------------------------------------------- no auth call

    @Test
    void noAuthCall_whenTheCallerHasNoMatchingUnboundRow() throws Exception {
        save(TENANT_A, CREATOR, "someone.else@example.com", null);
        Interview bound = save(TENANT_A, CREATOR, EMAIL, CALLER);

        read(get(BASE), caller()).andExpect(jsonPath("$.data.items[*].id", contains(id(bound))));

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void noAuthCall_forAStoredIdMatch_evenBesideAnUnboundRowWithTheirEmail() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, "other@example.com", CALLER);
        interview.addAttendee(EMAIL, null);
        interviewRepository.save(interview);

        read(get(detail(interview)), caller()).andExpect(status().isOk());
        send(post(detail(interview) + "/feedback"), caller()).andExpect(status().isCreated());

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
        assertNull(attendeeUserId(interview, EMAIL));
    }

    @Test
    void noAuthCall_forTheCreator_orForTenantWideRoles() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        String creator = TestJwtIssuer.accessToken(CREATOR, EMAIL, "RECRUITER", TENANT_A, STAFF_PERMS);
        String hr = TestJwtIssuer.accessToken(50, EMAIL, "HR_MANAGER", TENANT_A, STAFF_PERMS);

        read(get(detail(interview)), creator).andExpect(status().isOk());
        read(get(BASE), hr).andExpect(jsonPath("$.data.items[*].id", contains(id(interview))));
        read(get(detail(interview)), hr).andExpect(status().isOk());

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void noAuthCall_forAnotherTenantsUnboundRowWithTheSameEmail() throws Exception {
        Interview otherTenant = save(TENANT_B, CREATOR, EMAIL, null);

        read(get(BASE), caller()).andExpect(jsonPath("$.data.items", hasSize(0)));
        read(get(detail(otherTenant)), caller()).andExpect(status().isNotFound());

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    @Test
    void noEmailOnTheToken_seesNoUnboundRow_andCostsNoAuthCall() throws Exception {
        Interview interview = save(TENANT_A, CREATOR, EMAIL, null);
        String noEmail = token(CALLER, "no-address");

        read(get(BASE), noEmail).andExpect(jsonPath("$.data.items", hasSize(0)));
        read(get(detail(interview)), noEmail).andExpect(status().isNotFound());

        verify(authServiceClient, never()).resolveAttendeeUserIds(any());
    }

    // --------------------------------------------------------------- helpers

    private void answer(AttendeeDirectory directory) {
        when(authServiceClient.resolveAttendeeUserIds(anyString())).thenReturn(directory);
    }

    private static AttendeeDirectory directory(Map<String, Integer> userIds, Set<String> ambiguous) {
        return new AttendeeDirectory(true, userIds, ambiguous);
    }

    private Interview save(String tenantId, int creator, String email, Integer userId) {
        Interview interview = new Interview(tenantId, UUID.randomUUID(), 501, UUID.randomUUID(), creator,
                "Backend Engineer", "Technical", InterviewMode.ONLINE, START, START.plusHours(1));
        interview.addAttendee(email, userId);
        return interviewRepository.save(interview);
    }

    private Integer attendeeUserId(Interview interview) {
        return attendeeUserId(interview, EMAIL);
    }

    private Integer attendeeUserId(Interview interview, String email) {
        return jdbcTemplate.queryForObject(
                "select user_id from interview_attendees where interview_id = ? and email = ?",
                Integer.class, interview.getId(), email);
    }

    private static String id(Interview interview) {
        return interview.getId().toString();
    }

    private static String detail(Interview interview) {
        return BASE + "/" + interview.getId();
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

    private static String caller() {
        return token(CALLER, EMAIL);
    }

    private static String token(int userId, String username) {
        return TestJwtIssuer.accessToken(userId, username, "RECRUITER", TENANT_A, STAFF_PERMS);
    }
}
