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
import org.junit.jupiter.params.provider.ValueSource;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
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
 * HM decisions (hm.approve / hm.reject / hm.return) are scoped to the job's
 * assigned hiring manager — Python's {@code _blocking_hiring_manager} — with
 * job.manage (Auth Service's admin-only permission) as the exemption. P1 step 2
 * tightens it: a requisition with no hiring manager is decided only by a
 * job.manage holder, and nobody else may decide on an application they own.
 * The same rule governs status updates (both request forms), the idempotent
 * "already there" path, available actions and bulk status. Tokens use the
 * lowercase userType values Auth Service issues.
 *
 * Real DB (P0-1 Testcontainers), real JWT filter; job-service is mocked at the
 * client boundary.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(HiringManagerDecisionAuthorizationTest.TestJwtConfiguration.class)
class HiringManagerDecisionAuthorizationTest {

    private static final String TENANT = "hm-decision-tenant";
    private static final String OTHER_TENANT = "hm-decision-other-tenant";
    private static final int ASSIGNED_HM = 77;
    private static final int OTHER_HM = 88;

    private static final List<String> HM_PERMS =
            List.of("candidate.view", "candidate.hm_review", "candidate.move", "bulk.manage");
    /** An is_admin role as Auth Service issues it: every permission, incl. job.manage. */
    private static final List<String> MANAGEMENT_PERMS =
            List.of("candidate.view", "candidate.hm_review", "candidate.move", "candidate.screen",
                    "bulk.manage", "job.manage", "job.approve");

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

    private final UUID jobOfAssignedHm = UUID.randomUUID();
    private final UUID jobOfOtherHm = UUID.randomUUID();
    private final UUID unassignedJob = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer forwarded"));
        lenient().when(jobServiceClient.findJob(eq(jobOfAssignedHm), anyString()))
                .thenReturn(Optional.of(new JobSummary(jobOfAssignedHm, ASSIGNED_HM, "Mine")));
        lenient().when(jobServiceClient.findJob(eq(jobOfOtherHm), anyString()))
                .thenReturn(Optional.of(new JobSummary(jobOfOtherHm, OTHER_HM, "Theirs")));
        lenient().when(jobServiceClient.findJob(eq(unassignedJob), anyString()))
                .thenReturn(Optional.of(new JobSummary(unassignedJob, null, "Nobody's")));
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    // ------------------------------------------------------- admin-equivalent

    @Test
    void lowercaseManagementWithJobManage_canApproveAnotherHmsJob_withoutAJobLookup() throws Exception {
        Application app = inReview(TENANT, jobOfOtherHm);

        approve(app, management(TENANT), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));

        verify(jobServiceClient, never()).findJob(any(), anyString());
    }

    @Test
    void jobManageAloneDoesNotGrantTheTransitionPermission() throws Exception {
        Application app = inReview(TENANT, jobOfOtherHm);
        String jobManageOnly = token(2, "management", TENANT, List.of("candidate.view", "job.manage"));

        approve(app, jobManageOnly, "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ------------------------------------------- ownership, both request forms

    @ParameterizedTest
    @ValueSource(strings = {"{\"action\":\"hm.approve\"}", "{\"status\":\"INTERVIEW_READY\"}"})
    void assignedHm_canApprove_inEitherRequestForm(String body) throws Exception {
        Application app = inReview(TENANT, jobOfAssignedHm);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"hm.approve\"}",
            "{\"status\":\"INTERVIEW_READY\"}",
            "{\"action\":\"hm.reject\",\"reason\":\"not a fit\"}",
            "{\"status\":\"SCREEN_REJECTED\",\"reason\":\"not a fit\"}",
            "{\"action\":\"hm.return\",\"reason\":\"needs more screening\"}"
    })
    void aDifferentHm_cannotDecideOnAnotherHmsJob_inEitherRequestForm(String body) throws Exception {
        Application app = inReview(TENANT, jobOfOtherHm);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), body)
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ------------------------------------------- unassigned requisition (P1 step 2)

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"action\":\"hm.approve\"}",
            "{\"status\":\"INTERVIEW_READY\"}",
            "{\"action\":\"hm.reject\",\"reason\":\"not a fit\"}",
            "{\"action\":\"hm.return\",\"reason\":\"needs more screening\"}"
    })
    void unassignedJob_isNotDecidedByARecruiterHoldingCandidateHmReview(String body) throws Exception {
        Application app = inReview(TENANT, unassignedJob);
        String recruiterWithHmReview = token(30, "recruiter", TENANT,
                List.of("candidate.view", "candidate.hm_review"));

        approve(app, recruiterWithHmReview, body)
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void unassignedJob_isNotDecidedByAHiringManagerEither() throws Exception {
        Application app = inReview(TENANT, unassignedJob);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void unassignedJob_isDecidedByAJobManageHolder() throws Exception {
        Application app = inReview(TENANT, unassignedJob);

        approve(app, management(TENANT), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));
    }

    // ----------------------------------------------- recruiter self-approval

    @Test
    void aRecruiterCannotApproveTheirOwnCandidate_evenAsTheAssignedHm() throws Exception {
        // The recruiter who owns the application is also the requisition's HM.
        Application app = save(TENANT, jobOfAssignedHm, ApplicationStatus.HIRING_MANAGER_REVIEW, ASSIGNED_HM);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value(
                        "You cannot take the hiring-manager decision on a candidate you own."));
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void aRecruiterCannotDecideOnTheirOwnCandidate_onAnUnassignedJob() throws Exception {
        String ownerRecruiter = token(30, "recruiter", TENANT, List.of("candidate.view", "candidate.hm_review"));
        Application app = save(TENANT, unassignedJob, ApplicationStatus.HIRING_MANAGER_REVIEW, 30);

        approve(app, ownerRecruiter, "{\"action\":\"hm.reject\",\"reason\":\"self\"}")
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
        verify(jobServiceClient, never()).findJob(any(), anyString());
    }

    @Test
    void theAssignedHm_canDecideOnAnotherRecruitersCandidate() throws Exception {
        Application app = save(TENANT, jobOfAssignedHm, ApplicationStatus.HIRING_MANAGER_REVIEW, 30);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isOk());
    }

    @Test
    void aJobManageHolder_mayDecideOnAnApplicationTheyCreated() throws Exception {
        // Approved design: job.manage (admin roles) is the tenant-wide exemption.
        Application app = save(TENANT, unassignedJob, ApplicationStatus.HIRING_MANAGER_REVIEW, 1);

        approve(app, management(TENANT), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isOk());
    }

    // ---------------------------------------------------- unauthorized users

    @Test
    void theAssignedHm_withoutCandidateHmReview_cannotDecide() throws Exception {
        Application app = inReview(TENANT, jobOfAssignedHm);
        String hmWithoutPermission = token(ASSIGNED_HM, "hiring_manager", TENANT,
                List.of("candidate.view", "candidate.move"));

        approve(app, hmWithoutPermission, "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void aPanelist_cannotDecide() throws Exception {
        Application app = inReview(TENANT, jobOfAssignedHm);
        String panelist = token(55, "interview_panelist", TENANT,
                List.of("candidate.view", "interview.feedback"));

        approve(app, panelist, "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // -------------------------------------- already decided (idempotent path)

    @Test
    void repeatingAnApprovalThatAlreadyHappened_stillRequiresTheAssignedHm() throws Exception {
        Application app = save(TENANT, jobOfOtherHm, ApplicationStatus.INTERVIEW_READY, null);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isForbidden());
        approve(app, hiringManager(TENANT, OTHER_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("INTERVIEW_READY"));
    }

    // -------------------------------------------- endpoint parity (/actions)

    /** Who may decide, for each case: /actions must offer hm.approve exactly when PATCH accepts it. */
    private enum Scenario {
        ASSIGNED_HM_ON_OWN_REQUISITION(true),
        OTHER_HM_ON_SOMEONE_ELSES_REQUISITION(false),
        HM_ON_UNASSIGNED_REQUISITION(false),
        RECRUITER_WITH_HM_REVIEW_ON_UNASSIGNED_REQUISITION(false),
        OWNER_WHO_IS_ALSO_THE_ASSIGNED_HM(false),
        JOB_MANAGE_ON_UNASSIGNED_REQUISITION(true),
        JOB_MANAGE_ON_SOMEONE_ELSES_REQUISITION(true);

        final boolean allowed;

        Scenario(boolean allowed) {
            this.allowed = allowed;
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(Scenario.class)
    void availableActions_andTheStatusEndpoint_agree(Scenario scenario) throws Exception {
        Application app;
        String actor;
        switch (scenario) {
            case ASSIGNED_HM_ON_OWN_REQUISITION -> {
                app = inReview(TENANT, jobOfAssignedHm);
                actor = hiringManager(TENANT, ASSIGNED_HM);
            }
            case OTHER_HM_ON_SOMEONE_ELSES_REQUISITION -> {
                app = inReview(TENANT, jobOfOtherHm);
                actor = hiringManager(TENANT, ASSIGNED_HM);
            }
            case HM_ON_UNASSIGNED_REQUISITION -> {
                app = inReview(TENANT, unassignedJob);
                actor = hiringManager(TENANT, ASSIGNED_HM);
            }
            case RECRUITER_WITH_HM_REVIEW_ON_UNASSIGNED_REQUISITION -> {
                app = inReview(TENANT, unassignedJob);
                actor = token(30, "recruiter", TENANT, List.of("candidate.view", "candidate.hm_review"));
            }
            case OWNER_WHO_IS_ALSO_THE_ASSIGNED_HM -> {
                app = save(TENANT, jobOfAssignedHm, ApplicationStatus.HIRING_MANAGER_REVIEW, ASSIGNED_HM);
                actor = hiringManager(TENANT, ASSIGNED_HM);
            }
            case JOB_MANAGE_ON_UNASSIGNED_REQUISITION -> {
                app = inReview(TENANT, unassignedJob);
                actor = management(TENANT);
            }
            default -> {
                app = inReview(TENANT, jobOfOtherHm);
                actor = management(TENANT);
            }
        }

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + actor))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action",
                        scenario.allowed ? hasItems("hm.approve", "hm.reject", "hm.return")
                                : not(hasItem("hm.approve"))))
                .andExpect(jsonPath("$.data[*].action",
                        scenario.allowed ? hasItem("hm.return") : not(hasItem("hm.return"))));

        approve(app, actor, "{\"action\":\"hm.approve\"}")
                .andExpect(scenario.allowed ? status().isOk() : status().isForbidden());
        assertStatus(app, scenario.allowed ? ApplicationStatus.INTERVIEW_READY : ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ------------------------------------------------------------- fail closed

    @Test
    void aJobThatCannotBeResolved_doesNotAuthorizeAnHmDecision() throws Exception {
        UUID vanished = UUID.randomUUID();
        when(jobServiceClient.findJob(eq(vanished), anyString())).thenReturn(Optional.empty());
        Application app = inReview(TENANT, vanished);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isBadRequest());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.approve"))));
    }

    @Test
    void aJobServiceOutage_doesNotAuthorizeAnHmDecision() throws Exception {
        UUID unreachable = UUID.randomUUID();
        when(jobServiceClient.findJob(eq(unreachable), anyString()))
                .thenThrow(new ExternalServiceException("job-service is unavailable"));
        Application app = inReview(TENANT, unreachable);

        approve(app, hiringManager(TENANT, ASSIGNED_HM), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isServiceUnavailable());
        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isServiceUnavailable());
    }

    // ------------------------------------------------------- available actions

    @Test
    void availableActions_hideHmDecisionsFromANonAssignedHm_butKeepOtherActions() throws Exception {
        Application app = inReview(TENANT, jobOfOtherHm);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.approve"))))
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.reject"))))
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.return"))))
                .andExpect(jsonPath("$.data[*].action", hasItem("pipeline.hold")));
    }

    @Test
    void availableActions_showHmDecisionsToTheAssignedHm() throws Exception {
        Application app = inReview(TENANT, jobOfAssignedHm);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", hasItems("hm.approve", "hm.reject", "hm.return")));
    }

    @Test
    void availableActions_showHmDecisionsToAJobManageHolder_onAnotherHmsJob() throws Exception {
        Application app = inReview(TENANT, jobOfOtherHm);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + management(TENANT)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", hasItems("hm.approve", "hm.reject", "hm.return")));

        verify(jobServiceClient, never()).findJob(any(), anyString());
    }

    @Test
    void availableActions_onAnUnassignedJob_hideHmDecisionsFromNonAdmins() throws Exception {
        Application app = inReview(TENANT, unassignedJob);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.approve"))))
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.reject"))))
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.return"))))
                .andExpect(jsonPath("$.data[*].action", hasItem("pipeline.hold")));
    }

    @Test
    void availableActions_hideHmDecisionsFromTheOwningRecruiter_evenAsTheAssignedHm() throws Exception {
        Application app = save(TENANT, jobOfAssignedHm, ApplicationStatus.HIRING_MANAGER_REVIEW, ASSIGNED_HM);

        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].action", not(hasItem("hm.approve"))));
    }

    @Test
    void bulkHmApprove_onAnUnassignedJob_isSkippedForAHiringManager() throws Exception {
        Application app = inReview(TENANT, unassignedJob);

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicationIds\":[\"" + app.getId() + "\"],\"status\":\"INTERVIEW_READY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(0))
                .andExpect(jsonPath("$.data.skipped", hasSize(1)));

        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ------------------------------------------------------------------- bulk

    @Test
    void bulkHmApprove_checksEachRecordsOwnership() throws Exception {
        Application mine = inReview(TENANT, jobOfAssignedHm);
        Application theirs = inReview(TENANT, jobOfOtherHm);

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicationIds\":[\"" + mine.getId() + "\",\"" + theirs.getId() + "\"],"
                                + "\"status\":\"INTERVIEW_READY\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(1))
                .andExpect(jsonPath("$.data.skipped", hasSize(1)))
                .andExpect(jsonPath("$.data.skipped[0].id").value(theirs.getId().toString()));

        assertStatus(mine, ApplicationStatus.INTERVIEW_READY);
        assertStatus(theirs, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void bulkHmReject_isStillRefusedBecauseItNeedsAReason() throws Exception {
        Application mine = inReview(TENANT, jobOfAssignedHm);

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + hiringManager(TENANT, ASSIGNED_HM))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicationIds\":[\"" + mine.getId() + "\"],\"status\":\"SCREEN_REJECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(0))
                .andExpect(jsonPath("$.data.skipped", hasSize(1)));

        assertStatus(mine, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ---------------------------------------------------- hm.send stays unscoped

    @Test
    void hmSend_isNotHmOwnerScoped_andStillNeedsCandidateScreen() throws Exception {
        Application app = save(TENANT, jobOfOtherHm, ApplicationStatus.JD_CONFIRMED);
        String recruiter = token(30, "recruiter", TENANT, List.of("candidate.view", "candidate.screen"));

        approve(app, recruiter, "{\"action\":\"hm.send\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("HIRING_MANAGER_REVIEW"));
        verify(jobServiceClient, never()).findJob(any(), anyString());

        Application another = save(TENANT, jobOfOtherHm, ApplicationStatus.JD_CONFIRMED);
        approve(another, hiringManager(TENANT, OTHER_HM), "{\"action\":\"hm.send\"}")
                .andExpect(status().isForbidden());
    }

    // ------------------------------------------------------------------ tenant

    @Test
    void anotherTenantsHm_cannotSeeOrDecideOnTheApplication() throws Exception {
        Application app = inReview(TENANT, jobOfAssignedHm);
        String sameIdOtherTenant = hiringManager(OTHER_TENANT, ASSIGNED_HM);

        approve(app, sameIdOtherTenant, "{\"action\":\"hm.approve\"}")
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + sameIdOtherTenant))
                .andExpect(status().isNotFound());

        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
        verify(jobServiceClient, never()).findJob(any(), anyString());
    }

    @Test
    void anotherTenantsAdmin_cannotSeeOrDecideOnTheApplication() throws Exception {
        Application app = inReview(TENANT, unassignedJob);

        approve(app, management(OTHER_TENANT), "{\"action\":\"hm.approve\"}")
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/applications/{id}/actions", app.getId())
                        .header("Authorization", "Bearer " + management(OTHER_TENANT)))
                .andExpect(status().isNotFound());

        assertStatus(app, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    // ----------------------------------------------------------------- helpers

    private ResultActions approve(Application app, String token, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/{id}/status", app.getId())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Application inReview(String tenant, UUID jobId) {
        return save(tenant, jobId, ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    private Application save(String tenant, UUID jobId, ApplicationStatus status) {
        return save(tenant, jobId, status, null);
    }

    /** @param ownerUserId the owning recruiter (recruiter_user_id), or null for a legacy row with none */
    private Application save(String tenant, UUID jobId, ApplicationStatus status, Integer ownerUserId) {
        Application application = new Application();
        application.setTenantId(tenant);
        application.setCandidateId((int) (Math.random() * 1_000_000) + 1);
        application.setJobId(jobId);
        application.setSource("PORTAL");
        application.setStatus(status.name());
        application.setRecruiterUserId(ownerUserId);
        return applicationRepository.save(application);
    }

    private void assertStatus(Application app, ApplicationStatus expected) {
        assertThat(applicationRepository.findById(app.getId()).orElseThrow().getStatus())
                .isEqualTo(expected.name());
    }

    private static String management(String tenant) {
        return token(1, "management", tenant, MANAGEMENT_PERMS);
    }

    private static String hiringManager(String tenant, int userId) {
        return token(userId, "hiring_manager", tenant, HM_PERMS);
    }

    private static String token(int userId, String userType, String tenant, List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", userType + "." + userId)
                .claim("userType", userType)
                .claim("tenantId", tenant)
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
