package com.handigital.talenthiring.applicationservice.pipeline;

import com.handigital.talenthiring.applicationservice.client.CandidateServiceClient;
import com.handigital.talenthiring.applicationservice.client.JobServiceClient;
import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.ApplicationStatusHistory;
import com.handigital.talenthiring.applicationservice.event.ApplicationStatusChangedEvent;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.ApplicationStatusHistoryRepository;
import com.handigital.talenthiring.applicationservice.security.CurrentRequestTokenResolver;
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
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.OffsetDateTime;
import java.util.Date;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A genuine single-application move INTO SCREENING_SELECTED automatically
 * transitions the application to JD_SHARED so the candidate can review the
 * job description and confirm or decline inside the authenticated candidate portal.
 * Real DB (P0-1 Testcontainers), real JWT filter.
 */
@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(JdShareOnScreeningSelectedTest.TestJwtConfiguration.class)
class JdShareOnScreeningSelectedTest {

    private static final String TENANT = "jd-share-tenant";
    private static final String OTHER_TENANT = "jd-share-other-tenant";
    private static final List<String> RECRUITER_PERMS =
            List.of("candidate.view", "candidate.screen", "candidate.move", "bulk.manage");

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ApplicationRepository applicationRepository;
    @Autowired
    private ApplicationStatusHistoryRepository historyRepository;
    @Autowired
    private ApplicationEvents events;

    @MockitoBean
    private CurrentRequestTokenResolver tokenResolver;
    @MockitoBean
    private JobServiceClient jobServiceClient;
    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @BeforeEach
    void setUp() {
        lenient().when(tokenResolver.currentBearerToken()).thenReturn(Optional.of("Bearer forwarded"));
    }

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    // ------------------------------------------------------------ the hook

