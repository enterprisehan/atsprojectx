package com.handigital.talenthiring.offerservice.controller;

import com.handigital.talenthiring.offerservice.entity.BillingType;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.entity.RateCard;
import com.handigital.talenthiring.offerservice.entity.RateCardStatus;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.repository.RateCardRepository;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import com.handigital.talenthiring.offerservice.testsupport.RateCardTestData;
import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.service.OfferService;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import java.time.LocalDate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.notNullValue;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Full stack for the staff rate-card API (migration plan Batch 2): real security
 * filter chain and JWTs, real controller and service, Testcontainers PostgreSQL
 * migrated by Flyway. No downstream service is involved.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RateCardControllerIntegrationTest {

    private static final String BASE = "/api/v1/rate-cards";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";

    private static final Set<String> RATECARD_PERMS = Set.of("ratecard.manage", "ratecard.view");
    private static final int HR_ID = 20;
    private static final int RECRUITER_ID = 11;
    private static final int OTHER_RECRUITER_ID = 12;
    private static final int CANDIDATE_ID = 501;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private RateCardRepository rateCardRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private OfferService offerService;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    private final JsonMapper objectMapper = JsonMapper.builder().build();

    @BeforeEach
    @AfterEach
    void cleanDatabase() {
        // rate_cards references offers, and other test classes delete offers.
        RateCardTestData.deleteAllRateCards(jdbcTemplate);
        jdbcTemplate.update("delete from offer_outbox");
        jdbcTemplate.update("delete from offers");
    }

    // ================================================================= RULES

    @Test
    void cardRules_describeTheFormForEveryEmploymentType() throws Exception {
        mockMvc.perform(get(BASE + "/card-rules").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.employmentTypes", hasSize(EmploymentType.values().length)))
                .andExpect(jsonPath("$.data.autoInvoiceable", contains("HOURLY")))
                .andExpect(jsonPath("$.data.capRequiredFor", contains("DAILY", "HOURLY", "MONTHLY", "WEEKLY")))
                .andExpect(jsonPath("$.data.byEmploymentType.FREELANCER.category").value("freelance"))
                .andExpect(jsonPath("$.data.byEmploymentType.FREELANCER.billingTypes",
                        contains("HOURLY", "DAILY", "WEEKLY", "FIXED")))
                .andExpect(jsonPath("$.data.byEmploymentType.CONSULTANT.category").value("payroll"))
                .andExpect(jsonPath("$.data.byEmploymentType.FULL_TIME.billingTypes", contains("MONTHLY", "FIXED")));
    }

    @Test
    void cardRules_offerManagerMayReadThem_candidateMayNot() throws Exception {
        String offerManager = TestJwtIssuer.accessToken(30, "offers", "RECRUITER", TENANT_A, Set.of("offer.manage"));
        mockMvc.perform(get(BASE + "/card-rules").header("Authorization", "Bearer " + offerManager))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/card-rules").header("Authorization", "Bearer " + candidateToken()))
                .andExpect(status().isForbidden());
    }

    @Test
    void billingTypes_allOrForOneType() throws Exception {
        mockMvc.perform(get(BASE + "/billing-types").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(BillingType.values().length)));
        mockMvc.perform(get(BASE + "/billing-types").param("employmentType", "freelancer")
                        .header("Authorization", "Bearer " + hrToken()))
                .andExpect(jsonPath("$.data", contains("HOURLY", "DAILY", "WEEKLY", "FIXED")));
    }

    @Test
    void employmentTypes_carryTheHrmsLabel_temporaryHasNone() throws Exception {
        mockMvc.perform(get("/api/v1/offers/employment-types").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.value == 'INTERNSHIP')].hrmsLabel", contains("Intern")))
                .andExpect(jsonPath("$.data[?(@.value == 'CONSULTANT')].hrmsLabel", contains("Consultant")))
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].category", contains("freelance")))
                .andExpect(jsonPath("$.data[?(@.value == 'TEMPORARY')].hrmsLabel", contains(nullValue())));
    }

    @Test
    void employmentTypes_carryTheCommercialTrack_onlyFreelancerIsRateCard() throws Exception {
        mockMvc.perform(get("/api/v1/offers/employment-types").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(EmploymentType.values().length)))
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].commercialTrack", contains("RATE_CARD")))
                .andExpect(jsonPath("$.data[?(@.value == 'TEMPORARY')].commercialTrack", contains("OFFER")))
                .andExpect(jsonPath("$.data[?(@.value == 'TEMPORARY')].category", contains("payroll")))
                .andExpect(jsonPath("$.data[?(@.commercialTrack == 'RATE_CARD')].value", contains("FREELANCER")));
    }

    @Test
    void employmentTypes_guardOnByDefault_freelancerTakesARateCardNotAnOffer() throws Exception {
        mockMvc.perform(get("/api/v1/offers/employment-types").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[?(@.offerAvailable == true)]",
                        hasSize(EmploymentType.values().length - 1)))
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].commercialTrack", contains("RATE_CARD")))
                .andExpect(jsonPath("$.data[?(@.value == 'FREELANCER')].offerAvailable", contains(false)));
    }

    // ================================================================ CREATE

    @Test
    void create_underAcceptedOffer_copiesTheOfferAndRecordsAnEvent() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);

        JsonNode card = data(create(hrToken(), freelanceHourly(offer)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.message").value("Rate card created")));

        assertEquals(offer.getId().toString(), card.get("offerId").asText());
        assertEquals(offer.getApplicationId().toString(), card.get("applicationId").asText());
        assertEquals(CANDIDATE_ID, card.get("candidateId").asInt());
        assertEquals(offer.getJobId().toString(), card.get("jobId").asText());
        assertEquals("FREELANCER", card.get("employmentType").asText());
        assertEquals("freelance", card.get("category").asText());
        assertEquals("HOURLY", card.get("billingType").asText());
        assertEquals(0, new BigDecimal("1250.50").compareTo(card.get("rate").decimalValue()));
        assertEquals(160, card.get("maxHours").asInt());
        assertEquals("DRAFT", card.get("status").asText());
        assertEquals(1, card.get("version").asInt());
        assertEquals(false, card.get("binding").asBoolean());
        assertEquals(HR_ID, card.get("createdByUserId").asInt());
        assertEquals(List.of("CREATED"), events(card));
    }

    @Test
    void create_defaultsTypeAndCurrencyFromTheOffer() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offerId", offer.getId());
        body.put("billingType", "monthly");
        body.put("rate", "95000");
        body.put("role", "Data Annotator"); // V12: a version always names its role

        create(hrToken(), body)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.employmentType").value("FULL_TIME"))
                .andExpect(jsonPath("$.data.category").value("payroll"))
                .andExpect(jsonPath("$.data.billingType").value("MONTHLY"))
                .andExpect(jsonPath("$.data.currency").value("INR"))
                .andExpect(jsonPath("$.data.maxHours").value(nullValue()));
    }

    @Test
    void create_offerNotAccepted_is422() throws Exception {
        Offer pending = offerRepository.save(newOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER));

        create(hrToken(), freelanceHourly(pending))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.message", containsString("not ACCEPTED")));
    }

    @Test
    void create_anotherCandidatesOffer_is422() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        Map<String, Object> body = freelanceHourly(offer);
        body.put("candidateId", CANDIDATE_ID + 1);

        create(hrToken(), body)
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.message", containsString("different candidate")));
    }

    @Test
    void create_otherTenantsOffer_looksMissing() throws Exception {
        Offer foreign = acceptedOffer(TENANT_B, HR_ID, EmploymentType.FREELANCER);

        create(hrToken(), freelanceHourly(foreign))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.message").value("Offer " + foreign.getId() + " was not found."));
    }

    @Test
    void create_recruiterMayNotUseSomeoneElsesOffer() throws Exception {
        Offer othersOffer = acceptedOffer(TENANT_A, OTHER_RECRUITER_ID, EmploymentType.FREELANCER);

        create(recruiterToken(), freelanceHourly(othersOffer))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.message", containsString("was not found")));
    }

    @Test
    void create_employmentTypeDifferentFromTheOffer_is400() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        Map<String, Object> body = freelanceHourly(offer);

        create(hrToken(), body)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPLOYMENT_TYPE_MISMATCH"));
    }

    @Test
    void create_termsInvalidForTheType_are400() throws Exception {
        Offer payroll = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        Map<String, Object> hourlyPayroll = terms(payroll, "HOURLY", "500", null);
        create(hrToken(), hourlyPayroll).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.message", containsString("HOURLY billing is not available")));

        Offer freelance = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER, CANDIDATE_ID + 1);
        create(hrToken(), terms(freelance, "DAILY", "4000", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("maxHours is required")));
        create(hrToken(), terms(freelance, "FIXED", "90000", 40)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("maxHours does not apply")));

        Map<String, Object> backwards = terms(freelance, "FIXED", "90000", null);
        backwards.put("startDate", "2026-12-01");
        backwards.put("endDate", "2026-11-01");
        create(hrToken(), backwards).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("endDate cannot be earlier")));
    }

    @Test
    void create_beanValidation() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        create(hrToken(), terms(offer, "FIXED", "0", null))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details", contains("rate must be greater than 0")));

        Map<String, Object> noOffer = terms(offer, "FIXED", "100", null);
        noOffer.remove("offerId");
        create(hrToken(), noOffer).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message", containsString("exactly one of applicationId")));

        Map<String, Object> badCurrency = terms(offer, "FIXED", "100", null);
        badCurrency.put("currency", "RUPEES");
        create(hrToken(), badCurrency).andExpect(status().isBadRequest());
    }

    @Test
    void create_secondCardInPlay_is409_untilTheFirstIsWithdrawn() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String first = data(create(hrToken(), freelanceHourly(offer)).andExpect(status().isCreated())).get("id").asText();

        create(hrToken(), freelanceHourly(offer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DUPLICATE_RATE_CARD"))
                .andExpect(jsonPath("$.message", containsString("Offer " + offer.getId())));

        // While the first is still negotiating, a second accepted offer does not open a second slot.
        Offer another = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        create(hrToken(), freelanceHourly(another)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("under negotiation")));

        withdraw(first, "Wrong rate").andExpect(status().isOk());
        create(hrToken(), freelanceHourly(offer)).andExpect(status().isCreated());
    }

    @Test
    void create_acceptedCardIsBinding_noSecondCard() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());
        action(id, "accept-on-behalf").andExpect(status().isOk());

        create(hrToken(), freelanceHourly(offer)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DUPLICATE_RATE_CARD"));
    }

    @Test
    void rehire_acceptedCardDoesNotBlockACardUnderANewOffer() throws Exception {
        Offer firstHire = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String first = createdId(firstHire);
        action(first, "send").andExpect(status().isOk());
        action(first, "accept-on-behalf").andExpect(status().isOk());

        Offer rehire = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        create(hrToken(), freelanceHourly(rehire)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.offerId").value(rehire.getId().toString()))
                .andExpect(jsonPath("$.data.status").value("DRAFT"));

        mockMvc.perform(get(BASE).param("candidateId", String.valueOf(CANDIDATE_ID))
                        .header("Authorization", "Bearer " + hrToken()))
                .andExpect(jsonPath("$.data.total").value(2));
        // The accepted card still holds its own offer.
        create(hrToken(), freelanceHourly(firstHire)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("Offer " + firstHire.getId())));
    }

    @Test
    void negotiation_blocksACardUnderAnotherOffer_inEveryNegotiatingState() throws Exception {
        Offer first = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        Offer second = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(first);

        create(hrToken(), freelanceHourly(second)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("DUPLICATE_RATE_CARD"));
        action(id, "send").andExpect(status().isOk());
        create(hrToken(), freelanceHourly(second)).andExpect(status().isConflict());
        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Lower cap\"}"))
                .andExpect(status().isOk());
        create(hrToken(), freelanceHourly(second)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.message", containsString("under negotiation")));

        assertEquals(1, cardCount());
    }

    @Test
    void withdrawingTheNegotiatingCard_freesTheCandidateForAnotherOffer() throws Exception {
        Offer first = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        Offer second = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(first);
        action(id, "send").andExpect(status().isOk());
        create(hrToken(), freelanceHourly(second)).andExpect(status().isConflict());

        withdraw(id, "Moved to the new engagement").andExpect(status().isOk());
        create(hrToken(), freelanceHourly(second)).andExpect(status().isCreated());
    }

    @Test
    void negotiationLimit_isPerTenant() throws Exception {
        // The same candidate number in another tenant is a different person.
        saveCard(newCard(acceptedOffer(TENANT_B, HR_ID, EmploymentType.FREELANCER)));

        create(hrToken(), freelanceHourly(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER)))
                .andExpect(status().isCreated());
    }

    @Test
    void liveCardIndex_holdsEvenWithoutTheServiceCheck() {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        saveCard(newCard(offer));
        assertViolates("uq_rate_cards_tenant_offer_live", () -> saveCard(newCard(offer)));
    }

    @Test
    void liveCardIndex_includesAccepted_excludesWithdrawn() {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        saveCard(newCard(offer, RateCardStatus.ACCEPTED));
        assertViolates("uq_rate_cards_tenant_offer_live", () -> saveCard(newCard(offer)));

        Offer other = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME, CANDIDATE_ID + 1);
        saveCard(newCard(other, RateCardStatus.WITHDRAWN));
        saveCard(newCard(other));
    }

    @Test
    void negotiatingIndex_holdsAcrossOffers_ignoresAcceptedAndWithdrawn() {
        saveCard(
                newCard(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME), RateCardStatus.ACCEPTED));
        saveCard(
                newCard(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME), RateCardStatus.WITHDRAWN));
        saveCard(newCard(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME)));

        Offer another = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME);
        assertViolates("uq_rate_cards_tenant_candidate_negotiating",
                () -> saveCard(newCard(another)));
    }

    @Test
    void indexes_replaceTheCandidateWideRule() {
        Map<String, String> definitions = new LinkedHashMap<>();
        jdbcTemplate.query("select indexname, indexdef from pg_indexes where tablename = 'rate_cards'"
                        + " and indexdef like 'CREATE UNIQUE%' and indexname <> 'rate_cards_pkey'",
                row -> {
                    definitions.put(row.getString(1), row.getString(2));
                });
        assertEquals(Set.of("uq_rate_cards_tenant_candidate_negotiating", "uq_rate_cards_tenant_offer_live",
                        "uq_rate_cards_tenant_application_live"), definitions.keySet());
        String applicationLive = definitions.get("uq_rate_cards_tenant_application_live");
        assertTrue(applicationLive.contains("(tenant_id, application_id)")
                && applicationLive.contains("offer_id IS NULL"), applicationLive);
        String offerLive = definitions.get("uq_rate_cards_tenant_offer_live");
        assertTrue(offerLive.contains("(tenant_id, offer_id)"), offerLive);
        for (String status : List.of("'DRAFT'", "'SENT'", "'REVISION_REQUESTED'", "'ACCEPTED'")) {
            assertTrue(offerLive.contains(status), offerLive);
        }
        assertFalse(offerLive.contains("WITHDRAWN"), offerLive);
        String negotiating = definitions.get("uq_rate_cards_tenant_candidate_negotiating");
        assertTrue(negotiating.contains("(tenant_id, candidate_id)"), negotiating);
        for (String status : List.of("'DRAFT'", "'SENT'", "'REVISION_REQUESTED'")) {
            assertTrue(negotiating.contains(status), negotiating);
        }
        assertFalse(negotiating.contains("ACCEPTED"), negotiating);
        assertFalse(negotiating.contains("WITHDRAWN"), negotiating);
    }

    // ========================================================== CONCURRENCY

    /**
     * The service's existence check cannot see another transaction's uncommitted
     * card, so a create under a different offer passes it and is stopped only by
     * the negotiating index. That losing insert must answer 409, never 500.
     */
    @Test
    void race_acrossOffers_losingCreateIs409FromTheIndex() throws Exception {
        Offer first = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        Offer second = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);

        MvcResult result = raceAgainstUncommittedCard(first, second);

        String body = result.getResponse().getContentAsString();
        assertEquals(409, result.getResponse().getStatus(), body);
        JsonNode error = objectMapper.readTree(body);
        assertEquals("DUPLICATE_RATE_CARD", error.get("error").asText());
        assertTrue(error.get("message").asText().contains("under negotiation"), body);
        assertEquals(List.of(first.getId().toString()), cardOfferIds());
    }

    /**
     * Same race under one offer. The winner here is a bare insert, which takes no
     * offer lock the create waits for, so the create also reaches the database
     * and is stopped by the per-offer index.
     */
    @Test
    void race_onOneOffer_losingCreateIs409FromTheIndex() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);

        MvcResult result = raceAgainstUncommittedCard(offer, offer);

        String body = result.getResponse().getContentAsString();
        assertEquals(409, result.getResponse().getStatus(), body);
        JsonNode error = objectMapper.readTree(body);
        assertEquals("DUPLICATE_RATE_CARD", error.get("error").asText());
        assertTrue(error.get("message").asText().contains("Offer " + offer.getId()), body);
        assertEquals(1, cardCount());
    }

    @Test
    void race_manySimultaneousCreates_exactlyOneWins() throws Exception {
        Offer shared = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        List<Offer> offers = new ArrayList<>(List.of(shared, shared));
        for (int i = 0; i < 4; i++) {
            offers.add(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER));
        }
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(offers.size());
        try {
            List<Future<Integer>> statuses = new ArrayList<>();
            for (Offer offer : offers) {
                statuses.add(pool.submit(() -> {
                    start.await();
                    return create(hrToken(), freelanceHourly(offer)).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> status : statuses) {
                codes.add(status.get(30, TimeUnit.SECONDS));
            }
            assertEquals(1, codes.stream().filter(code -> code == 201).count(), codes.toString());
            assertEquals(offers.size() - 1, codes.stream().filter(code -> code == 409).count(), codes.toString());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, cardCount());
    }

    @Test
    void consultantOffersAreAccepted() {
        Offer consultant = acceptedOffer(TENANT_A, HR_ID, EmploymentType.CONSULTANT);
        assertEquals(EmploymentType.CONSULTANT,
                offerRepository.findByTenantIdAndId(TENANT_A, consultant.getId()).orElseThrow().getEmploymentType());
    }

    // ============================================================ LIFECYCLE

    @Test
    void lifecycle_send_revision_reissue_accept() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);

        action(id, "send").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SENT"))
                .andExpect(jsonPath("$.data.sentAt").value(notNullValue()))
                .andExpect(jsonPath("$.data.version").value(1));

        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Wants a higher day rate\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REVISION_REQUESTED"))
                .andExpect(jsonPath("$.data.revisionNotes").value("Wants a higher day rate"));

        Map<String, Object> revised = freelanceHourly(offer);
        revised.put("rate", "1400");
        update(id, revised).andExpect(status().isOk()).andExpect(jsonPath("$.data.rate").value(1400));

        action(id, "send").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("SENT"))
                .andExpect(jsonPath("$.data.version").value(2))
                .andExpect(jsonPath("$.data.revisionNotes").value(nullValue()));

        JsonNode accepted = data(action(id, "accept-on-behalf").andExpect(status().isOk()));
        assertEquals("ACCEPTED", accepted.get("status").asText());
        assertEquals(true, accepted.get("binding").asBoolean());
        assertEquals(List.of("CREATED", "SENT", "REVISION_REQUESTED_ON_BEHALF", "UPDATED", "REISSUED",
                "ACCEPTED_ON_BEHALF"), events(accepted));
    }

    @Test
    void versionHistory_mirrorsEveryLifecycleStep() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        UUID cardId = UUID.fromString(id);
        assertEquals(List.of("1:DRAFT"), versions(cardId));

        Map<String, Object> edited = freelanceHourly(offer);
        edited.put("rate", "1300");
        update(id, edited).andExpect(status().isOk());
        assertEquals(new BigDecimal("1300.00"), jdbcTemplate.queryForObject(
                "select rate from rate_card_versions where rate_card_id = ?", BigDecimal.class, cardId),
                "a DRAFT edit is mirrored into the draft version");

        action(id, "send").andExpect(status().isOk());
        assertEquals(List.of("1:SENT"), versions(cardId));
        assertEquals(true, jdbcTemplate.queryForObject("select commercial_terms_digest ~ '^[0-9a-f]{64}$'"
                + " and sent_at is not null and public_token_jti is not null"
                + " and public_token_expires_at > sent_at from rate_card_versions where rate_card_id = ?",
                Boolean.class, cardId));

        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Higher rate\"}"))
                .andExpect(status().isOk());
        Map<String, Object> revised = freelanceHourly(offer);
        revised.put("rate", "1400");
        update(id, revised).andExpect(status().isOk());
        assertEquals(List.of("1:REVISION_REQUESTED"), versions(cardId), "a version the candidate saw never changes");

        action(id, "send").andExpect(status().isOk());
        assertEquals(List.of("1:SUPERSEDED", "2:SENT"), versions(cardId));
        assertEquals(new BigDecimal("1400.00"), jdbcTemplate.queryForObject(
                "select rate from rate_card_versions where rate_card_id = ? and version_number = 2",
                BigDecimal.class, cardId));
        assertEquals(true, jdbcTemplate.queryForObject("select v1.superseded_by_version_id = rc.current_version_id"
                + " from rate_card_versions v1 join rate_cards rc on rc.id = v1.rate_card_id"
                + " where v1.rate_card_id = ? and v1.version_number = 1", Boolean.class, cardId));

        action(id, "accept-on-behalf").andExpect(status().isOk());
        assertEquals(List.of("1:SUPERSEDED", "2:ACCEPTED"), versions(cardId));
        assertEquals("STAFF_ON_BEHALF_V1", jdbcTemplate.queryForObject("select consent_statement_version"
                + " from rate_card_versions where rate_card_id = ? and version_number = 2", String.class, cardId));

        assertEquals(List.of("RateCardSent:1", "RateCardAccepted:2"), jdbcTemplate.queryForList(
                "select event_type || ':' || card_version from offer_outbox where rate_card_id = ? order by seq",
                String.class, cardId), "outbox rows name the exact version they are about");
    }

    // ====================================================== VERSION NUMBERING

    private void requestRevision(String id, String notes) throws Exception {
        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"" + notes + "\"}"))
                .andExpect(status().isOk());
    }

    @Test
    void versioning_multipleRevisions_numberContiguously_andChainSupersession() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        UUID cardId = UUID.fromString(id);
        action(id, "send").andExpect(status().isOk());

        for (String rate : List.of("1300", "1400")) {
            requestRevision(id, "Higher please");
            Map<String, Object> revised = freelanceHourly(offer);
            revised.put("rate", rate);
            update(id, revised).andExpect(status().isOk());
            action(id, "send").andExpect(status().isOk());
        }

        assertEquals(List.of("1:SUPERSEDED", "2:SUPERSEDED", "3:SENT"), versions(cardId));
        assertEquals(List.of("1250.50", "1300.00", "1400.00"), jdbcTemplate.queryForList(
                "select rate::text from rate_card_versions where rate_card_id = ? order by version_number",
                String.class, cardId), "each version keeps the terms it was sent with");
        assertEquals(List.of("2", "3"), jdbcTemplate.queryForList("select successor.version_number::text"
                + " from rate_card_versions v join rate_card_versions successor on successor.id = v.superseded_by_version_id"
                + " where v.rate_card_id = ? order by v.version_number", String.class, cardId));
        assertEquals(3, jdbcTemplate.queryForObject("select version from rate_cards where id = ?",
                Integer.class, cardId), "the head's version matches its current version row");
        assertEquals(List.of("RateCardSent:1"), jdbcTemplate.queryForList(
                "select event_type || ':' || card_version from offer_outbox where rate_card_id = ?",
                String.class, cardId), "a reissue tells application-service nothing new");
    }

    @Test
    void versioning_sentVersionsAreImmutableInTheDatabase() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());
        requestRevision(id, "Higher please");
        action(id, "send").andExpect(status().isOk());

        org.springframework.dao.DataAccessException superseded = assertThrows(
                org.springframework.dao.DataAccessException.class,
                () -> jdbcTemplate.update("update rate_card_versions set rate = 1 where rate_card_id = ?"
                        + " and version_number = 1", UUID.fromString(id)));
        assertTrue(NestedExceptionUtils.getMostSpecificCause(superseded).getMessage()
                .contains("RCV_ERR_TERMINAL_IMMUTABLE"));
        org.springframework.dao.DataAccessException sent = assertThrows(
                org.springframework.dao.DataAccessException.class,
                () -> jdbcTemplate.update("update rate_card_versions set rate = 1 where rate_card_id = ?"
                        + " and version_number = 2", UUID.fromString(id)));
        // A SENT version with a digest is on V12's standard-resend path, which refuses
        // any change to the commercial terms with RCV_ERR_RESEND_TERMS_MUTATION.
        assertTrue(NestedExceptionUtils.getMostSpecificCause(sent).getMessage()
                .contains("RCV_ERR_RESEND_TERMS_MUTATION"),
                NestedExceptionUtils.getMostSpecificCause(sent).getMessage());
    }

    @Test
    void versioning_legacyCardAtVersion2_reissuesAsVersion3() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        RateCard legacy = newCard(offer, RateCardStatus.REVISION_REQUESTED);
        legacy.setVersion(2);
        RateCard saved = saveCard(legacy);

        action(saved.getId().toString(), "send").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.version").value(3));
        assertEquals(List.of("2:SUPERSEDED", "3:SENT"), versions(saved.getId()));
    }

    @Test
    void versioning_concurrentReissues_createExactlyOneNewVersion() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());
        requestRevision(id, "Higher please");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return action(id, "send").andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> result : results) {
                statuses.add(result.get(30, TimeUnit.SECONDS));
            }
            assertEquals(List.of(200, 409), statuses.stream().sorted().toList(), statuses::toString);
        } finally {
            pool.shutdownNow();
        }
        assertEquals(List.of("1:SUPERSEDED", "2:SENT"), versions(UUID.fromString(id)));
    }

    @Test
    void send_withoutStartDate_is400_andNothingIsSent() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        Map<String, Object> body = freelanceHourly(offer);
        body.remove("startDate");
        String id = data(create(hrToken(), body).andExpect(status().isCreated())).get("id").asText();

        action(id, "send").andExpect(status().isBadRequest());
        assertEquals(List.of("1:DRAFT"), versions(UUID.fromString(id)));
    }

    @Test
    void create_withoutRole_is400() throws Exception {
        Map<String, Object> body = freelanceHourly(acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER));
        body.remove("role");
        create(hrToken(), body).andExpect(status().isBadRequest());
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from rate_cards", Integer.class));
    }

    // ================================================= FREELANCER HIRING FLOW

    /** Stubs application-service and job-service for one application; returns its id. */
    private UUID freelancerApplication(String applicationStatus, String jobType) {
        UUID applicationId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();
        when(applicationServiceClient.getApplication(eq(applicationId), any()))
                .thenReturn(new ApplicationSummary(applicationId, TENANT_A, CANDIDATE_ID, jobId, applicationStatus));
        when(jobServiceClient.getJob(eq(jobId), any()))
                .thenReturn(new JobSummary(jobId, TENANT_A, "Data Annotator", jobType, "OPEN"));
        return applicationId;
    }

    private static Map<String, Object> directFreelanceHourly(UUID applicationId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("applicationId", applicationId);
        body.put("billingType", "HOURLY");
        body.put("currency", "INR");
        body.put("rate", "1250.50");
        body.put("maxHours", 160);
        body.put("role", "Senior Annotator");
        body.put("startDate", "2026-11-01");
        return body;
    }

    @Test
    void freelancerGuard_isOnByDefault() {
        assertTrue(offerService.freelancerRequiresRateCard(),
                "a FREELANCER job takes a rate card, not an offer, unless explicitly switched back");
    }

    @Test
    void freelancerJob_cardIsRaisedOnTheApplication_withoutAnyOffer() throws Exception {
        UUID applicationId = freelancerApplication("SELECTED", "FREELANCER");

        JsonNode card = data(create(hrToken(), directFreelanceHourly(applicationId)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.offerId").value(nullValue()))
                .andExpect(jsonPath("$.data.applicationId").value(applicationId.toString()))
                .andExpect(jsonPath("$.data.candidateId").value(CANDIDATE_ID))
                .andExpect(jsonPath("$.data.employmentType").value("FREELANCER"))
                .andExpect(jsonPath("$.data.status").value("DRAFT")));
        String id = card.get("id").asText();
        assertEquals(List.of("1:DRAFT"), versions(UUID.fromString(id)));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from offers", Integer.class));

        mockMvc.perform(get(BASE).param("candidateId", String.valueOf(CANDIDATE_ID))
                        .header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(1)));
        mockMvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk());

        action(id, "send").andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Higher rate\"}"))
                .andExpect(status().isOk());
        action(id, "send").andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(2));
        action(id, "accept-on-behalf").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        assertEquals(List.of("1:SUPERSEDED", "2:ACCEPTED"), versions(UUID.fromString(id)));
        assertEquals(List.of("RateCardSent:1:null", "RateCardAccepted:2:null"), jdbcTemplate.queryForList(
                "select event_type || ':' || card_version || ':' || coalesce(offer_id::text, 'null')"
                        + " from offer_outbox where rate_card_id = ? order by seq",
                String.class, UUID.fromString(id)), "one RateCardSent per application, even after a reissue");
        assertEquals("null", jdbcTemplate.queryForObject("select coalesce(payload->>'offerId', 'null')"
                + " from offer_outbox where rate_card_id = ? and event_type = 'RateCardSent'",
                String.class, UUID.fromString(id)));
    }

    @Test
    void freelancerFlow_nonFreelancerJob_is422_raiseAnOfferInstead() throws Exception {
        UUID applicationId = freelancerApplication("SELECTED", "FULL_TIME");
        create(hrToken(), directFreelanceHourly(applicationId))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_ELIGIBLE"))
                .andExpect(jsonPath("$.message", containsString("other jobs take an offer")));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from rate_cards", Integer.class));
    }

    @Test
    void freelancerFlow_applicationNotAtOfferStage_is422() throws Exception {
        UUID applicationId = freelancerApplication("INTERVIEW", "FREELANCER");
        create(hrToken(), directFreelanceHourly(applicationId))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("APPLICATION_NOT_ELIGIBLE"));
    }

    @Test
    void freelancerFlow_secondLiveCardForTheApplication_is409() throws Exception {
        UUID applicationId = freelancerApplication("NEGOTIATION", "FREELANCER");
        String id = data(create(hrToken(), directFreelanceHourly(applicationId)).andExpect(status().isCreated()))
                .get("id").asText();
        create(hrToken(), directFreelanceHourly(applicationId)).andExpect(status().isConflict());

        withdraw(id, "Terms restarted").andExpect(status().isOk());
        create(hrToken(), directFreelanceHourly(applicationId)).andExpect(status().isCreated());
    }

    @Test
    void freelancerFlow_needsExactlyOneTarget_andACurrency() throws Exception {
        UUID applicationId = freelancerApplication("SELECTED", "FREELANCER");
        Map<String, Object> both = directFreelanceHourly(applicationId);
        both.put("offerId", acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER).getId());
        create(hrToken(), both).andExpect(status().isBadRequest());

        Map<String, Object> neither = directFreelanceHourly(applicationId);
        neither.remove("applicationId");
        create(hrToken(), neither).andExpect(status().isBadRequest());

        Map<String, Object> noCurrency = directFreelanceHourly(applicationId);
        noCurrency.remove("currency");
        create(hrToken(), noCurrency).andExpect(status().isBadRequest());

        Map<String, Object> payrollType = directFreelanceHourly(applicationId);
        payrollType.put("employmentType", "FULL_TIME");
        create(hrToken(), payrollType).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("EMPLOYMENT_TYPE_MISMATCH"));
        assertEquals(0, jdbcTemplate.queryForObject("select count(*) from rate_cards", Integer.class));
    }

    @Test
    void freelancerFlow_cardIsVisibleOnlyToItsCreatorOrTenantWideRoles() throws Exception {
        UUID applicationId = freelancerApplication("SELECTED", "FREELANCER");
        String id = data(create(recruiterToken(), directFreelanceHourly(applicationId))
                .andExpect(status().isCreated())).get("id").asText();
        String other = TestJwtIssuer.accessToken(OTHER_RECRUITER_ID, "other", "RECRUITER", TENANT_A, RATECARD_PERMS);

        mockMvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk());
        mockMvc.perform(get(BASE + "/" + id).header("Authorization", "Bearer " + other))
                .andExpect(status().isNotFound());
    }

    private List<String> versions(UUID cardId) {
        return jdbcTemplate.queryForList("select version_number || ':' || status from rate_card_versions"
                + " where rate_card_id = ? order by version_number", String.class, cardId);
    }

    @Test
    void edit_afterSent_is409() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        update(id, freelanceHourly(offer)).andExpect(status().isOk());
        action(id, "send").andExpect(status().isOk());

        update(id, freelanceHourly(offer))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("RATE_CARD_NOT_EDITABLE"));
    }

    @Test
    void transitions_offTheTable_are409() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);

        action(id, "accept-on-behalf").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_RATE_CARD_TRANSITION"));

        action(id, "send").andExpect(status().isOk());
        action(id, "accept-on-behalf").andExpect(status().isOk());
        withdraw(id, "Too late").andExpect(status().isConflict());
        action(id, "send").andExpect(status().isConflict());
    }

    @Test
    void accept_afterTheOfferStoppedBeingAccepted_is422() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());
        // Offers cannot leave ACCEPTED through the API; the re-check is defensive.
        jdbcTemplate.update("update offers set status = 'WITHDRAWN' where id = ?", offer.getId());

        action(id, "accept-on-behalf")
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error").value("OFFER_NOT_ELIGIBLE"));
    }

    @Test
    void withdraw_and_revision_requireAReason() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);

        withdraw(id, "  ").andExpect(status().isBadRequest());
        action(id, "send").andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        withdraw(id, " Candidate went elsewhere ").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("WITHDRAWN"))
                .andExpect(jsonPath("$.data.withdrawnReason").value("Candidate went elsewhere"))
                .andExpect(jsonPath("$.data.supersededAt").value(notNullValue()));
    }

    // ======================================== PIPELINE OUTCOME EVENTS (Batch 3)

    @Test
    void send_writesOneRateCardSent_withNoCommercialTerms() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        assertEquals(List.of(), outboxEvents(offer));

        action(id, "send").andExpect(status().isOk());

        assertEquals(List.of("RateCardSent"), outboxEvents(offer));
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "select id, tenant_id, application_id, status, payload::text as payload from offer_outbox where offer_id = ?",
                offer.getId());
        assertEquals(TENANT_A, row.get("tenant_id"));
        assertEquals(offer.getApplicationId(), row.get("application_id"));
        assertEquals("PENDING", row.get("status"));
        JsonNode payload = objectMapper.readTree((String) row.get("payload"));
        assertEquals(Set.of("eventId", "eventType", "eventVersion", "offerId", "applicationId", "candidateId", "jobId",
                "rateCardId", "cardVersion", "actorType", "occurredAt"), fieldNames(payload));
        assertEquals(row.get("id").toString(), payload.get("eventId").asText());
        assertEquals("RateCardSent", payload.get("eventType").asText());
        assertEquals(id, payload.get("rateCardId").asText());
        assertEquals(1, payload.get("cardVersion").asInt());
        assertEquals(CANDIDATE_ID, payload.get("candidateId").asInt());
        assertEquals(offer.getJobId().toString(), payload.get("jobId").asText());
        assertEquals("STAFF", payload.get("actorType").asText());
        String text = (String) row.get("payload");
        for (String secret : List.of("1250.5", "INR", "rate\"", "currency", "notes", "Senior Annotator")) {
            assertFalse(text.contains(secret), "payload leaks " + secret + ": " + text);
        }
    }

    @Test
    void reissue_writesNoSecondEvent_andDoesNotFail() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());
        mockMvc.perform(post(BASE + "/" + id + "/request-revision-on-behalf")
                        .header("Authorization", "Bearer " + hrToken())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"notes\":\"Higher rate\"}"))
                .andExpect(status().isOk());
        assertEquals(List.of("RateCardSent"), outboxEvents(offer), "a revision request writes nothing");

        action(id, "send").andExpect(status().isOk()).andExpect(jsonPath("$.data.version").value(2));

        assertEquals(List.of("RateCardSent"), outboxEvents(offer));
    }

    @Test
    void withdraw_thenANewCardUnderTheSameOffer_writesNoSecondEvent_andDoesNotFail() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String first = createdId(offer);
        action(first, "send").andExpect(status().isOk());
        withdraw(first, "Wrong rate").andExpect(status().isOk());
        assertEquals(List.of("RateCardSent"), outboxEvents(offer), "a withdrawal writes nothing");

        String second = createdId(offer);
        action(second, "send").andExpect(status().isOk());

        assertEquals(List.of("RateCardSent"), outboxEvents(offer));
    }

    @Test
    void acceptOnBehalf_writesRateCardAccepted_asTheCandidatesAnswer() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());

        action(id, "accept-on-behalf").andExpect(status().isOk());

        assertEquals(List.of("RateCardAccepted", "RateCardSent"), outboxEvents(offer));
        JsonNode payload = objectMapper.readTree(jdbcTemplate.queryForObject(
                "select payload::text from offer_outbox where offer_id = ? and event_type = 'RateCardAccepted'",
                String.class, offer.getId()));
        assertEquals("CANDIDATE", payload.get("actorType").asText());
        assertEquals(id, payload.get("rateCardId").asText());
    }

    @Test
    void createAndEdit_writeNoEvent() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        update(id, freelanceHourly(offer)).andExpect(status().isOk());

        assertEquals(List.of(), outboxEvents(offer));
    }

    @Test
    void ifTheOutboxWriteFails_theSendRollsBack() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);

        withOutboxRejecting("RateCardSent", () -> action(id, "send").andExpect(status().isConflict()));

        assertEquals("DRAFT", cardStatus(id));
        assertEquals(List.of(), outboxEvents(offer));
        assertEquals(List.of("CREATED"), jdbcTemplate.queryForList(
                "select action from rate_card_events where rate_card_id = ?", String.class, UUID.fromString(id)));
    }

    @Test
    void ifTheOutboxWriteFails_theAcceptanceRollsBack() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String id = createdId(offer);
        action(id, "send").andExpect(status().isOk());

        withOutboxRejecting("RateCardAccepted", () -> action(id, "accept-on-behalf").andExpect(status().isConflict()));

        assertEquals("SENT", cardStatus(id));
        assertEquals(List.of("RateCardSent"), outboxEvents(offer));
    }

    private interface Step {
        void run() throws Exception;
    }

    /** Makes offer_outbox refuse one event type for the duration of {@code step}. */
    private void withOutboxRejecting(String eventType, Step step) throws Exception {
        jdbcTemplate.execute("alter table offer_outbox add constraint ck_test_reject check (event_type <> '"
                + eventType + "')");
        try {
            step.run();
        } finally {
            jdbcTemplate.execute("alter table offer_outbox drop constraint ck_test_reject");
        }
    }

    private List<String> outboxEvents(Offer offer) {
        return jdbcTemplate.queryForList(
                "select event_type from offer_outbox where offer_id = ? order by event_type", String.class, offer.getId());
    }

    private String cardStatus(String id) {
        return jdbcTemplate.queryForObject("select status from rate_cards where id = ?", String.class, UUID.fromString(id));
    }

    private static Set<String> fieldNames(JsonNode node) {
        Set<String> names = new java.util.HashSet<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    // ========================================================== VISIBILITY

    @Test
    void otherTenantsCard_is404() throws Exception {
        Offer foreign = acceptedOffer(TENANT_B, HR_ID, EmploymentType.FULL_TIME);
        RateCard card = saveCard(newCard(foreign));

        mockMvc.perform(get(BASE + "/" + card.getId()).header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("RATE_CARD_NOT_FOUND"));
        action(card.getId().toString(), "send").andExpect(status().isNotFound());
    }

    @Test
    void recruiterSeesOnlyCardsUnderTheirOwnOffersOrRaisedByThem() throws Exception {
        Offer own = acceptedOffer(TENANT_A, RECRUITER_ID, EmploymentType.FULL_TIME, 601);
        Offer someoneElses = acceptedOffer(TENANT_A, OTHER_RECRUITER_ID, EmploymentType.FULL_TIME, 602);
        RateCard visible = saveCard(newCard(own));
        RateCard hidden = saveCard(newCard(someoneElses));

        mockMvc.perform(get(BASE + "/" + hidden.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(BASE + "/" + visible.getId()).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(status().isOk());

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + recruiterToken()))
                .andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].id").value(visible.getId().toString()));
        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + hrToken()))
                .andExpect(jsonPath("$.data.total").value(2));
    }

    @Test
    void list_filtersByCandidateAndStatus_andPagesLikeOffers() throws Exception {
        Offer first = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME, 701);
        Offer second = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FULL_TIME, 702);
        saveCard(newCard(first));
        saveCard(newCard(second));

        mockMvc.perform(get(BASE).param("candidateId", "701").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items", hasSize(1)))
                .andExpect(jsonPath("$.data.items[0].candidateId").value(701))
                .andExpect(jsonPath("$.data.page").value(1))
                .andExpect(jsonPath("$.data.size").value(20))
                .andExpect(jsonPath("$.data.pages").value(1));
        mockMvc.perform(get(BASE).param("status", "SENT").header("Authorization", "Bearer " + hrToken()))
                .andExpect(jsonPath("$.data.total").value(0));
        mockMvc.perform(get(BASE).param("status", "NOPE").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get(BASE).param("size", "101").header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void permissions_viewerReadsButCannotWrite_candidateGets403() throws Exception {
        Offer offer = acceptedOffer(TENANT_A, HR_ID, EmploymentType.FREELANCER);
        String viewer = TestJwtIssuer.accessToken(HR_ID, "viewer", "HR_MANAGER", TENANT_A, Set.of("ratecard.view"));

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + viewer)).andExpect(status().isOk());
        create(viewer, freelanceHourly(offer)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PERMISSION_DENIED"));

        mockMvc.perform(get(BASE).header("Authorization", "Bearer " + candidateToken()))
                .andExpect(status().isForbidden());
        create(candidateToken(), freelanceHourly(offer)).andExpect(status().isForbidden());
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());
    }

    // ============================================================= helpers

    private ResultActions create(String token, Map<String, Object> body) throws Exception {
        return mockMvc.perform(post(BASE).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(body)));
    }

    private ResultActions update(String id, Map<String, Object> body) throws Exception {
        Map<String, Object> terms = new LinkedHashMap<>(body);
        terms.remove("offerId");
        terms.remove("candidateId");
        return mockMvc.perform(put(BASE + "/" + id).header("Authorization", "Bearer " + hrToken())
                .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(terms)));
    }

    private ResultActions action(String id, String action) throws Exception {
        return mockMvc.perform(post(BASE + "/" + id + "/" + action).header("Authorization", "Bearer " + hrToken()));
    }

    private ResultActions withdraw(String id, String reason) throws Exception {
        return mockMvc.perform(post(BASE + "/" + id + "/withdraw").header("Authorization", "Bearer " + hrToken())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("reason", reason))));
    }

    private String createdId(Offer offer) throws Exception {
        return data(create(hrToken(), freelanceHourly(offer)).andExpect(status().isCreated())).get("id").asText();
    }

    /**
     * Inserts a DRAFT card under {@code held} in its own uncommitted transaction,
     * starts an API create under {@code contested}, waits until that request is
     * blocked on a database lock, commits, and returns the API's answer.
     */
    private MvcResult raceAgainstUncommittedCard(Offer held, Offer contested) throws Exception {
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try (Connection winner = dataSource.getConnection()) {
            winner.setAutoCommit(false);
            try {
                insertDraftCard(winner, held);
                Future<MvcResult> loser = pool.submit(() -> create(hrToken(), freelanceHourly(contested)).andReturn());
                awaitBlockedOnLock(loser);
                winner.commit();
                return loser.get(30, TimeUnit.SECONDS);
            } finally {
                if (!winner.getAutoCommit()) {
                    winner.rollback();
                    winner.setAutoCommit(true);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void insertDraftCard(Connection connection, Offer offer) throws Exception {
        // The card and its V12 version 1 in one statement (current_version_id is checked at commit).
        try (PreparedStatement insert = connection.prepareStatement(
                "with card as (insert into rate_cards (id, tenant_id, offer_id, application_id, candidate_id, job_id,"
                        + " employment_type, billing_type, currency, rate, status, created_by_user_id, role,"
                        + " current_version_id)"
                        + " values (?, ?, ?, ?, ?, ?, ?, 'FIXED', 'INR', 100000, 'DRAFT', ?, 'Data Annotator',"
                        + " gen_random_uuid()) returning *)"
                        + " insert into rate_card_versions (id, rate_card_id, tenant_id, version_number, status,"
                        + " created_by_user_id, application_id, candidate_id, job_id, role, employment_type,"
                        + " billing_type, currency, rate)"
                        + " select current_version_id, id, tenant_id, 1, 'DRAFT', created_by_user_id, application_id,"
                        + " candidate_id, job_id, role, employment_type, billing_type, currency, rate from card")) {
            insert.setObject(1, UUID.randomUUID());
            insert.setString(2, offer.getTenantId());
            insert.setObject(3, offer.getId());
            insert.setObject(4, offer.getApplicationId());
            insert.setInt(5, offer.getCandidateId());
            insert.setObject(6, offer.getJobId());
            insert.setString(7, offer.getEmploymentType().name());
            insert.setInt(8, offer.getCreatorUserId());
            insert.executeUpdate();
        }
    }

    private void awaitBlockedOnLock(Future<?> request) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            assertFalse(request.isDone(), "the contested create finished before the winner committed");
            Integer waiting = jdbcTemplate.queryForObject("select count(*) from pg_stat_activity"
                    + " where datname = current_database() and wait_event_type = 'Lock'", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the contested create never blocked on the winner's transaction");
    }

    private static void assertViolates(String constraint, Executable insert) {
        DataIntegrityViolationException thrown = assertThrows(DataIntegrityViolationException.class, insert);
        String detail = NestedExceptionUtils.getMostSpecificCause(thrown).getMessage();
        assertTrue(detail != null && detail.contains(constraint), detail);
    }

    private int cardCount() {
        return jdbcTemplate.queryForObject("select count(*) from rate_cards", Integer.class);
    }

    private List<String> cardOfferIds() {
        return jdbcTemplate.queryForList("select offer_id::text from rate_cards", String.class);
    }

    private JsonNode data(ResultActions result) throws Exception {
        return objectMapper.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private List<String> events(JsonNode card) {
        return jdbcTemplate.queryForList(
                "select action from rate_card_events where rate_card_id = ? order by created_at, action",
                String.class, UUID.fromString(card.get("id").asText()));
    }

    private static Map<String, Object> freelanceHourly(Offer offer) {
        Map<String, Object> body = terms(offer, "HOURLY", "1250.50", 160);
        body.put("employmentType", "FREELANCER");
        body.put("currency", "INR");
        body.put("role", "Senior Annotator");
        body.put("startDate", "2026-11-01");
        body.put("endDate", "2027-04-30");
        return body;
    }

    private static Map<String, Object> terms(Offer offer, String basis, String rate, Integer maxHours) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offerId", offer.getId());
        body.put("billingType", basis);
        body.put("rate", rate);
        // V12: every version a candidate is shown names a role and a start date.
        body.put("role", "Data Annotator");
        body.put("startDate", "2026-11-01");
        if (maxHours != null) {
            body.put("maxHours", maxHours);
        }
        return body;
    }

    private Offer acceptedOffer(String tenantId, int creatorUserId, EmploymentType type) {
        return acceptedOffer(tenantId, creatorUserId, type, CANDIDATE_ID);
    }

    private Offer acceptedOffer(String tenantId, int creatorUserId, EmploymentType type, int candidateId) {
        Offer offer = newOffer(tenantId, creatorUserId, type, candidateId);
        offer.setStatus(OfferStatus.ACCEPTED);
        offer.setAcceptedAt(OffsetDateTime.now());
        return offerRepository.save(offer);
    }

    private static Offer newOffer(String tenantId, int creatorUserId, EmploymentType type) {
        return newOffer(tenantId, creatorUserId, type, CANDIDATE_ID);
    }

    private static Offer newOffer(String tenantId, int creatorUserId, EmploymentType type, int candidateId) {
        return new Offer(tenantId, UUID.randomUUID(), candidateId, UUID.randomUUID(), creatorUserId, "creator",
                "Asha Candidate", "Data Annotator", type, new BigDecimal("1200000.00"), "INR");
    }

    private static RateCard newCard(Offer offer) {
        RateCard card = new RateCard(offer.getTenantId(), offer, offer.getCreatorUserId(), "creator");
        card.applyTerms(offer.getEmploymentType(), BillingType.FIXED, "INR", new BigDecimal("100000.00"), null,
                "Data Annotator", null, LocalDate.of(2026, 11, 1), null, null);
        return card;
    }

    /**
     * Writes a card straight to the repository (bypassing the service), with the
     * rate_card_versions row V12 requires, in one transaction.
     */
    private RateCard saveCard(RateCard card) {
        return new TransactionTemplate(transactionManager).execute(status -> {
            RateCard saved = rateCardRepository.saveAndFlush(card);
            RateCardTestData.insertMirroredVersion(jdbcTemplate, saved.getId());
            return saved;
        });
    }

    private static RateCard newCard(Offer offer, RateCardStatus status) {
        RateCard card = newCard(offer);
        card.setStatus(status);
        return card;
    }

    private static String hrToken() {
        return TestJwtIssuer.accessToken(HR_ID, "hr.user", "HR_MANAGER", TENANT_A, RATECARD_PERMS);
    }

    private static String recruiterToken() {
        return TestJwtIssuer.accessToken(RECRUITER_ID, "recruiter", "RECRUITER", TENANT_A, RATECARD_PERMS);
    }

    private static String candidateToken() {
        return TestJwtIssuer.candidateAccessToken(900, "candidate", TENANT_A, CANDIDATE_ID);
    }
}
