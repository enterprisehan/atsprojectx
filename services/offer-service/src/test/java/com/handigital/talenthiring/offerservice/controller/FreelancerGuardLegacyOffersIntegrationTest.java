package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import org.junit.jupiter.api.AfterEach;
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
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.hamcrest.Matchers.contains;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Decision D4 with the P0 guard switched on: FREELANCER offers that already
 * exist — raised under the Batch 2 rules, typically on requisitions stored as
 * TEMPORARY — keep their whole lifecycle. The guard only refuses new offers;
 * it is never consulted when a candidate answers a pending offer, when staff
 * withdraw one, or when a Rate Card is raised, sent and accepted under an
 * accepted one. Real security chain, real services, Testcontainers PostgreSQL;
 * downstream clients are mocked and must not be called.
 */
@SpringBootTest(properties = "offer.offers.freelancer-requires-rate-card=true")
@AutoConfigureMockMvc
class FreelancerGuardLegacyOffersIntegrationTest {

    private static final String TENANT_A = "tenant-a";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final int HR_ID = 20;
    private static final int CANDIDATE_ID = 501;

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

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        com.handigital.talenthiring.offerservice.testsupport.RateCardTestData.deleteAllRateCards(jdbcTemplate);
        jdbcTemplate.update("delete from offer_outbox");
        jdbcTemplate.update("delete from offers");
    }

    @Test
    void theGuardIsOnInThisContext() throws Exception {
        mockMvc.perform(get("/api/v1/offers/employment-types").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].offerAvailable", contains(false)));
    }

    // ============================================== accepted legacy offers (Batch 2)

    @Test
    void acceptedFreelancerOffer_rateCardCanStillBeRaisedSentAndAccepted() throws Exception {
        Offer offer = acceptedFreelancerOffer();

        String cardId = objectMapper.readTree(createCard(offer)
                        .andExpect(status().isCreated())
                        .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"))
                        .andExpect(jsonPath("$.data.category").value("freelance"))
                        .andReturn().getResponse().getContentAsString())
                .get("data").get("id").asText();

        cardAction(cardId, "send").andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("SENT"));
        cardAction(cardId, "accept-on-behalf")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        // Batch 3: both milestones are still written for the relay.
        assertEquals(List.of("RateCardAccepted", "RateCardSent"), outboxEventTypes(offer.getId()));
        verifyNoInteractions(applicationServiceClient, candidateServiceClient, jobServiceClient);
    }

    @Test
    void acceptedFreelancerOffer_rateCardRevisionLoopStillWorks() throws Exception {
        Offer offer = acceptedFreelancerOffer();
        String cardId = objectMapper.readTree(createCard(offer).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString()).get("data").get("id").asText();

        cardAction(cardId, "send").andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/rate-cards/" + cardId + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"notes\":\"Candidate asked for a higher hourly rate\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVISION_REQUESTED"));
        cardAction(cardId, "send")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(2));
    }

    // =============================================== pending legacy offers

    @Test
    void pendingFreelancerOffer_candidateCanStillAcceptInThePortal() throws Exception {
        Offer offer = pendingFreelancerOffer();

        portalRespond(offer, "{\"decision\":\"ACCEPT\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"));

        assertEquals(OfferStatus.ACCEPTED, reload(offer).getStatus());
        assertEquals(List.of("OfferAccepted"), outboxEventTypes(offer.getId()));
        verifyNoInteractions(jobServiceClient);
    }

    @Test
    void pendingFreelancerOffer_candidateCanStillDeclineInThePortal() throws Exception {
        Offer offer = pendingFreelancerOffer();

        portalRespond(offer, "{\"decision\":\"DECLINE\",\"reason\":\"Took another engagement\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("DECLINED"));

        assertEquals(OfferStatus.DECLINED, reload(offer).getStatus());
        assertEquals(List.of("OfferDeclined"), outboxEventTypes(offer.getId()));
    }

    @Test
    void pendingFreelancerOffer_reviewLinkCanStillBeIssuedAndAnswered() throws Exception {
        Offer offer = pendingFreelancerOffer();

        String reviewUrl = com.jayway.jsonpath.JsonPath.read(
                mockMvc.perform(post("/api/v1/offers/" + offer.getId() + "/public-link")
                                .header("Authorization", "Bearer " + hrToken()))
                        .andExpect(status().isOk())
                        .andReturn().getResponse().getContentAsString(),
                "$.data.reviewUrl");
        String token = URLDecoder.decode(reviewUrl.substring(reviewUrl.indexOf("token=") + 6), StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/v1/offers/public/respond")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"token\":\"" + token + "\",\"decision\":\"ACCEPT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        assertEquals(OfferStatus.ACCEPTED, reload(offer).getStatus());
    }

    @Test
    void pendingFreelancerOffer_staffCanStillWithdrawIt() throws Exception {
        Offer offer = pendingFreelancerOffer();

        mockMvc.perform(patch("/api/v1/offers/" + offer.getId() + "/withdraw")
                        .header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("WITHDRAWN"));

        assertEquals(OfferStatus.WITHDRAWN, reload(offer).getStatus());
    }

    // ================================================================ helpers

    /** A FREELANCER offer as the Batch 2 rules created it: on a requisition stored as TEMPORARY. */
    private Offer newFreelancerOffer() {
        Offer offer = new Offer(TENANT_A, UUID.randomUUID(), CANDIDATE_ID, UUID.randomUUID(), HR_ID, "hr.user",
                "Asha Candidate", "Data Annotator", EmploymentType.FREELANCER, new BigDecimal("1200000.00"), "INR");
        offer.setExpiresAt(OffsetDateTime.now(IST).plusDays(7));
        return offer;
    }

    private Offer pendingFreelancerOffer() {
        return offerRepository.saveAndFlush(newFreelancerOffer());
    }

    private Offer acceptedFreelancerOffer() {
        Offer offer = newFreelancerOffer();
        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setAcceptedAt(OffsetDateTime.now(IST));
        return offerRepository.saveAndFlush(offer);
    }

    private Offer reload(Offer offer) {
        return offerRepository.findByTenantIdAndId(TENANT_A, offer.getId()).orElseThrow();
    }

    private ResultActions createCard(Offer offer) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offerId", offer.getId());
        body.put("employmentType", "FREELANCER");
        body.put("billingType", "HOURLY");
        body.put("currency", "INR");
        body.put("rate", "1250.50");
        body.put("maxHours", 160);
        body.put("role", "Senior Annotator");
        body.put("startDate", "2026-11-01");
        return mockMvc.perform(post("/api/v1/rate-cards").header("Authorization", "Bearer " + hrToken())
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions cardAction(String cardId, String action) throws Exception {
        return mockMvc.perform(post("/api/v1/rate-cards/" + cardId + "/" + action)
                .header("Authorization", "Bearer " + hrToken()));
    }

    private ResultActions portalRespond(Offer offer, String json) throws Exception {
        String candidate = TestJwtIssuer.candidateAccessToken(100, "asha@example.com", TENANT_A, CANDIDATE_ID);
        return mockMvc.perform(post("/api/v1/offers/my-offers/by-application/{applicationId}/respond",
                        offer.getApplicationId())
                .header("Authorization", "Bearer " + candidate)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private List<String> outboxEventTypes(UUID offerId) {
        return jdbcTemplate.queryForList(
                "select event_type from offer_outbox where offer_id = ? order by event_type", String.class, offerId);
    }

    private static String hrToken() {
        return TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A,
                Set.of("offer.manage", "offer.view", "candidate.view", "ratecard.manage", "ratecard.view"));
    }
}