    @ParameterizedTest
    @ValueSource(strings = {"{\"action\":\"screening.select\"}", "{\"status\":\"SCREENING_SELECTED\"}"})
    void selectingFromScreening_sharesTheJd_inEitherRequestForm(String body) throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING);

        patchStatus(app, recruiter(TENANT), body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_SHARED"));

        assertThat(statusOf(app)).isEqualTo("JD_SHARED");

        // History: the recruiter's move, then the automatic JD share.
        List<ApplicationStatusHistory> history =
                historyRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT, app.getId());
        assertThat(history).extracting(ApplicationStatusHistory::getFromStatus, ApplicationStatusHistory::getToStatus,
                        ApplicationStatusHistory::getAction)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("SCREENING", "SCREENING_SELECTED", "screening.select"),
                        org.assertj.core.groups.Tuple.tuple("SCREENING_SELECTED", "JD_SHARED", "jd.share"));
        assertThat(history).allSatisfy(h -> assertThat(h.getActorUserId()).isEqualTo(30));

        // Both moves are published as status-change events, as before.
        assertThat(events.stream(ApplicationStatusChangedEvent.class))
                .extracting(ApplicationStatusChangedEvent::toStatus)
                .containsExactly("SCREENING_SELECTED", "JD_SHARED");
    }

    @Test
    void candidatePortalEndpoint_letsTheCandidateConfirm_andTheApplicationReachesJdConfirmed() throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING);
        patchStatus(app, recruiter(TENANT), "{\"action\":\"screening.select\"}").andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/applications/my-applications/{id}/jd-confirmation", app.getId())
                        .header("Authorization", "Bearer " + candidateToken(app.getCandidateId(), TENANT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"agree\":true}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_CONFIRMED"));

        assertThat(statusOf(app)).isEqualTo("JD_CONFIRMED");
    }

    // --------------------------------------------------- when it must NOT fire

    @Test
    void aSameStatusUpdate_onScreeningSelected_issuesNoExtraTransition() throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING_SELECTED);

        patchStatus(app, recruiter(TENANT), "{\"status\":\"SCREENING_SELECTED\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SCREENING_SELECTED"));

        assertThat(statusOf(app)).isEqualTo("SCREENING_SELECTED");
        assertThat(historyRepository.findByTenantIdAndApplicationIdOrderByCreatedAtAsc(TENANT, app.getId()))
                .extracting(ApplicationStatusHistory::getAction)
                .doesNotContain("jd.share");
    }

    @Test
    void anApplicationAlreadyJdConfirmed_cannotBeSelected() throws Exception {
        Application app = save(TENANT, ApplicationStatus.JD_CONFIRMED);

        patchStatus(app, recruiter(TENANT), "{\"action\":\"screening.select\"}")
                .andExpect(status().isBadRequest());

        assertThat(statusOf(app)).isEqualTo("JD_CONFIRMED");
    }

    /**
     * Documents the current (deliberately conservative) behaviour: an
     * application that confirmed a JD earlier and is re-selected (e.g. after
     * HOLD) is asked to confirm again.
     */
    @Test
    void reSelectingAPreviouslyConfirmedApplication_sharesTheJdAgain_noFastForward() throws Exception {
        Application app = save(TENANT, ApplicationStatus.HOLD);
        app.setJdConfirmedAt(OffsetDateTime.now().minusDays(1));
        applicationRepository.save(app);

        patchStatus(app, recruiter(TENANT), "{\"action\":\"screening.select\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("JD_SHARED"));
    }

    @Test
    void bulkSelection_isUnchanged_staysScreeningSelected() throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING);

        mockMvc.perform(post("/api/v1/applications/bulk-status")
                        .header("Authorization", "Bearer " + recruiter(TENANT))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"applicationIds\":[\"" + app.getId() + "\"],\"status\":\"SCREENING_SELECTED\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.affected").value(1));

        assertThat(statusOf(app)).isEqualTo("SCREENING_SELECTED");
    }

    // ----------------------------------------- authorization is unchanged

    @Test
    void withoutCandidateScreen_theSelectIsRefused() throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING);
        String viewer = token(31, "interviewer", TENANT, List.of("candidate.view", "candidate.move"));

        patchStatus(app, viewer, "{\"action\":\"screening.select\"}")
                .andExpect(status().isForbidden());

        assertThat(statusOf(app)).isEqualTo("SCREENING");
    }

    @Test
    void anotherTenant_cannotSelect() throws Exception {
        Application app = save(TENANT, ApplicationStatus.SCREENING);

        patchStatus(app, recruiter(OTHER_TENANT), "{\"action\":\"screening.select\"}")
                .andExpect(status().isNotFound());

        assertThat(statusOf(app)).isEqualTo("SCREENING");
    }

    @Test
    void aWrongStatusForTheAction_isStillRejected() throws Exception {
        Application app = save(TENANT, ApplicationStatus.L1_SCHEDULE);

        patchStatus(app, recruiter(TENANT), "{\"action\":\"screening.select\"}")
                .andExpect(status().isBadRequest());

        assertThat(statusOf(app)).isEqualTo("L1_SCHEDULE");
    }

    // ----------------------------------------------------------------- helpers

    private ResultActions patchStatus(Application app, String token, String body) throws Exception {
        return mockMvc.perform(patch("/api/v1/applications/{id}/status", app.getId())
                .header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private Application save(String tenant, ApplicationStatus status) {
        Application application = new Application();
        application.setTenantId(tenant);
        application.setCandidateId((int) (Math.random() * 1_000_000) + 1);
        application.setJobId(UUID.randomUUID());
        application.setSource("PORTAL");
        application.setStatus(status.name());
        return applicationRepository.save(application);
    }

    private String statusOf(Application app) {
        return applicationRepository.findById(app.getId()).orElseThrow().getStatus();
    }

    private static String recruiter(String tenant) {
        return token(30, "recruiter", tenant, RECRUITER_PERMS);
    }

    private static String candidateToken(int candidateId, String tenant) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .subject(String.valueOf(candidateId))
                .claim("username", "candidate." + candidateId)
                .claim("userType", "CANDIDATE")
                .claim("candidateId", candidateId)
                .claim("tenantId", tenant)
                .claim("permissions", List.of("candidate_portal.view"))
                .claim("type", "access")
                .issuedAt(new Date(now))
                .expiration(new Date(now + 5 * 60 * 1000))
                .signWith(TestJwtConfiguration.KEY_PAIR.getPrivate(), Jwts.SIG.RS256)
                .compact();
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
