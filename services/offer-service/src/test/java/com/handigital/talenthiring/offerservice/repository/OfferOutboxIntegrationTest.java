package com.handigital.talenthiring.offerservice.repository;

import com.handigital.talenthiring.offerservice.client.ApplicationServiceClient;
import com.handigital.talenthiring.offerservice.client.CandidateServiceClient;
import com.handigital.talenthiring.offerservice.client.JobServiceClient;
import com.handigital.talenthiring.offerservice.dto.PublicOfferRespondRequest;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferStatus;
import com.handigital.talenthiring.offerservice.security.PublicOfferTokenService;
import com.handigital.talenthiring.offerservice.service.PublicOfferService;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import com.handigital.talenthiring.offerservice.testsupport.RateCardTestData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Phase 10B step 3: the candidate's answer and its outbox event commit
 * together, against real Testcontainers PostgreSQL. Nothing is delivered yet;
 * the downstream clients are mocked only to prove none is ever called.
 */
@SpringBootTest
@AutoConfigureMockMvc
class OfferOutboxIntegrationTest {

    private static final String RESPOND = "/api/v1/offers/public/respond";
    private static final String TENANT = "tenant-a";
    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final int CANDIDATE_ID = 501;
    private static final Set<String> CONTRACT_KEYS = Set.of(
            "eventId", "eventType", "eventVersion", "offerId", "applicationId", "candidateId", "jobId",
            "outcome", "reason", "actorType", "occurredAt");

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private OfferOutboxRepository outboxRepository;

    @Autowired
    private PublicOfferService publicOfferService;

    @Autowired
    private PublicOfferTokenService tokenService;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private DataSource dataSource;

    @Value("${offer.public-token.secret}")
    private String publicTokenSecret;

    @MockitoBean
    private ApplicationServiceClient applicationServiceClient;

    @MockitoBean
    private CandidateServiceClient candidateServiceClient;

    @MockitoBean
    private JobServiceClient jobServiceClient;

    @BeforeEach
    @AfterEach
    void clean() {
        RateCardTestData.deleteAllRateCards(jdbcTemplate);
        jdbcTemplate.update("delete from offer_outbox");
        jdbcTemplate.update("delete from offers");
    }

    // ============================================================== ATOMICITY

