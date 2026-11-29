package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.ApplicationSummary;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateSummary;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.client.JobSummary;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferNotificationOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxStatus;
import com.handigital.talenthiring.offerservice.entity.OfferReviewLinkRef;
import com.handigital.talenthiring.offerservice.repository.OfferNotificationOutboxRepository;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import com.handigital.talenthiring.offerservice.repository.OfferReviewLinkRefRepository;
import com.handigital.talenthiring.offerservice.security.TestJwtIssuer;
import jakarta.persistence.EntityManager;
import jakarta.persistence.metamodel.Attribute;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Step 10B: creating an offer queues exactly one OFFER_REVIEW_LINK
 * notification in the Offer-owned outbox, in the same transaction, carrying
 * only an opaque review-link reference — never a URL, token, JTI, salary or
 * secret. Nothing is sent: there is no relay or Notification call yet.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class OfferReviewLinkNotificationIntegrationTest {

    private static final String BASE = "/api/v1/offers";
    private static final String TENANT_A = "tenant-a";
    private static final String TENANT_B = "tenant-b";
    private static final int CANDIDATE_ID = 501;
    private static final String EMAIL = "asha.candidate@example.com";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final Set<String> MANAGER_PERMS = Set.of("offer.manage", "offer.view", "candidate.view");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private JsonMapper jsonMapper;
    @Autowired private OfferRepository offerRepository;
    @Autowired private OfferReviewLinkRefRepository refRepository;
    @Autowired private OfferCreationTransaction creationTransaction;
    @Autowired private PlatformTransactionManager transactionManager;
    @Autowired private EntityManager entityManager;

    @MockitoSpyBean private OfferNotificationOutboxRepository outboxRepository;
    @MockitoBean private ApplicationServiceClient applicationServiceClient;
    @MockitoBean private CandidateServiceClient candidateServiceClient;
    @MockitoBean private JobServiceClient jobServiceClient;

    private final UUID applicationId = UUID.randomUUID();
    private final UUID jobId = UUID.randomUUID();
    private OffsetDateTime expiresAt;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("delete from offers");
        expiresAt = OffsetDateTime.of(2030, 10, 20, 18, 30, 0, 0, IST);
        doReturn(new ApplicationSummary(applicationId, TENANT_A, CANDIDATE_ID, jobId, "SELECTED"))
                .when(applicationServiceClient).getApplication(applicationId, TENANT_A);
        stubCandidate(EMAIL);
        doReturn(new JobSummary(jobId, TENANT_A, "Backend Engineer", "FULL_TIME", "OPEN"))
                .when(jobServiceClient).getJob(jobId, TENANT_A);
    }

    // ============================================================ HAPPY PATH

    @Test
    void creatingAnOffer_queuesExactlyOneReviewLinkNotification_withTheIntakeContract() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();

        OfferNotificationOutboxEvent event = onlyEvent(offerId);
        assertEquals(TENANT_A, event.getTenantId());
        assertEquals(offerId, event.getOfferId());
        assertEquals(applicationId, event.getApplicationId());
        assertEquals(CANDIDATE_ID, event.getCandidateId());
        assertEquals(jobId, event.getJobId());
        assertEquals("OFFER_REVIEW_LINK", event.getNotificationType());
        assertEquals(1, event.getEventVersion());
        assertEquals("CANDIDATE", event.getRecipientType());
        assertEquals("501", event.getRecipientId());
        assertEquals(OfferOutboxStatus.PENDING, event.getStatus());
        assertEquals(0, event.getAttempts());

        // jsonb normalises key order, so field sets are compared, not sequences.
        JsonNode payload = jsonMapper.readTree(event.getPayload());
        assertEquals(Set.of("eventId", "sourceService", "notificationType", "recipient", "variables",
                "secureLinks", "correlationId", "occurredAt"), Set.copyOf(fieldNames(payload)));
        assertEquals(event.getId().toString(), payload.get("eventId").asString(), "the outbox id is the event id");
        assertEquals("offer-service", payload.get("sourceService").asString());
        assertEquals("OFFER_REVIEW_LINK", payload.get("notificationType").asString());
        assertEquals("CANDIDATE", payload.at("/recipient/type").asString());
        assertEquals("501", payload.at("/recipient/id").asString());
        assertEquals(EMAIL, payload.at("/recipient/email").asString());
        assertEquals("Asha Candidate", payload.at("/recipient/name").asString());
        assertEquals(Set.of("candidateName", "jobTitle", "offerExpiresAt"), Set.copyOf(fieldNames(payload.get("variables"))));
        assertEquals("Asha Candidate", payload.at("/variables/candidateName").asString());
        assertEquals("Backend Engineer", payload.at("/variables/jobTitle").asString());
        assertEquals("20 October 2030, 6:30 PM IST", payload.at("/variables/offerExpiresAt").asString());
        assertEquals(List.of("review"), fieldNames(payload.get("secureLinks")));
        assertEquals(Set.of("resolver", "linkRef"), Set.copyOf(fieldNames(payload.at("/secureLinks/review"))));
        assertEquals("offer-service", payload.at("/secureLinks/review/resolver").asString());
        assertEquals(event.getLinkRef(), payload.at("/secureLinks/review/linkRef").asString());
        assertEquals(offerId.toString(), payload.get("correlationId").asString());
        assertTrue(OffsetDateTime.parse(payload.get("occurredAt").asString()).getOffset() != null);
        assertNull(payload.get("tenantId"), "Notification takes the tenant from the service token");
    }

    @Test
    void linkRef_isOpaque_andSatisfiesNotifications10ARule() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();
        String linkRef = onlyEvent(offerId).getLinkRef();

        assertTrue(linkRef.matches("ofr-[0-9a-f]{32}"), linkRef);
        assertTrue(linkRef.matches("[A-Za-z0-9_-]{1,100}") && !linkRef.startsWith("eyJ"), "Notification 10A rule");
        for (String revealing : List.of(TENANT_A, String.valueOf(CANDIDATE_ID), offerId.toString(), applicationId.toString(),
                currentJti(offerId), EMAIL)) {
            assertFalse(linkRef.contains(revealing), "reference reveals " + revealing);
        }
    }

    @Test
    void outboxAndReferenceHoldNoUrlTokenJtiSalaryOrSecret() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();
        String jti = currentJti(offerId);

        for (String table : List.of("offer_notification_outbox", "offer_review_link_refs")) {
            for (Map<String, Object> row : jdbcTemplate.queryForList("select row_to_json(t)::text as r from " + table + " t")) {
                String text = ((String) row.get("r")).toLowerCase(Locale.ROOT);
                assertFalse(text.contains("://"), table);
                assertFalse(text.contains("eyj"), table);
                assertFalse(text.contains("token="), table);
                assertFalse(text.contains("bearer"), table);
                assertFalse(text.contains("2400000"), table + " holds the salary");
                assertFalse(text.contains("full_time"), table + " holds the employment type");
                assertFalse(text.contains("local-development-offer-public-token-secret"), table);
                if (table.equals("offer_notification_outbox")) {
                    assertFalse(text.contains(jti), "the outbox must not hold the public-token JTI");
                }
            }
        }
        OfferNotificationOutboxEvent event = onlyEvent(offerId);
        assertFalse(event.getPayload().contains(jti));
        assertFalse(event.toString().contains(event.getLinkRef()));
        assertFalse(refRepository.findByTenantIdAndOfferId(TENANT_A, offerId).getFirst().toString().contains(jti));
    }

    // ===================================================== REVIEW-LINK VERSION

    @Test
    void theReference_namesTheOffersCurrentReviewLinkVersion() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();

        OfferReviewLinkRef ref = refRepository.findByTenantIdAndLinkRef(TENANT_A, onlyEvent(offerId).getLinkRef()).orElseThrow();
        Offer offer = offerRepository.findByTenantIdAndId(TENANT_A, offerId).orElseThrow();
        assertEquals(offerId, ref.getOfferId());
        assertEquals(offer.getPublicTokenJti(), ref.getTokenJti());
        assertTrue(ref.isCurrentFor(offer));
    }

    @Test
    void regeneratingTheReviewLink_neverChangesTheStoredReference_whichThenReadsAsSuperseded(CapturedOutput output)
            throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();
        OfferNotificationOutboxEvent before = onlyEvent(offerId);
        OfferReviewLinkRef refBefore = refRepository.findByTenantIdAndLinkRef(TENANT_A, before.getLinkRef()).orElseThrow();

        MvcResult issued = mockMvc.perform(post(BASE + "/" + offerId + "/public-link")
                        .header("Authorization", "Bearer " + hrToken(TENANT_A)))
                .andExpect(status().isOk()).andReturn();
        String reviewUrl = jsonMapper.readTree(issued.getResponse().getContentAsString()).at("/data/reviewUrl").asString();
        assertTrue(reviewUrl.contains("/offers/review?token=eyJ"), "a real signed link was issued");

        OfferNotificationOutboxEvent after = onlyEvent(offerId);
        OfferReviewLinkRef refAfter = refRepository.findByTenantIdAndLinkRef(TENANT_A, before.getLinkRef()).orElseThrow();
        Offer offer = offerRepository.findByTenantIdAndId(TENANT_A, offerId).orElseThrow();
        assertEquals(before.getPayload(), after.getPayload(), "the queued notification is untouched");
        assertEquals(before.getLinkRef(), after.getLinkRef());
        assertEquals(refBefore.getTokenJti(), refAfter.getTokenJti(), "the reference keeps its intended version");
        assertNotEquals(offer.getPublicTokenJti(), refAfter.getTokenJti(), "the offer moved on to the new link");
        assertFalse(refAfter.isCurrentFor(offer), "a later resolver can see the reference is superseded");

        String token = reviewUrl.substring(reviewUrl.indexOf("token=") + 6);
        String stored = String.join(" ", jdbcTemplate.queryForList(
                "select row_to_json(t)::text from offer_notification_outbox t", String.class))
                + String.join(" ", jdbcTemplate.queryForList("select row_to_json(t)::text from offer_review_link_refs t", String.class));
        assertFalse(stored.contains(token));
        assertFalse(output.getAll().contains(token), "the signed token is never logged");
        assertFalse(output.getAll().contains(refBefore.getTokenJti()), "the JTI is never logged");
    }

    // ============================================================ IDEMPOTENCY

    @Test
    void repeatingTheSameCreation_isRefused_andLeavesOneEvent() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();

        create().andExpect(status().isConflict());

        assertEquals(1, count("offer_notification_outbox"));
        assertEquals(1, count("offer_review_link_refs"));
        assertEquals(offerId, onlyEvent(offerId).getOfferId());
    }

    @Test
    void concurrentCreations_produceOneOfferAndOneEvent() throws Exception {
        int n = 6;
        ExecutorService pool = Executors.newFixedThreadPool(n);
        CountDownLatch ready = new CountDownLatch(n);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < n; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    go.await();
                    return create().actions().andReturn().getResponse().getStatus();
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            go.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
            assertEquals(1, statuses.stream().filter(s -> s == 201).count(), statuses.toString());
            assertEquals(n - 1, statuses.stream().filter(s -> s == 409).count(), statuses.toString());
        } finally {
            pool.shutdownNow();
        }
        assertEquals(1, count("offers"));
        assertEquals(1, count("offer_notification_outbox"));
        assertEquals(1, count("offer_review_link_refs"));
    }

    @Test
    void theDatabase_refusesASecondReviewLinkEventForOneOffer() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();
        OfferNotificationOutboxEvent existing = onlyEvent(offerId);

        assertThrows(org.springframework.dao.DataIntegrityViolationException.class, () -> jdbcTemplate.update("""
                insert into offer_notification_outbox (id, tenant_id, offer_id, application_id, candidate_id, job_id,
                    notification_type, event_version, recipient_type, recipient_id, link_ref, payload, status,
                    next_attempt_at)
                values (?, ?, ?, ?, ?, ?, 'OFFER_REVIEW_LINK', 1, 'CANDIDATE', '501', ?, '{}'::jsonb, 'PENDING', now())""",
                UUID.randomUUID(), TENANT_A, offerId, applicationId, CANDIDATE_ID, jobId, existing.getLinkRef()));
    }

    // ========================================================== TRANSACTIONS

    @Test
    void rollbackOfTheCreationTransaction_leavesNoOfferReferenceOrEvent() {
        TransactionTemplate outer = new TransactionTemplate(transactionManager);

        assertThrows(IllegalStateException.class, () -> outer.executeWithoutResult(status -> {
            creationTransaction.persist(newOffer(TENANT_A), candidate(EMAIL));
            assertEquals(1, count("offer_notification_outbox"), "written inside the transaction");
            throw new IllegalStateException("simulated failure after the outbox write");
        }));

        assertEquals(0, count("offers"));
        assertEquals(0, count("offer_review_link_refs"));
        assertEquals(0, count("offer_notification_outbox"));
    }

    @Test
    void outboxWriteFailure_rollsTheOfferBack() throws Exception {
        doThrow(new DataAccessResourceFailureException("outbox unavailable")).when(outboxRepository).saveAndFlush(any());

        create().andExpect(status().is5xxServerError());

        assertEquals(0, count("offers"));
        assertEquals(0, count("offer_review_link_refs"));
        assertEquals(0, count("offer_notification_outbox"));
    }

    // ============================================================ ELIGIBILITY

    @Test
    void candidateWithoutAUsableEmail_getsTheOfferButNoNotification(CapturedOutput output) throws Exception {
        for (String email : new String[]{null, " ", "not-an-email", "a@b@c.example"}) {
            jdbcTemplate.update("delete from offers");
            stubCandidate(email);

            UUID offerId = create().andExpect(status().isCreated()).andReturnId();

            assertEquals(0, count("offer_notification_outbox"));
            assertNull(offerRepository.findByTenantIdAndId(TENANT_A, offerId).orElseThrow().getPublicTokenJti(),
                    "no reference was reserved");
        }
        assertTrue(output.getAll().contains("created without a review-link notification: candidate"));
        assertFalse(output.getAll().contains("not-an-email"), "the address is never logged");
    }

    @Test
    void jobTitleCarryingLinkMaterial_isNotQueued() throws Exception {
        doReturn(new JobSummary(jobId, TENANT_A, "See https://evil.example/x", "FULL_TIME", "OPEN"))
                .when(jobServiceClient).getJob(jobId, TENANT_A);

        create().andExpect(status().isCreated());

        assertEquals(0, count("offer_notification_outbox"));
    }

    // ======================================================== TENANT / SCOPE

    @Test
    void referencesAndEventsAreTenantScoped() throws Exception {
        UUID offerId = create().andExpect(status().isCreated()).andReturnId();
        String linkRef = onlyEvent(offerId).getLinkRef();

        assertTrue(refRepository.findByTenantIdAndLinkRef(TENANT_B, linkRef).isEmpty());
        assertTrue(refRepository.findByTenantIdAndOfferId(TENANT_B, offerId).isEmpty());
        assertTrue(outboxRepository.findByTenantIdAndOfferId(TENANT_B, offerId).isEmpty());
        assertEquals(List.of(TENANT_A), jdbcTemplate.queryForList(
                "select distinct tenant_id from offer_notification_outbox", String.class));
    }

    @Test
    void newEntities_haveNoJpaRelationships_andOnlySameServiceForeignKeys() {
        assertTrue(entityManager.getMetamodel().entity(OfferNotificationOutboxEvent.class).getAttributes().stream()
                .noneMatch(Attribute::isAssociation));
        assertTrue(entityManager.getMetamodel().entity(OfferReviewLinkRef.class).getAttributes().stream()
                .noneMatch(Attribute::isAssociation));
        assertEquals(Set.of("offers", "offer_review_link_refs"), Set.copyOf(jdbcTemplate.queryForList("""
                select distinct ccu.table_name from information_schema.table_constraints tc
                join information_schema.constraint_column_usage ccu on tc.constraint_name = ccu.constraint_name
                where tc.constraint_type = 'FOREIGN KEY'
                  and tc.table_name in ('offer_notification_outbox', 'offer_review_link_refs')""", String.class)));
    }

    // ================================================================ helpers

    private void stubCandidate(String email) {
        doReturn(candidate(email)).when(candidateServiceClient).getCandidate(CANDIDATE_ID, TENANT_A);
    }

    private static CandidateSummary candidate(String email) {
        return new CandidateSummary(CANDIDATE_ID, TENANT_A, "Asha Candidate", email);
    }

    private Offer newOffer(String tenantId) {
        Offer offer = new Offer(tenantId, applicationId, CANDIDATE_ID, jobId, 20, "hr.user", "Asha Candidate",
                "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(expiresAt);
        return offer;
    }

    private Creation create() {
        return new Creation();
    }

    /** POST /api/v1/offers for this test's application. */
    private final class Creation {

        private ResultActions actions;

        ResultActions actions() throws Exception {
            if (actions == null) {
                actions = mockMvc.perform(post(BASE).header("Authorization", "Bearer " + hrToken(TENANT_A))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"applicationId":"%s","salary":2400000.00,"currency":"INR","employmentType":"FULL_TIME",
                                 "expiresAt":"%s"}""".formatted(applicationId, expiresAt.truncatedTo(ChronoUnit.SECONDS))));
            }
            return actions;
        }

        Creation andExpect(org.springframework.test.web.servlet.ResultMatcher matcher) throws Exception {
            actions().andExpect(matcher);
            return this;
        }

        UUID andReturnId() throws Exception {
            return UUID.fromString(jsonMapper.readTree(actions().andReturn().getResponse().getContentAsString())
                    .at("/data/id").asString());
        }
    }

    private OfferNotificationOutboxEvent onlyEvent(UUID offerId) {
        List<OfferNotificationOutboxEvent> events = outboxRepository.findByTenantIdAndOfferId(TENANT_A, offerId);
        assertEquals(1, events.size());
        return events.getFirst();
    }

    private String currentJti(UUID offerId) {
        return jdbcTemplate.queryForObject("select public_token_jti from offers where id = ?", String.class, offerId);
    }

    private int count(String table) {
        return jdbcTemplate.queryForObject("select count(*) from " + table, Integer.class);
    }

    private static List<String> fieldNames(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.propertyNames().forEach(names::add);
        return names;
    }

    private static String hrToken(String tenantId) {
        return TestJwtIssuer.accessToken(20, "hr.user", "HR_MANAGER", tenantId, MANAGER_PERMS);
    }
}
