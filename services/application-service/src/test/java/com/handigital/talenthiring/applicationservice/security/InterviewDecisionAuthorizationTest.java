package com.handigital.talenthiring.applicationservice.security;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.exception.ExternalServiceException;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1 Part B: l1/l2.select, l1/l2.reject and both no-show actions follow the single
 * hiring-manager rule in ApplicationService, with job.manage as the admin exemption:
 * a holder decides on any requisition, whoever is assigned, with no job lookup, and
 * including their own candidate. Every action in both request forms.
 *
 * Real DB (Testcontainers), real JWT filter; job-service is mocked at the client boundary.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(InterviewDecisionAuthorizationTest.TestJwtConfiguration.class)
class InterviewDecisionAuthorizationTest {

    private static final String TENANT = "interview-decision-tenant";
    private static final int ASSIGNED_HM = 77;
    private static final int OTHER_HM = 88;
    private static final int RECRUITER = 66;
    private static final int PANELIST = 55;

    private static final List<String> FEEDBACK = List.of("candidate.view", "interview.feedback", "bulk.manage");
    private static final List<String> ADMIN = List.of("candidate.view", "interview.feedback", "bulk.manage", "job.manage");

    /** One decision: the status it starts from, and its action and status request forms. */
    record Decision(ApplicationStatus from, ApplicationStatus to, String action, boolean reason) {

        String actionBody() {
            return "{\"action\":\"" + action + "\"" + (reason ? ",\"reason\":\"not a fit\"" : "") + "}";
        }

        String statusBody() {
            return "{\"status\":\"" + to + "\"" + (reason ? ",\"reason\":\"not a fit\"" : "") + "}";
        }
    }