    @Test
    void accept_commitsOfferAcceptedAndExactlyOneOfferAcceptedEvent() throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);

        respond(token, "ACCEPT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer accepted"))
                .andExpect(jsonPath("$.data.status").value("ACCEPTED"));

        assertEquals("ACCEPTED", offerStatus(offer.getId()));
        Map<String, Object> row = onlyOutboxRow();
        assertEquals("OfferAccepted", row.get("event_type"));
        assertEquals(1, row.get("event_version"));
        assertEquals("PENDING", row.get("status"));
        assertEquals(0, row.get("attempts"));
        assertNotNull(row.get("next_attempt_at"));
        assertNull(row.get("last_error"));
        assertNull(row.get("delivered_at"));
        assertEquals(TENANT, row.get("tenant_id"));
        assertEquals(offer.getId(), row.get("offer_id"));
        assertEquals(offer.getApplicationId(), row.get("application_id"));

        Map<String, String> payload = payload();
        assertEquals(row.get("id").toString(), payload.get("eventId"), "one eventId: row id == payload eventId");
        assertEquals("OfferAccepted", payload.get("eventType"));
        assertEquals("1", payload.get("eventVersion"));
        assertEquals(offer.getId().toString(), payload.get("offerId"));
        assertEquals(offer.getApplicationId().toString(), payload.get("applicationId"));
        assertEquals(String.valueOf(CANDIDATE_ID), payload.get("candidateId"));
        assertEquals(offer.getJobId().toString(), payload.get("jobId"));
        assertEquals("ACCEPTED", payload.get("outcome"));
        assertNull(payload.get("reason"));
        assertEquals("CANDIDATE", payload.get("actorType"));
        // occurredAt is the same instant the offer records as accepted.
        OffsetDateTime acceptedAt = jdbcTemplate.queryForObject(
                "select accepted_at from offers where id = ?", OffsetDateTime.class, offer.getId());
        assertTrue(acceptedAt.isEqual(OffsetDateTime.parse(payload.get("occurredAt"))));
    }

    @Test
    void decline_commitsOfferDeclinedAndExactlyOneOfferDeclinedEvent() throws Exception {
        Offer offer = saveOffer();

        respond(link(offer), "DECLINE")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.message").value("Offer declined"))
                .andExpect(jsonPath("$.data.status").value("DECLINED"));

        assertEquals("DECLINED", offerStatus(offer.getId()));
        Map<String, Object> row = onlyOutboxRow();
        assertEquals("OfferDeclined", row.get("event_type"));
        Map<String, String> payload = payload();
        assertEquals("OfferDeclined", payload.get("eventType"));
        assertEquals("DECLINED", payload.get("outcome"));
        assertNull(payload.get("reason"), "the public flow does not collect a decline reason yet");
    }

    @Test
    void payload_hasExactlyTheContractFields_andNoSensitiveData() throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);
        String jti = tokenService.verify(token).jti();

        respond(token, "ACCEPT").andExpect(status().isOk());

        List<String> keys = jdbcTemplate.queryForList(
                "select jsonb_object_keys(payload) from offer_outbox", String.class);
        assertEquals(CONTRACT_KEYS, Set.copyOf(keys));
        String raw = jdbcTemplate.queryForObject("select payload::text from offer_outbox", String.class);
        for (String forbidden : List.of(token, jti, publicTokenSecret, "2400000", "Asha Candidate",
                "Backend Engineer", TENANT, "salary", "token", "jti")) {
            assertFalse(raw.contains(forbidden), "payload must not contain " + forbidden);
        }
        assertEquals("jsonb", jdbcTemplate.queryForObject(
                "select pg_typeof(payload)::text from offer_outbox", String.class));
    }

    @Test
    void responseFormatIsUnchanged() throws Exception {
        Offer offer = saveOffer();

        respond(link(offer), "ACCEPT")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("success"))
                .andExpect(jsonPath("$.data.candidateName").value("Asha Candidate"))
                .andExpect(jsonPath("$.data.actionable").value(false))
                .andExpect(jsonPath("$.data.acceptedAt").exists())
                .andExpect(jsonPath("$.data.eventId").doesNotExist())
                .andExpect(jsonPath("$.data.outbox").doesNotExist());
    }

    @Test
    void rolledBackTransaction_leavesTheOfferPendingAndNoOutboxRow() {
        Offer offer = saveOffer();
        String token = link(offer);

        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            publicOfferService.respond(request(token, "ACCEPT"));
            tx.setRollbackOnly();
        });

        assertEquals("PENDING", offerStatus(offer.getId()));
        assertEquals(0, outboxCount());
    }

    @Test
    void failedOutboxInsert_rollsBackTheOfferStatusChangeToo() throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);
        // An OfferAccepted event already exists for this offer, so the insert
        // violates uq_offer_outbox_offer_event_type inside respond's transaction.
        UUID existing = UUID.randomUUID();
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at)
                values (?, ?, ?, ?, 'OfferAccepted', 1, '{}'::jsonb, 'PENDING', 0, now())""",
                existing, TENANT, offer.getId(), offer.getApplicationId());

        respond(token, "ACCEPT").andExpect(status().isConflict());

        assertEquals("PENDING", offerStatus(offer.getId()));
        assertNull(jdbcTemplate.queryForObject("select accepted_at from offers where id = ?",
                OffsetDateTime.class, offer.getId()));
        assertEquals(List.of(existing), jdbcTemplate.queryForList("select id from offer_outbox", UUID.class));
    }

    @Test
    void applicationServiceUnavailable_doesNotMatter_responseSucceedsAndTheEventWaits() throws Exception {
        // In tests every downstream URL is the unreachable 127.0.0.1:9 — and the
        // respond flow must not even try.
        Offer offer = saveOffer();

        respond(link(offer), "ACCEPT").andExpect(status().isOk());

        verifyNoInteractions(applicationServiceClient, candidateServiceClient, jobServiceClient);
        Map<String, Object> row = onlyOutboxRow();
        assertEquals("PENDING", row.get("status"));
        assertEquals(0, row.get("attempts"));
        assertNull(row.get("delivered_at"));
    }

    // ========================================================= NO OUTBOX ROW

    @Test
    void invalidMissingUnknownOrMismatchedToken_createsNoEvent() throws Exception {
        Offer offer = saveOffer();
        Offer other = saveOffer();
        String jti = tokenService.verify(link(offer)).jti();

        respond("garbage", "ACCEPT").andExpect(status().isBadRequest());
        postRespond("{\"decision\":\"ACCEPT\"}").andExpect(status().isBadRequest());
        respond(forge(UUID.randomUUID().toString(), offer.getId()), "ACCEPT").andExpect(status().isBadRequest());
        respond(forge(jti, other.getId()), "ACCEPT").andExpect(status().isBadRequest());

        assertEquals(0, outboxCount());
        assertEquals("PENDING", offerStatus(offer.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = { "Accepted", "MAYBE", "" })
    void invalidDecision_createsNoEvent(String decision) throws Exception {
        Offer offer = saveOffer();

        respond(link(offer), decision).andExpect(status().isBadRequest());

        assertEquals(0, outboxCount());
    }

    @Test
    void withdrawnOffer_createsNoEvent() throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);
        mockMvc.perform(patch("/api/v1/offers/" + offer.getId() + "/withdraw")
                .header("Authorization", "Bearer " + hrToken()))
                .andExpect(status().isOk());

        respond(token, "ACCEPT").andExpect(status().isGone());

        assertEquals(0, outboxCount());
    }

    @Test
    void expiredOffer_createsNoEvent() throws Exception {
        Offer offer = newOffer();
        offer.setExpiresAt(OffsetDateTime.now(IST).minusMinutes(1));
        offer = offerRepository.save(offer);

        respond(link(offer), "ACCEPT").andExpect(status().isConflict());

        assertEquals(0, outboxCount());
        assertEquals("PENDING", offerStatus(offer.getId()));
    }

    @ParameterizedTest
    @CsvSource({ "ACCEPT, ACCEPT", "ACCEPT, DECLINE", "DECLINE, DECLINE", "DECLINE, ACCEPT" })
    void alreadyAnswered_secondAnswerCreatesNoSecondEvent(String first, String second) throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);

        respond(token, first).andExpect(status().isOk());
        respond(token, second)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_ALREADY_RESPONDED"));

        assertEquals(1, outboxCount());
    }

    // ============================================================ CONCURRENCY

    @ParameterizedTest
    @ValueSource(strings = { "ACCEPT", "DECLINE" })
    void eightConcurrentAnswers_exactlyOneSucceeds_andExactlyOneEvent(String decision) throws Exception {
        Offer offer = saveOffer();
        String token = link(offer);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Integer> statuses = new ArrayList<>();
        try {
            List<Future<Integer>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                futures.add(pool.submit(() -> {
                    start.await();
                    return respond(token, decision).andReturn().getResponse().getStatus();
                }));
            }
            start.countDown();
            for (Future<Integer> future : futures) {
                statuses.add(future.get(60, TimeUnit.SECONDS));
            }
        } finally {
            pool.shutdownNow();
        }

        assertEquals(1, statuses.stream().filter(s -> s == 200).count(), statuses::toString);
        assertEquals(7, statuses.stream().filter(s -> s == 409).count(), statuses::toString);
        assertEquals(1, outboxCount());
        assertEquals("ACCEPT".equals(decision) ? "OfferAccepted" : "OfferDeclined",
                jdbcTemplate.queryForObject("select event_type from offer_outbox", String.class));
    }

    // ===================================================== RELAY QUERY SHAPE

    @Test
    void lockDuePending_returnsOnlyDuePendingRows_oldestFirst() {
        Offer a = saveOffer();
        Offer b = saveOffer();
        Offer c = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        UUID older = insertEvent(a, "PENDING", now.minusMinutes(5), now.minusMinutes(10));
        UUID newer = insertEvent(b, "PENDING", now.minusMinutes(1), now.minusMinutes(2));
        insertEvent(c, "PENDING", now.plusHours(1), now.minusMinutes(1)); // not due yet
        insertEvent(c, "DELIVERED", now.minusMinutes(1), now.minusMinutes(30), "OfferDeclined");

        List<UUID> due = new TransactionTemplate(transactionManager)
                .execute(tx -> outboxRepository.lockDuePending(now, 10).stream().map(OfferOutboxEvent::getId).toList());

        assertEquals(List.of(older, newer), due);
    }

    @Test
    void lockDuePending_skipsRowsAnotherTransactionHolds() throws Exception {
        Offer a = saveOffer();
        Offer b = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        UUID first = insertEvent(a, "PENDING", now.minusMinutes(5), now.minusMinutes(10));
        UUID second = insertEvent(b, "PENDING", now.minusMinutes(5), now.minusMinutes(5));

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<UUID>> holder = pool.submit(() -> new TransactionTemplate(transactionManager).execute(tx -> {
                List<UUID> ids = outboxRepository.lockDuePending(now, 1).stream().map(OfferOutboxEvent::getId).toList();
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ids;
            }));
            assertTrue(locked.await(30, TimeUnit.SECONDS));

            List<UUID> seenWhileLocked = new TransactionTemplate(transactionManager).execute(
                    tx -> outboxRepository.lockDuePending(now, 10).stream().map(OfferOutboxEvent::getId).toList());
            release.countDown();

            assertEquals(List.of(first), holder.get(30, TimeUnit.SECONDS));
            assertEquals(List.of(second), seenWhileLocked);
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    // ============================================ PER-APPLICATION ORDER (Batch 3)

    @Test
    void lockDuePending_holdsBackANewerEventWhileAnOlderOneOfTheSameApplicationIsPending() {
        Offer a = saveOffer();
        Offer b = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        // a's older event is in retry back-off (not due); its newer one is due.
        UUID olderOfA = insertEvent(a, "PENDING", now.plusMinutes(5), now.minusMinutes(10), "RateCardSent");
        UUID newerOfA = insertEvent(a, "PENDING", now.minusMinutes(1), now.minusMinutes(5), "RateCardAccepted");
        UUID onlyOfB = insertEvent(b, "PENDING", now.minusMinutes(1), now.minusMinutes(1), "OfferAccepted");

        assertEquals(List.of(onlyOfB), due(now, true), "a's acceptance waits; b is not held up");

        jdbcTemplate.update("update offer_outbox set status = 'DELIVERED', delivered_at = now() where id = ?", olderOfA);
        assertEquals(List.of(newerOfA, onlyOfB), due(now, true));
    }

    @Test
    void lockDuePending_aFailedOlderEventDoesNotBlockTheApplication() {
        Offer a = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        insertEvent(a, "FAILED", now.minusMinutes(5), now.minusMinutes(10), "RateCardSent");
        UUID newer = insertEvent(a, "PENDING", now.minusMinutes(1), now.minusMinutes(5), "RateCardAccepted");

        assertEquals(List.of(newer), due(now, true));
    }

    @Test
    void lockDuePending_withRateCardEventsOff_leavesThemPendingAndOfferEventsFlow() {
        Offer a = saveOffer();
        Offer b = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        UUID sent = insertEvent(a, "PENDING", now.minusMinutes(5), now.minusMinutes(10), "RateCardSent");
        UUID offerEvent = insertEvent(b, "PENDING", now.minusMinutes(1), now.minusMinutes(2), "OfferAccepted");

        assertEquals(List.of(offerEvent), due(now, false));
        assertEquals("PENDING", jdbcTemplate.queryForObject("select status from offer_outbox where id = ?", String.class, sent));
        assertEquals(0, jdbcTemplate.queryForObject("select attempts from offer_outbox where id = ?", Integer.class, sent));

        assertEquals(List.of(sent, offerEvent), due(now, true), "switched back on, it is delivered");
    }

    @Test
    void lockDuePending_twoWorkers_eachTakeADifferentApplication_neverTheSameApplicationTwice() throws Exception {
        Offer a = saveOffer();
        Offer b = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        UUID firstOfA = insertEvent(a, "PENDING", now.minusMinutes(5), now.minusMinutes(10), "RateCardSent");
        insertEvent(a, "PENDING", now.minusMinutes(5), now.minusMinutes(9), "RateCardAccepted");
        UUID onlyOfB = insertEvent(b, "PENDING", now.minusMinutes(5), now.minusMinutes(8), "OfferAccepted");

        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        try {
            Future<List<UUID>> holder = pool.submit(() -> new TransactionTemplate(transactionManager).execute(tx -> {
                List<UUID> ids = outboxRepository.lockDuePending(now, 1, true).stream()
                        .map(OfferOutboxEvent::getId).toList();
                locked.countDown();
                try {
                    release.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return ids;
            }));
            assertTrue(locked.await(30, TimeUnit.SECONDS));

            List<UUID> seenWhileLocked = due(now, true);
            release.countDown();

            assertEquals(List.of(firstOfA), holder.get(30, TimeUnit.SECONDS));
            assertEquals(List.of(onlyOfB), seenWhileLocked, "b runs concurrently; a's second event waits for its first");
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
    }

    @Test
    void schema_v10AllowsTheRateCardEventTypes_andStillRejectsOthers() {
        Offer offer = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        insertEvent(offer, "PENDING", now, now, "RateCardSent");
        insertEvent(offer, "PENDING", now, now, "RateCardAccepted");

        assertThrows(DataIntegrityViolationException.class,
                () -> insertEvent(offer, "PENDING", now, now, "RateCardWithdrawn"));
        assertThrows(DataIntegrityViolationException.class,
                () -> insertEvent(offer, "PENDING", now, now, "RateCardSent"),
                "still one event of each type per offer");
    }

    // ================================ COMMIT-ORDER SEQUENCE (Batch 3 remediation)

    @Test
    void lockDuePending_followsInsertOrder_notTheApplicationClock() {
        Offer a = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        // A skewed clock stamped the acceptance half an hour BEFORE its send.
        UUID sent = insertEvent(a, "PENDING", now.minusMinutes(1), now.minusMinutes(1), "RateCardSent");
        UUID accepted = insertEvent(a, "PENDING", now.minusMinutes(1), now.minusMinutes(30), "RateCardAccepted");

        assertTrue(seq(sent) < seq(accepted));
        assertEquals(List.of(sent), due(now, true), "the send goes first whatever created_at says");

        jdbcTemplate.update("update offer_outbox set status = 'DELIVERED', delivered_at = now() where id = ?", sent);
        assertEquals(List.of(accepted), due(now, true));
    }

    @Test
    void sameApplicationInserts_waitForTheEarlierTransaction_soSeqFollowsCommitOrder() throws Exception {
        Offer a = saveOffer();
        Offer b = saveOffer();
        OffsetDateTime now = OffsetDateTime.now(IST);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection first = dataSource.getConnection(); Connection second = dataSource.getConnection()) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            UUID sent = rawInsert(first, a, "RateCardSent", now.minusMinutes(1));

            // Another application is not held up by a's open transaction.
            UUID otherApplication = pool.submit(() -> insertEvent(b, "PENDING", now.minusMinutes(1),
                    now.minusMinutes(1), "OfferAccepted")).get(10, TimeUnit.SECONDS);

            // The same application waits for a's transaction before it can draw a seq.
            Future<UUID> accepted = pool.submit(() -> {
                UUID id = rawInsert(second, a, "RateCardAccepted", now.minusHours(1));
                second.commit();
                return id;
            });
            awaitAdvisoryLockWait(accepted);
            assertEquals(List.of(otherApplication), due(now, true),
                    "while the send is uncommitted, nothing of application a can be claimed");

            first.commit();
            UUID acceptedId = accepted.get(10, TimeUnit.SECONDS);

            assertTrue(seq(sent) < seq(acceptedId), "seq follows commit order");
            assertEquals(List.of(sent, otherApplication), due(now, true));
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void schema_commitOrderSequenceTriggerAndIndex() {
        assertEquals(1L, jdbcTemplate.queryForObject(
                "select cache_size from pg_sequences where sequencename = 'offer_outbox_seq'", Long.class),
                "CACHE 1: no per-session ranges");
        assertEquals(1, jdbcTemplate.queryForObject(
                "select count(*) from pg_trigger where tgname = 'trg_offer_outbox_assign_seq' and not tgisinternal",
                Integer.class));
        Set<String> indexes = Set.copyOf(jdbcTemplate.queryForList(
                "select indexname from pg_indexes where tablename = 'offer_outbox'", String.class));
        assertTrue(indexes.contains("ix_offer_outbox_application_pending_seq"), indexes::toString);
        assertFalse(indexes.contains("ix_offer_outbox_application_pending"), indexes::toString);

        Offer offer = saveOffer();
        UUID id = UUID.randomUUID();
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at, seq)
                values (?, ?, ?, ?, 'OfferAccepted', 1, '{}'::jsonb, 'PENDING', 0, now(), now(), -5)""",
                id, TENANT, offer.getId(), offer.getApplicationId());
        assertTrue(seq(id) > 0, "a caller cannot choose its place in the order");
    }

    private long seq(UUID id) {
        return jdbcTemplate.queryForObject("select seq from offer_outbox where id = ?", Long.class, id);
    }

    private UUID rawInsert(Connection connection, Offer offer, String eventType, OffsetDateTime createdAt)
            throws Exception {
        UUID id = UUID.randomUUID();
        UUID rateCardId = eventType.startsWith("RateCard")
                ? RateCardTestData.cardForOffer(jdbcTemplate, offer.getId()) : null;
        try (PreparedStatement insert = connection.prepareStatement("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at,
                                          rate_card_id, card_version)
                values (?, ?, ?, ?, ?, 1, '{}'::jsonb, 'PENDING', 0, ?, ?, ?::uuid,
                        case when ?::uuid is null then null else 1 end)""")) {
            insert.setObject(8, rateCardId);
            insert.setObject(9, rateCardId);
            insert.setObject(1, id);
            insert.setString(2, TENANT);
            insert.setObject(3, offer.getId());
            insert.setObject(4, offer.getApplicationId());
            insert.setString(5, eventType);
            insert.setObject(6, createdAt);
            insert.setObject(7, createdAt);
            insert.executeUpdate();
        }
        return id;
    }

    private void awaitAdvisoryLockWait(Future<?> insert) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            assertFalse(insert.isDone(), "the second insert did not wait for the first transaction");
            Integer waiting = jdbcTemplate.queryForObject("select count(*) from pg_stat_activity"
                    + " where datname = current_database() and wait_event = 'advisory'", Integer.class);
            if (waiting != null && waiting > 0) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("the second insert never waited on the application's advisory lock");
    }

    private List<UUID> due(OffsetDateTime now, boolean includeRateCardEvents) {
        return new TransactionTemplate(transactionManager).execute(tx -> outboxRepository
                .lockDuePending(now, 10, includeRateCardEvents).stream().map(OfferOutboxEvent::getId).toList());
    }

    // ================================================================= SCHEMA

    @Test
    void schema_indexesConstraintsAndNoCrossServiceForeignKeys() {
        Set<String> indexes = Set.copyOf(jdbcTemplate.queryForList(
                "select indexname from pg_indexes where tablename = 'offer_outbox'", String.class));
        assertTrue(indexes.containsAll(Set.of(
                "offer_outbox_pkey", "ix_offer_outbox_status_next_attempt", "uq_offer_outbox_offer_event_type")),
                indexes::toString);
        assertEquals(
                "CREATE INDEX ix_offer_outbox_status_next_attempt ON public.offer_outbox USING btree (status, next_attempt_at)",
                jdbcTemplate.queryForObject(
                        "select indexdef from pg_indexes where indexname = 'ix_offer_outbox_status_next_attempt'",
                        String.class));

        List<String> referenced = jdbcTemplate.queryForList("""
                select confrelid::regclass::text from pg_constraint
                where conrelid = 'offer_outbox'::regclass and contype = 'f'""", String.class);
        assertEquals(List.of("offers", "rate_card_versions"), referenced.stream().sorted().toList(),
                "FKs reach only this service's own tables (offers; rate_card_versions since V12)");

        assertEquals("jsonb", jdbcTemplate.queryForObject("""
                select data_type from information_schema.columns
                where table_name = 'offer_outbox' and column_name = 'payload'""", String.class));
        Set<String> checks = Set.copyOf(jdbcTemplate.queryForList(
                "select conname from pg_constraint where conrelid = 'offer_outbox'::regclass and contype = 'c'",
                String.class));
        assertTrue(checks.containsAll(Set.of("ck_offer_outbox_event_type", "ck_offer_outbox_status",
                "ck_offer_outbox_attempts", "ck_offer_outbox_event_version")), checks::toString);
    }

    // ================================================================ HELPERS

    private Offer saveOffer() {
        return offerRepository.save(newOffer());
    }

    private static Offer newOffer() {
        Offer offer = new Offer(TENANT, UUID.randomUUID(), CANDIDATE_ID, UUID.randomUUID(), 20, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(OffsetDateTime.now(IST).plusDays(7));
        return offer;
    }

    /**
     * Issues a review token and stores its JTI, as the staff link endpoint does.
     */
    private String link(Offer offer) {
        PublicOfferTokenService.IssuedToken issued = tokenService.issue(offer.getId(), offer.getTenantId());
        jdbcTemplate.update("update offers set public_token_jti = ? where id = ?", issued.jti(), offer.getId());
        return issued.token();
    }

    private String forge(String jti, UUID offerId) {
        Instant now = Instant.now();
        return Jwts.builder().id(jti).subject(offerId.toString())
                .claim("type", "offer_review").claim("tenantId", TENANT)
                .issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(3600)))
                .signWith(Keys.hmacShaKeyFor(publicTokenSecret.getBytes(StandardCharsets.UTF_8)))
                .compact();
    }

    private static PublicOfferRespondRequest request(String token, String decision) {
        PublicOfferRespondRequest request = new PublicOfferRespondRequest();
        request.setToken(token);
        request.setDecision(decision);
        return request;
    }

    private ResultActions respond(String token, String decision) throws Exception {
        return postRespond("{\"token\":\"" + token + "\",\"decision\":\"" + decision + "\"}");
    }

    private ResultActions postRespond(String json) throws Exception {
        return mockMvc.perform(post(RESPOND).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private static String hrToken() {
        return com.handigital.talenthiring.offerservice.security.TestJwtIssuer.accessToken(
                20, "hr.user", "HR_MANAGER", TENANT, Set.of("offer.manage", "offer.view", "candidate.view"));
    }

    private UUID insertEvent(Offer offer, String status, OffsetDateTime nextAttemptAt, OffsetDateTime createdAt) {
        return insertEvent(offer, status, nextAttemptAt, createdAt, "OfferAccepted");
    }

    private UUID insertEvent(Offer offer, String status, OffsetDateTime nextAttemptAt, OffsetDateTime createdAt,
            String eventType) {
        UUID id = UUID.randomUUID();
        UUID rateCardId = eventType.startsWith("RateCard")
                ? RateCardTestData.cardForOffer(jdbcTemplate, offer.getId()) : null;
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at,
                                          rate_card_id, card_version)
                values (?, ?, ?, ?, ?, 1, '{}'::jsonb, ?, 0, ?, ?, ?, ?)""",
                id, TENANT, offer.getId(), offer.getApplicationId(), eventType, status, nextAttemptAt, createdAt,
                rateCardId, rateCardId == null ? null : 1);
        return id;
    }

    private String offerStatus(UUID offerId) {
        return jdbcTemplate.queryForObject("select status from offers where id = ?", String.class, offerId);
    }

    private int outboxCount() {
        return jdbcTemplate.queryForObject("select count(*) from offer_outbox", Integer.class);
    }

    private Map<String, Object> onlyOutboxRow() {
        assertEquals(1, outboxCount());
        return jdbcTemplate.queryForMap("select * from offer_outbox");
    }

    /** The single row's payload as text values, read by PostgreSQL itself. */
    private Map<String, String> payload() {
        Map<String, String> values = new java.util.HashMap<>();
        for (String key : CONTRACT_KEYS) {
            values.put(key, jdbcTemplate.queryForObject(
                    "select payload ->> ? from offer_outbox", String.class, key));
        }
        return values;
    }
}
