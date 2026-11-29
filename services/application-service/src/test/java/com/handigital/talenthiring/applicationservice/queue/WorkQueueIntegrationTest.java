package com.handigital.talenthiring.applicationservice.queue;

import com.handigital.talenthiring.applicationservice.client.AuthServiceClient;
import com.handigital.talenthiring.applicationservice.client.CandidateQueueRow;
import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobSummary;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import com.handigital.talenthiring.applicationservice.service.WorkQueue;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Collection;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Work queues are the ONLY recruiter/hiring-manager-scoped reads, matching
 * the Python reference ({@code CandidateService._queue_scope},
 * {@code _queue_job_scope}, {@code tests/test_work_queues.py}).
 *
 * Real DB (P0-1 Testcontainers), real JWT filter and permission checks.
 * candidate-service, job-service and auth-service are mocked at the client
 * boundary, so no request leaves the test JVM.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(WorkQueueIntegrationTest.TestJwtConfiguration.class)
@TestPropertySource(properties = "auth-service.base-url=http://127.0.0.1:9")
class WorkQueueIntegrationTest {

    private static final String TENANT = "queue-tenant";
    private static final String OTHER_TENANT = "queue-other-tenant";

    private static final List<String> RECRUITER_PERMS =
            List.of("candidate.view", "candidate.screen", "candidate.move");
    private static final List<String> HM_PERMS =
            List.of("candidate.view", "candidate.hm_review");
    private static final List<String> MANAGEMENT_PERMS =
            List.of("candidate.view", "candidate.screen", "candidate.move", "candidate.hm_review");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @MockitoBean
    private AuthServiceClient authServiceClient;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;

    private final UUID job = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer forwarded"));
        // Display fields for any page of rows: echo back whichever ids were asked for.
        lenient().when(candidateServiceClient.findByIds(anyCollection(), anyString()))
                .thenAnswer(invocation -> {
                    Collection<Integer> ids = invocation.getArgument(0);
                    return ids.stream().map(id -> row(id, ownerOf(id))).toList();
                });
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    // ------------------------------------------------------------ recruiter scope

    @Test
    void recruiter_seesOnlyApplicationsOfCandidatesTheyOwn() throws Exception {
        save(TENANT, 101, job, ApplicationStatus.SCREENING);   // Asha's
        save(TENANT, 102, job, ApplicationStatus.SCREENING);   // Ravi's
        when(authServiceClient.currentUserName(anyString())).thenReturn(Optional.of("Asha"));
        when(candidateServiceClient.findByRecruiter(eq("Asha"), anyString())).thenReturn(List.of(row(101, "Asha")));

        String token = token(10, "asha.k", "RECRUITER", TENANT, RECRUITER_PERMS);

        mockMvc.perform(get("/api/v1/applications/queues").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.key=='screening')].count", hasItem(1)));