    static Stream<Decision> decisions() {
        return Stream.of(
                new Decision(ApplicationStatus.L1_FEEDBACK, ApplicationStatus.L1_SELECTED, "l1.select", false),
                new Decision(ApplicationStatus.L1_FEEDBACK, ApplicationStatus.L1_REJECTED, "l1.reject", true),
                new Decision(ApplicationStatus.L2_FEEDBACK, ApplicationStatus.L2_SELECTED, "l2.select", false),
                new Decision(ApplicationStatus.L2_FEEDBACK, ApplicationStatus.L2_REJECTED, "l2.reject", true),
                new Decision(ApplicationStatus.L1_SCHEDULE, ApplicationStatus.NO_SHOW, "interview.no_show", false),
                new Decision(ApplicationStatus.L2_SCHEDULE, ApplicationStatus.CANDIDATE_NO_SHOW, "interview.candidate_no_show", false));
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private JobServiceClient jobServiceClient;
    @MockitoBean
    private CandidateServiceClient candidateServiceClient;
    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;

    private final UUID assignedJob = UUID.randomUUID();
    private final UUID unassignedJob = UUID.randomUUID();
    private final UUID missingJob = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer forwarded"));
        lenient().when(jobServiceClient.findJob(eq(assignedJob), anyString()))
                .thenReturn(Optional.of(new JobSummary(assignedJob, ASSIGNED_HM, "Assigned")));
        lenient().when(jobServiceClient.findJob(eq(unassignedJob), anyString()))
                .thenReturn(Optional.of(new JobSummary(unassignedJob, null, "Unassigned")));
        lenient().when(jobServiceClient.findJob(eq(missingJob), anyString())).thenReturn(Optional.empty());
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    // -------------------------------------------------- the job.manage exemption

    @ParameterizedTest
    @MethodSource("decisions")
    void jobManageHolder_decides_whenAnotherHmIsAssigned_withoutAJobLookup(Decision decision) throws Exception {
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application app = save(assignedJob, decision.from(), null);

            patchStatus(app, admin(1), body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(decision.to().name()));
        }
        verify(jobServiceClient, never()).findJob(any(), anyString());
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void jobManageHolder_decides_onTheirOwnCandidate_withAnotherHmAssigned(Decision decision) throws Exception {
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application app = save(assignedJob, decision.from(), 1);

            patchStatus(app, admin(1), body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(decision.to().name()));
        }
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void jobManageHolder_decides_whenJobServiceIsDown(Decision decision) throws Exception {
        lenient().when(jobServiceClient.findJob(any(), anyString())).thenThrow(new ExternalServiceException("down"));

        patchStatus(save(assignedJob, decision.from(), null), admin(1), decision.actionBody())
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void jobManageAloneDoesNotGrantTheTransition_withoutInterviewFeedback(Decision decision) throws Exception {
        String jobManageOnly = token(1, "management", List.of("candidate.view", "job.manage"));
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application app = save(assignedJob, decision.from(), null);

            patchStatus(app, jobManageOnly, body).andExpect(status().isForbidden());

            assertStatus(app, decision.from());
        }
    }

    // ----------------------------------------------------- the assigned manager

    @ParameterizedTest
    @MethodSource("decisions")
    void assignedHm_decides(Decision decision) throws Exception {
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application app = save(assignedJob, decision.from(), null);

            patchStatus(app, feedbackUser(ASSIGNED_HM), body)
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.status").value(decision.to().name()));
        }
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void assignedHmWhoIsTheRecruiter_isRefused_withoutJobManage(Decision decision) throws Exception {
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application app = save(assignedJob, decision.from(), ASSIGNED_HM);

            patchStatus(app, feedbackUser(ASSIGNED_HM), body).andExpect(status().isForbidden());

            assertStatus(app, decision.from());
        }
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void assignedHmWhoIsTheRecruiter_decides_withJobManage(Decision decision) throws Exception {
        patchStatus(save(assignedJob, decision.from(), ASSIGNED_HM), admin(ASSIGNED_HM), decision.actionBody())
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void otherHm_panelist_interviewCreator_recruiter_areRefused(Decision decision) throws Exception {
        // The interview's creator and its panelists mean nothing to this service, so
        // each is just another holder of interview.feedback who is not the assigned manager.
        for (int user : List.of(OTHER_HM, PANELIST)) {
            for (String body : List.of(decision.actionBody(), decision.statusBody())) {
                Application app = save(assignedJob, decision.from(), null);
                patchStatus(app, feedbackUser(user), body).andExpect(status().isForbidden());
                assertStatus(app, decision.from());
            }
        }
        Application own = save(assignedJob, decision.from(), RECRUITER);
        patchStatus(own, feedbackUser(RECRUITER), decision.actionBody()).andExpect(status().isForbidden());
        assertStatus(own, decision.from());
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void noHmAssigned_onlyJobManageDecides(Decision decision) throws Exception {
        for (String body : List.of(decision.actionBody(), decision.statusBody())) {
            Application refused = save(unassignedJob, decision.from(), null);
            patchStatus(refused, feedbackUser(OTHER_HM), body).andExpect(status().isForbidden());
            assertStatus(refused, decision.from());

            patchStatus(save(unassignedJob, decision.from(), null), admin(1), body).andExpect(status().isOk());
        }
    }

    // ------------------------------------------------------------- failure modes

    @ParameterizedTest
    @MethodSource("decisions")
    void jobServiceFailure_isNeverPermission(Decision decision) throws Exception {
        when(jobServiceClient.findJob(eq(assignedJob), anyString())).thenThrow(new ExternalServiceException("down"));
        Application app = save(assignedJob, decision.from(), null);

        patchStatus(app, feedbackUser(ASSIGNED_HM), decision.actionBody()).andExpect(status().isServiceUnavailable());

        assertStatus(app, decision.from());
    }

    @ParameterizedTest
    @MethodSource("decisions")
    void aMissingJob_denies(Decision decision) throws Exception {
        Application app = save(missingJob, decision.from(), null);

        patchStatus(app, feedbackUser(ASSIGNED_HM), decision.actionBody()).andExpect(status().isBadRequest());

        assertStatus(app, decision.from());
    }

    // ------------------------------------------------------------- other routes

    @ParameterizedTest
    @MethodSource("decisions")
    void theIdempotentBranch_appliesTheSameRule(Decision decision) throws Exception {
        Application atTarget = save(assignedJob, decision.to(), null);

        patchStatus(atTarget, feedbackUser(OTHER_HM), decision.actionBody()).andExpect(status().isForbidden());
        patchStatus(atTarget, feedbackUser(ASSIGNED_HM), decision.actionBody()).andExpect(status().isOk());
        patchStatus(atTarget, admin(1), decision.actionBody()).andExpect(status().isOk());
    }

    @Test
    void bulkStatus_appliesTheSameRules() throws Exception {
        Application assigned = save(assignedJob, ApplicationStatus.L1_FEEDBACK, null);
        Application unassigned = save(unassignedJob, ApplicationStatus.L1_FEEDBACK, null);
        Application own = save(assignedJob, ApplicationStatus.L1_FEEDBACK, ASSIGNED_HM);

        bulk(feedbackUser(ASSIGNED_HM), assigned, unassigned, own)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(1))
                .andExpect(jsonPath("$.data.skipped", hasSize(2)));
        assertStatus(assigned, ApplicationStatus.L1_SELECTED);
        assertStatus(unassigned, ApplicationStatus.L1_FEEDBACK);
        assertStatus(own, ApplicationStatus.L1_FEEDBACK);

        bulk(admin(1), unassigned, own)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(2));
        assertStatus(unassigned, ApplicationStatus.L1_SELECTED);
        assertStatus(own, ApplicationStatus.L1_SELECTED);
    }

    @Test
    void availableActions_offerOnlyWhatTheCallerMayTake() throws Exception {
        Application app = save(assignedJob, ApplicationStatus.L1_FEEDBACK, RECRUITER);

        for (String decision : List.of("l1.select", "l1.reject", "interview.no_show", "interview.candidate_no_show")) {
            actions(app, feedbackUser(ASSIGNED_HM)).andExpect(jsonPath("$.data[*].action", hasItem(decision)));
            actions(app, admin(1)).andExpect(jsonPath("$.data[*].action", hasItem(decision)));
            actions(app, admin(RECRUITER)).andExpect(jsonPath("$.data[*].action", hasItem(decision)));
            actions(app, feedbackUser(OTHER_HM)).andExpect(jsonPath("$.data[*].action", not(hasItem(decision))));
            actions(app, feedbackUser(RECRUITER)).andExpect(jsonPath("$.data[*].action", not(hasItem(decision))));
        }
    }

    // ----------------------------------------------------------------- helpers

    private ResultActions patchStatus(Application app, String token, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/{id}/status", app.getId())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private ResultActions actions(Application app, String token) throws Exception {
        return mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                .header("Authorization", "Bearer " + token));
    }

