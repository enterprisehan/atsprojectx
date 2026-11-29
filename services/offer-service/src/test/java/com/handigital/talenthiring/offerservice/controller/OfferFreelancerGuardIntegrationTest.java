package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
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
import java.time.temporal.ChronoUnit;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The P0 guard switched on (offer.offers.freelancer-requires-rate-card=true):
 * a FREELANCER requisition takes no salaried offer, and FREELANCER can no
 * longer be chosen on another job's offer. Same full stack as
 * OfferControllerIntegrationTest; only the downstream clients are mocked.
 */
@SpringBootTest(properties = "offer.offers.freelancer-requires-rate-card=true")
@AutoConfigureMockMvc
class OfferFreelancerGuardIntegrationTest {

    private static final String BASE = "/api/v1/offers";
    private static final String TENANT_A = "tenant-a";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final Set<String> MANAGER_PERMS = Set.of("offer.manage", "offer.view", "candidate.view");
    private static final int HR_ID = 20;
    private static final int CANDIDATE_ID = 501;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();

    @BeforeEach
    void cleanDatabase() {
        jdbcTemplate.update("delete from offers");
    }

    @ParameterizedTest
    @ValueSource(strings = {"FREELANCER", "FULL_TIME", "TEMPORARY"})
    void freelancerJob_anyOffer_is409RateCardTrackRequired(String requested) throws Exception {
        stubHappyPath("FREELANCER");

        postOffer(body(requested))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RATE_CARD_TRACK_REQUIRED"));
        assertEquals(0, offerCount());
    }

    @ParameterizedTest
    @ValueSource(strings = {"FULL_TIME", "CONTRACT", "TEMPORARY"})
    void freelancerOfferOnAnotherJob_is400Mismatch(String jobType) throws Exception {
        stubHappyPath(jobType);

        postOffer(body("FREELANCER"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPLOYMENT_TYPE_MISMATCH"));
        assertEquals(0, offerCount());
    }

    @Test
    void temporaryOfferOnATemporaryJob_isStillCreated() throws Exception {
        stubHappyPath("TEMPORARY");

        postOffer(body("TEMPORARY"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("TEMPORARY"));
        assertEquals(1, offerCount());
    }

    @Test
    void employmentTypes_reportOfferAvailabilityWithoutChangingTheTrack() throws Exception {
        String token = TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A, MANAGER_PERMS);

        mockMvc.perform(get(BASE + "/employment-types").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].commercialTrack", contains("RATE_CARD")))
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].offerAvailable", contains(false)))
                .andExpect(jsonPath("$.data[?(@.value == 'TEMPORARY')].commercialTrack", contains("OFFER")))
                .andExpect(jsonPath("$.data[?(@.value == 'TEMPORARY')].offerAvailable", contains(true)))
                .andExpect(jsonPath("$.data[?(@.offerAvailable == false)].value", contains("FREELANCER")));
    }

    // ================================================================ helpers

    private void stubHappyPath(String jobEmploymentType) {
        doReturn(new ApplicationSummary(applicationId, TENANT_A, CANDIDATE_ID, jobId, "SELECTED"))
                .when(applicationServiceClient).getApplication(applicationId, TENANT_A);
        doReturn(new CandidateSummary(CANDIDATE_ID, TENANT_A, "Asha Candidate"))
                .when(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);
        doReturn(new JobSummary(jobId, TENANT_A, "Backend Engineer", jobEmploymentType, "ACTIVE"))
                .when(jobServiceClient).getJob(jobId, TENANT_A);
    }

    private String body(String employmentType) {
        OffsetDateTime expiresAt = OffsetDateTime.now(IST).plusDays(7).truncatedTo(ChronoUnit.SECONDS);
        return """
                {"applicationId":"%s","salary":1200000.00,"currency":"INR","employmentType":"%s","expiresAt":"%s"}"""
                .formatted(applicationId, employmentType, expiresAt);
    }

    private ResultActions postOffer(String json) throws Exception {
        String token = TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A, MANAGER_PERMS);
        return mockMvc.perform(post(BASE).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int offerCount() {
        Integer count = jdbcTemplate.queryForObject("select count(*) from offers", Integer.class);
        return count == null ? 0 : count;
    }
}