        mockMvc.perform(get("/api/v1/applications/queues/screening").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].candidateId").value(101))
                .andExpect(jsonPath("$.data.items[0].recruiter").value("Asha"))
                .andExpect(jsonPath("$.data.items[0].status").value("SCREENING"));
    }

    @Test
    void recruiterScope_comparesTheDisplayName_notTheJwtUsername() throws Exception {
        save(TENANT, 101, job, ApplicationStatus.SCREENING);
        when(authServiceClient.currentUserName(anyString())).thenReturn(Optional.of("Asha"));
        when(candidateServiceClient.findByRecruiter(eq("Asha"), anyString())).thenReturn(List.of(row(101, "Asha")));

        mockMvc.perform(get("/api/v1/applications/queues/screening")
                        .header("Authorization", "Bearer " + token(10, "asha.k", "RECRUITER", TENANT, RECRUITER_PERMS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));

        verify(candidateServiceClient).findByRecruiter(eq("Asha"), anyString());
        verify(candidateServiceClient, never()).findByRecruiter(eq("asha.k"), anyString());
    }

    // ------------------------------------------------------- hiring-manager scope

    @Test
    void hiringManager_seesOwnAndUnassignedJobs_notOtherManagersOrUnresolvableJobs() throws Exception {
        UUID mine = UUID.randomUUID();
        UUID someoneElses = UUID.randomUUID();
        UUID unassigned = UUID.randomUUID();
        UUID gone = UUID.randomUUID();
        Application onMine = save(TENANT, 201, mine, ApplicationStatus.HIRING_MANAGER_REVIEW);
        save(TENANT, 202, someoneElses, ApplicationStatus.HIRING_MANAGER_REVIEW);
        Application onUnassigned = save(TENANT, 203, unassigned, ApplicationStatus.HIRING_MANAGER_REVIEW);
        save(TENANT, 204, gone, ApplicationStatus.HIRING_MANAGER_REVIEW);

        when(jobServiceClient.findJob(eq(mine), anyString())).thenReturn(Optional.of(new JobSummary(mine, 77, "A")));
        when(jobServiceClient.findJob(eq(someoneElses), anyString()))
                .thenReturn(Optional.of(new JobSummary(someoneElses, 88, "B")));
        when(jobServiceClient.findJob(eq(unassigned), anyString()))
                .thenReturn(Optional.of(new JobSummary(unassigned, null, "C")));
        when(jobServiceClient.findJob(eq(gone), anyString())).thenReturn(Optional.empty());

        String token = token(77, "hm.user", "HIRING_MANAGER", TENANT, HM_PERMS);

        mockMvc.perform(get("/api/v1/applications/queues").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].key").value("hm_review"))
                .andExpect(jsonPath("$.data[0].count").value(2));

        mockMvc.perform(get("/api/v1/applications/queues/hm_review").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items[*].applicationId", containsInAnyOrder(
                        onMine.getId().toString(), onUnassigned.getId().toString())));

        verify(authServiceClient, never()).currentUserName(anyString());
    }

    // ------------------------------------------------------------- unscoped roles

    @Test
    void management_isUnscopedWithinItsTenant() throws Exception {
        save(TENANT, 101, job, ApplicationStatus.SCREENING);
        save(TENANT, 102, job, ApplicationStatus.SCREENING);
        save(OTHER_TENANT, 103, job, ApplicationStatus.SCREENING);

        mockMvc.perform(get("/api/v1/applications/queues/screening")
                        .header("Authorization", "Bearer " + token(1, "boss", "MANAGEMENT", TENANT, MANAGEMENT_PERMS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(2))
                .andExpect(jsonPath("$.data.items[*].candidateId", containsInAnyOrder(101, 102)));

        verify(authServiceClient, never()).currentUserName(anyString());
        verify(candidateServiceClient, never()).findByRecruiter(anyString(), anyString());
    }

    @Test
    void tenantIsolation_aRecruitersQueueNeverIncludesAnotherTenantsRowsForTheSameOwner() throws Exception {
        save(TENANT, 101, job, ApplicationStatus.SCREENING);
        // Same candidate id and owner name in another tenant — must not leak in.
        save(OTHER_TENANT, 101, job, ApplicationStatus.SCREENING);
        when(authServiceClient.currentUserName(anyString())).thenReturn(Optional.of("Asha"));
        when(candidateServiceClient.findByRecruiter(eq("Asha"), anyString())).thenReturn(List.of(row(101, "Asha")));

        mockMvc.perform(get("/api/v1/applications/queues/screening")
                        .header("Authorization", "Bearer " + token(10, "asha.k", "RECRUITER", TENANT, RECRUITER_PERMS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.total").value(1));
    }

    // ----------------------------------------------------- queue ownership / keys

    @Test
    void aQueueTheRoleDoesNotOwn_andAnUnknownKey_areBoth404() throws Exception {
        String recruiter = token(10, "asha.k", "RECRUITER", TENANT, RECRUITER_PERMS);

        mockMvc.perform(get("/api/v1/applications/queues/hm_review").header("Authorization", "Bearer " + recruiter))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/applications/queues/no_such_queue").header("Authorization", "Bearer " + recruiter))
                .andExpect(status().isNotFound());
    }

    @Test
    void queuesRequireCandidateView() throws Exception {
        mockMvc.perform(get("/api/v1/applications/queues")
                        .header("Authorization", "Bearer " + token(5, "x", "RECRUITER", TENANT, List.of("candidate.screen"))))
                .andExpect(status().isForbidden());
    }

    // ------------------------- the queue rule does NOT leak into ordinary reads

    @Test
    void ordinaryApplicationReads_remainUnscopedForARecruiter() throws Exception {
        save(TENANT, 101, job, ApplicationStatus.SCREENING);          // Asha's
        Application ravis = save(TENANT, 102, job, ApplicationStatus.SCREENING);
        String token = token(10, "asha.k", "RECRUITER", TENANT, RECRUITER_PERMS);

        mockMvc.perform(get("/api/v1/applications").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));
        mockMvc.perform(get("/api/v1/applications/" + ravis.getId()).header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.candidateId").value(102));
        mockMvc.perform(get("/api/v1/applications/by-status/SCREENING").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(2)));

        verify(authServiceClient, never()).currentUserName(anyString());
        verify(candidateServiceClient, never()).findByRecruiter(anyString(), anyString());
    }

    // ---------------------------------------------------------------- definitions

    @Test
    void everyQueueIsConsistentWithTheTransitionGraph() {
        assertThat(WorkQueue.validate()).isEmpty();
        assertThat(WorkQueue.QUEUES).extracting(WorkQueue::key).containsExactly(
                "screening", "ready_for_hm", "hm_review", "interviews_assigned", "feedback_pending",
                "interview_scheduling", "negotiation", "offers", "parked");
        assertThat(WorkQueue.QUEUES.get(0).statuses()).contains(ApplicationStatus.SCREENING);
        assertThat(WorkQueue.QUEUES.get(2).statuses()).containsExactly(ApplicationStatus.HIRING_MANAGER_REVIEW);
    }

    @Test
    void aRoleOnlyGetsTheQueuesItsPermissionsCanClear() {
        assertThat(WorkQueue.queuesFor(HM_PERMS)).extracting(WorkQueue::key).containsExactly("hm_review");
        assertThat(WorkQueue.queuesFor(RECRUITER_PERMS)).extracting(WorkQueue::key)
                .containsExactly("screening", "ready_for_hm", "parked");
        assertThat(WorkQueue.queuesFor(List.of("candidate.view"))).isEmpty();
    }

    // ------------------------------------------------------------------ helpers

    private static final Map<Integer, String> OWNERS = Map.of(101, "Asha", 102, "Ravi");

    private static String ownerOf(Integer candidateId) {
        return OWNERS.get(candidateId);
    }

    private static CandidateQueueRow row(Integer id, String recruiter) {
        return new CandidateQueueRow(id, "Candidate " + id, "Engineer", "Client", recruiter);
    }

    private Application save(String tenant, Integer candidateId, UUID jobId, ApplicationStatus status) {
        Application application = new Application();
        application.setTenantId(tenant);
        application.setCandidateId(candidateId);
        application.setJobId(jobId);
        application.setSource("PORTAL");
        application.setStatus(status.name());
        return applicationRepository.save(application);
    }

    private static String token(Integer userId, String username, String userType, String tenant,
                                List<String> permissions) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(userId))
                .claim("username", username)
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