    private ResultActions bulk(String token, Application... apps) throws Exception {
        String ids = String.join("\",\"", Stream.of(apps).map(app -> app.getId().toString()).toList());
        return mockMvc.perform(post("/api/v1/applications/bulk-status")
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"applicationIds\":[\"" + ids + "\"],\"status\":\"L1_SELECTED\"}"));
    }

    private Application save(UUID jobId, ApplicationStatus status, Integer ownerUserId) {
        Application application = new Application();
        application.setTenantId(TENANT);
        application.setCandidateId((int) (Math.random() * 1_000_000) + 1);
        application.setJobId(jobId);
        application.setSource("PORTAL");
        application.setStatus(status.name());
        application.setRecruiterUserId(ownerUserId);
        return applicationRepository.save(application);
    }

    private void assertStatus(Application app, ApplicationStatus expected) {
        assertThat(applicationRepository.findById(app.getId()).orElseThrow().getStatus()).isEqualTo(expected.name());
    }

    private static String admin(int userId) {
        return token(userId, "management", ADMIN);
    }

    private static String feedbackUser(int userId) {
        return token(userId, "hiring_manager", FEEDBACK);
    }

    private static String token(int userId, String userType, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", userType + "." + userId)
                .claim("userType", userType)
                .claim("tenantId", TENANT)
                .claim("permissions", permissions)
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    @TestConfiguration
    static class TestJwtConfiguration {

        static final KeyPair KEY_PAIR = generateKeyPair();

        @Bean
        @Primary
        public PublicKey testJwtPublicKey() {
            return KEY_PAIR.getPublic();
        }

        private static KeyPair generateKeyPair() {
            try {
                KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
                generator.initialize(2048);
                return generator.generateKeyPair();
            } catch (Exception exception) {
                throw new IllegalStateException("Could not generate test RSA key pair", exception);
            }
        }
    }
}
