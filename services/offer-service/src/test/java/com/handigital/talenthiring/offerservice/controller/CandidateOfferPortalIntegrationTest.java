package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class CandidateOfferPortalIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final int CANDIDATE_ID = 501;
    private static final int OTHER_CANDIDATE_ID = 502;
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private UUID applicationId;
    private UUID jobId;
    private Offer savedOffer;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from offers");
        applicationId = UUID.randomUUID();
        jobId = UUID.randomUUID();

        Offer offer = new Offer(
                TENANT_A,
                applicationId,
                CANDIDATE_ID,
                jobId,
                10,
                "Recruiter One",
                "Asha Candidate",
                "Senior Backend Engineer",
                EmploymentType.FULL_TIME,
                new BigDecimal("2500000.00"),
                "INR"
        );
        offer.setExpiresAt(OffsetDateTime.now(IST).plusDays(7));
        savedOffer = offerRepository.saveAndFlush(offer);
    }

    private static String ownToken() {
        return TestJwtIssuer.candidateAccessToken(100, "asha@example.com", TENANT_A, CANDIDATE_ID);
    }

    private static String otherCandidateToken() {
        return TestJwtIssuer.candidateAccessToken(101, "other@example.com", TENANT_A, OTHER_CANDIDATE_ID);
    }

    private static String otherTenantToken() {
        return TestJwtIssuer.candidateAccessToken(102, "asha@example.com", TENANT_B, CANDIDATE_ID);
    }

    private static String staffWithCandidateViewToken() {
        return TestJwtIssuer.accessToken(10, "recruiter", "RECRUITER", TENANT_A,
                Set.of("candidate.view", "offer.view"));
    }

    private static String unboundCandidateToken() {
        return TestJwtIssuer.unboundCandidateAccessToken(103, "unbound@example.com", TENANT_A);
    }

    @Test
    void candidateCanAccessOwnOffer() throws Exception {
        mockMvc.perform(get("/api/v1/offers/my-offers/by-application/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + ownToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.id").value(savedOffer.getId().toString()))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId").value(CANDIDATE_ID))
                .andExpect(jsonPath("$.data.jobTitle").value("Senior Backend Engineer"))
                .andExpect(jsonPath("$.data.salary").value(2500000.00))
                .andExpect(jsonPath("$.data.status").value("PENDING"));
    }

    @Test
    void candidateCannotAccessAnotherCandidatesOffer_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/offers/my-offers/by-application/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + otherCandidateToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void staffCandidateViewCannotAccessCandidateOfferEndpoint_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/offers/my-offers/by-application/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + staffWithCandidateViewToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void crossTenantAccessFails_returns404() throws Exception {
        mockMvc.perform(get("/api/v1/offers/my-offers/by-application/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + otherTenantToken()))
                .andExpect(status().isNotFound());
    }

    @Test
    void unboundCandidateCannotAccessCandidateOfferEndpoint_returns403() throws Exception {
        mockMvc.perform(get("/api/v1/offers/my-offers/by-application/{applicationId}", applicationId)
                        .header("Authorization", "Bearer " + unboundCandidateToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void candidateCanAcceptOwnOffer() throws Exception {
        mockMvc.perform(post("/api/v1/offers/my-offers/by-application/{applicationId}/respond", applicationId)
                        .header("Authorization", "Bearer " + ownToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer accepted"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        Offer updated = offerRepository.findByTenantIdAndId(TENANT_A, savedOffer.getId()).orElseThrow();
        assertEquals(OfferStatus.ACCEPTED, updated.getStatus());
    }

    @Test
    void candidateCanDeclineOwnOfferWithReason() throws Exception {
        mockMvc.perform(post("/api/v1/offers/my-offers/by-application/{applicationId}/respond", applicationId)
                        .header("Authorization", "Bearer " + ownToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"DECLINE\",\"reason\":\"Accepted another opportunity\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer declined"))
                .andExpect(jsonPath("$.data.status").value("DECLINED"))
                .andExpect(jsonPath("$.data.declineReason").value("Accepted another opportunity"));

        Offer updated = offerRepository.findByTenantIdAndId(TENANT_A, savedOffer.getId()).orElseThrow();
        assertEquals(OfferStatus.DECLINED, updated.getStatus());
        assertEquals("Accepted another opportunity", updated.getDeclineReason());
    }

    @Test
    void candidateCannotRespondToAnotherCandidatesOffer_returns404() throws Exception {
        mockMvc.perform(post("/api/v1/offers/my-offers/by-application/{applicationId}/respond", applicationId)
                        .header("Authorization", "Bearer " + otherCandidateToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPT\"}"))
                .andExpect(status().isNotFound());
    }

    @Test
    void staffCannotUseCandidatePortalRespondEndpoint_returns403() throws Exception {
        mockMvc.perform(post("/api/v1/offers/my-offers/by-application/{applicationId}/respond", applicationId)
                        .header("Authorization", "Bearer " + staffWithCandidateViewToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"decision\":\"ACCEPT\"}"))
                .andExpect(status().isForbidden());
    }
}
