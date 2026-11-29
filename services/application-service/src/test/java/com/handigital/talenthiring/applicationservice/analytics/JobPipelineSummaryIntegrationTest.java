package com.handigital.talenthiring.applicationservice.analytics;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * {@code GET /api/v1/applications/job-summary}: real DB (Testcontainers), real
 * JWT filter and {@code analytics.view} check.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Import(JobPipelineSummaryIntegrationTest.TestJwtConfiguration.class)
@TestPropertySource(properties = "auth-service.base-url=http://127.0.0.1:9")
class JobPipelineSummaryIntegrationTest {

    private static final String TENANT = "summary-tenant";
    private static final String OTHER_TENANT = "summary-other-tenant";
    private static final List<String> ANALYTICS = List.of("analytics.view");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ApplicationRepository applicationRepository;

    @AfterEach
    void tearDown() {
        applicationRepository.deleteAll();
    }

    @Test
    void groupsByJob_andClassifiesEveryApplication() throws Exception {
        UUID jobA = UUID.fromString("00000000-0000-4000-8000-00000000000a");
        UUID jobB = UUID.fromString("00000000-0000-4000-8000-00000000000b");
        int candidate = 1;
        // jobA: 2 in pipeline, 3 progressed (2 of them hired), 3 rejected
        save(TENANT, candidate++, jobA, ApplicationStatus.SCREENING);
        save(TENANT, candidate++, jobA, ApplicationStatus.L1_SCHEDULE);
        save(TENANT, candidate++, jobA, ApplicationStatus.L1_SELECTED);
        save(TENANT, candidate++, jobA, ApplicationStatus.OFFER_ACCEPTED);
        save(TENANT, candidate++, jobA, ApplicationStatus.ON_BOARDED);
        save(TENANT, candidate++, jobA, ApplicationStatus.SCREEN_REJECTED);
        save(TENANT, candidate++, jobA, ApplicationStatus.CANDIDATE_NO_SHOW);
        save(TENANT, candidate++, jobA, ApplicationStatus.DUPLICATE);
        // jobB: same status twice (one group row with count 2) plus one hire
        save(TENANT, candidate++, jobB, ApplicationStatus.HOLD);
        save(TENANT, candidate++, jobB, ApplicationStatus.HOLD);
        save(TENANT, candidate, jobB, ApplicationStatus.MOVED_TO_HRMS);

        mockMvc.perform(get("/api/v1/applications/job-summary").header("Authorization", bearer(TENANT, ANALYTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data", hasSize(2)))
                .andExpect(jsonPath("$.data[0].jobId").value(jobA.toString()))
                .andExpect(jsonPath("$.data[0].total").value(8))
                .andExpect(jsonPath("$.data[0].inPipeline").value(2))
                .andExpect(jsonPath("$.data[0].progressed").value(3))
                .andExpect(jsonPath("$.data[0].rejected").value(3))
                .andExpect(jsonPath("$.data[0].hired").value(2))
                .andExpect(jsonPath("$.data[1].jobId").value(jobB.toString()))
                .andExpect(jsonPath("$.data[1].total").value(3))
                .andExpect(jsonPath("$.data[1].inPipeline").value(2))
                .andExpect(jsonPath("$.data[1].progressed").value(1))
                .andExpect(jsonPath("$.data[1].rejected").value(0))
                .andExpect(jsonPath("$.data[1].hired").value(1));
    }

    @Test
    void aSeatStaysFilledThroughTheRateCardStage() throws Exception {
        UUID job = UUID.randomUUID();
        save(TENANT, 1, job, ApplicationStatus.OFFER_ACCEPTED);

        for (ApplicationStatus stage : List.of(ApplicationStatus.OFFER_ACCEPTED,
                ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED)) {
            Application application = applicationRepository.findAll().get(0);
            application.setStatus(stage.name());
            applicationRepository.save(application);

            mockMvc.perform(get("/api/v1/applications/job-summary").header("Authorization", bearer(TENANT, ANALYTICS)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data[0].total").value(1))
                    .andExpect(jsonPath("$.data[0].progressed").value(1))
                    .andExpect(jsonPath("$.data[0].inPipeline").value(0))
                    .andExpect(jsonPath("$.data[0].hired").value(1));
        }
    }

    @Test
    void onlyCountsTheCallersTenant() throws Exception {
        UUID job = UUID.randomUUID();
        save(TENANT, 1, job, ApplicationStatus.SCREENING);
        save(OTHER_TENANT, 2, job, ApplicationStatus.SCREENING);
        save(OTHER_TENANT, 3, job, ApplicationStatus.SELECTED);

        mockMvc.perform(get("/api/v1/applications/job-summary").header("Authorization", bearer(TENANT, ANALYTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].total").value(1))
                .andExpect(jsonPath("$.data[0].progressed").value(0));
    }

    @Test
    void emptyTenant_returnsEmptyList() throws Exception {
        save(OTHER_TENANT, 1, UUID.randomUUID(), ApplicationStatus.SCREENING);

        mockMvc.perform(get("/api/v1/applications/job-summary").header("Authorization", bearer(TENANT, ANALYTICS)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void withoutAnalyticsView_isForbidden() throws Exception {
        mockMvc.perform(get("/api/v1/applications/job-summary")
                        .header("Authorization", bearer(TENANT, List.of("candidate.view"))))
                .andExpect(status().isForbidden());
    }

    @Test
    void withoutToken_isUnauthorized() throws Exception {
        mockMvc.perform(get("/api/v1/applications/job-summary"))
                .andExpect(status().isUnauthorized());
    }

    private void save(String tenant, Integer candidateId, UUID jobId, ApplicationStatus status) {
        Application application = new Application();
        application.setTenantId(tenant);
        application.setCandidateId(candidateId);
        application.setJobId(jobId);
        application.setSource("PORTAL");
        application.setStatus(status.name());
        applicationRepository.save(application);
    }

    private static String bearer(String tenant, List<String> permissions) {
        long now = System.currentTimeMillis();
        return "Bearer " + Jwts.builder()
                .subject("1")
                .claim("username", "analyst")
                .claim("userType", "management")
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
