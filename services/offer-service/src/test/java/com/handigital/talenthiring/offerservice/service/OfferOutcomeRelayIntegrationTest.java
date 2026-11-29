package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationOutcomeClient;
import com.handigital.talenthiring.offerservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.offerservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.offerservice.entity.EmploymentType;
import com.handigital.talenthiring.offerservice.entity.Offer;
import com.handigital.talenthiring.offerservice.repository.OfferRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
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
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * The relay's claim → deliver → record cycle against real Testcontainers
 * PostgreSQL. The HTTP client is mocked so each delivery result is chosen by
 * the test (the client's own classification is ApplicationOutcomeClientTest).
 * Scheduling is off in tests (TestDatabaseIsolation); runOnce is driven here.
 */
@SpringBootTest
class OfferOutcomeRelayIntegrationTest {

    private static final ZoneOffset IST = ZoneOffset.ofHoursMinutes(5, 30);
    private static final String TENANT = "tenant-a";

    @Autowired
    private OfferOutcomeRelay relay;

    @Autowired
    private OfferOutboxStore store;

    @Autowired
    private com.handigital.talenthiring.offerservice.config.OutboxRelayProperties properties;

    @Autowired
    private OfferRepository offerRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @MockitoBean
    private ApplicationOutcomeClient client;

    private OffsetDateTime now;

    @BeforeEach
    @org.junit.jupiter.api.AfterEach
    void clean() {
        com.handigital.talenthiring.offerservice.testsupport.RateCardTestData.deleteAllRateCards(jdbcTemplate);
        jdbcTemplate.update("delete from offer_outbox");
        jdbcTemplate.update("delete from offers");
        now = OffsetDateTime.now(IST).truncatedTo(ChronoUnit.MICROS);
    }

    // ================================================================ SUCCESS

    @Test
    void delivered_marksTheRowDelivered_andItIsNeverSentAgain() {
        UUID id = pendingEvent(now.minusSeconds(1));
        jdbcTemplate.update("update offer_outbox set last_error = 'HTTP 503' where id = ?", id);
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.delivered());

        OfferOutcomeRelay.RunSummary summary = relay.runOnce(now);

        assertEquals(new OfferOutcomeRelay.RunSummary(1, 1, 0, 0), summary);
        Map<String, Object> row = row(id);
        assertEquals("DELIVERED", row.get("status"));
        assertNotNull(row.get("delivered_at"));
        assertNull(row.get("last_error"));
        assertEquals(1, row.get("attempts"));

        relay.runOnce(now.plusDays(1));
        verify(client, times(1)).deliver(any());
    }

    @Test
    void theClientReceivesTheStoredRowExactly() {
        UUID id = pendingEvent(now.minusSeconds(1));
        String stored = jdbcTemplate.queryForObject("select payload::text from offer_outbox where id = ?", String.class, id);
        when(client.deliver(any())).thenAnswer(invocation -> {
            ClaimedOutboxEvent event = invocation.getArgument(0);
            assertEquals(id, event.id());
            assertEquals(TENANT, event.tenantId());
            assertEquals(stored, event.payload(), "the stored payload, not a rebuilt event");
            return OutcomeDeliveryResult.delivered();
        });

        assertEquals(1, relay.runOnce(now).delivered());
    }

    // ================================================================== RETRY

    @Test
    void retryable_incrementsAttempts_andFollowsTheBackoff() {
        UUID id = pendingEvent(now.minusSeconds(1));
        OffsetDateTime t = now;
        Duration[] expected = {Duration.ofSeconds(5), Duration.ofSeconds(30), Duration.ofMinutes(2),
                Duration.ofMinutes(10), Duration.ofHours(1), Duration.ofHours(1)};

        for (int attempt = 1; attempt <= expected.length; attempt++) {
            store.claimDue(t);
            store.record(id, OutcomeDeliveryResult.retry("HTTP 503 SERVICE_UNAVAILABLE"), t);
            Map<String, Object> row = row(id);
            assertEquals("PENDING", row.get("status"));
            assertEquals(attempt, row.get("attempts"));
            assertEquals("HTTP 503 SERVICE_UNAVAILABLE", row.get("last_error"));
            OffsetDateTime next = nextAttempt(id);
            assertTrue(t.plus(expected[attempt - 1]).isEqual(next), "attempt " + attempt + ": " + next);
            t = next;
        }
    }

    @Test
    void retryViaTheRelay_leavesTheRowPendingAndNotDueUntilTheBackoffPasses() {
        UUID id = pendingEvent(now.minusSeconds(1));
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.retry("unreachable or timed out (ConnectException)"));

        assertEquals(new OfferOutcomeRelay.RunSummary(1, 0, 1, 0), relay.runOnce(now));
        assertEquals("PENDING", row(id).get("status"));
        assertTrue(nextAttempt(id).isAfter(now));

        assertEquals(0, relay.runOnce(now.plusSeconds(1)).claimed(), "not due again before the backoff");
        assertEquals(1, relay.runOnce(now.plusMinutes(5)).claimed());
    }

    @Test
    void retryingUpToMaxAttempts_marksTheRowFailed() {
        UUID id = pendingEvent(now.minusSeconds(1));
        jdbcTemplate.update("update offer_outbox set attempts = 27 where id = ?", id);

        store.claimDue(now);
        store.record(id, OutcomeDeliveryResult.retry("HTTP 503"), now);

        Map<String, Object> row = row(id);
        assertEquals("FAILED", row.get("status"));
        assertEquals(28, row.get("attempts"));
        assertEquals("gave up after 28 attempts; last: HTTP 503", row.get("last_error"));
    }

    // ============================================================== PERMANENT

    @Test
    void permanent_marksTheRowFailedWithASafeError_andItIsNotRetried() {
        UUID id = pendingEvent(now.minusSeconds(1));
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.permanent("HTTP 409 OUTCOME_CONFLICT"));

        assertEquals(new OfferOutcomeRelay.RunSummary(1, 0, 0, 1), relay.runOnce(now));

        Map<String, Object> row = row(id);
        assertEquals("FAILED", row.get("status"));
        assertEquals(1, row.get("attempts"));
        assertEquals("HTTP 409 OUTCOME_CONFLICT", row.get("last_error"));
        assertNull(row.get("delivered_at"));

        relay.runOnce(now.plusDays(2));
        verify(client, times(1)).deliver(any());
    }

    // ============================================================== SELECTION

    @Test
    void onlyDuePendingRowsAreDelivered() {
        UUID due = pendingEvent(now.minusSeconds(1));
        UUID future = pendingEvent(now.plusMinutes(10));
        UUID delivered = pendingEvent(now.minusMinutes(5));
        UUID failed = pendingEvent(now.minusMinutes(5));
        jdbcTemplate.update("update offer_outbox set status = 'DELIVERED', delivered_at = now() where id = ?", delivered);
        jdbcTemplate.update("update offer_outbox set status = 'FAILED' where id = ?", failed);
        List<UUID> seen = Collections.synchronizedList(new ArrayList<>());
        when(client.deliver(any())).thenAnswer(invocation -> {
            seen.add(((ClaimedOutboxEvent) invocation.getArgument(0)).id());
            return OutcomeDeliveryResult.delivered();
        });

        relay.runOnce(now);

        assertEquals(List.of(due), seen);
        assertEquals("PENDING", row(future).get("status"));
        assertEquals(0, row(future).get("attempts"));
    }

    @Test
    void twoConcurrentRelayWorkers_neverDeliverTheSameEventTwice() throws Exception {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            ids.add(pendingEvent(now.minusSeconds(10 - i)));
        }
        List<UUID> delivered = Collections.synchronizedList(new ArrayList<>());
        when(client.deliver(any())).thenAnswer(invocation -> {
            delivered.add(((ClaimedOutboxEvent) invocation.getArgument(0)).id());
            Thread.sleep(50); // keep both workers busy at the same time
            return OutcomeDeliveryResult.delivered();
        });

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<OfferOutcomeRelay.RunSummary>> runs = new ArrayList<>();
            for (int i = 0; i < 2; i++) {
                runs.add(pool.submit(() -> {
                    start.await();
                    return relay.runOnce(now);
                }));
            }
            start.countDown();
            int claimed = 0;
            for (Future<OfferOutcomeRelay.RunSummary> run : runs) {
                claimed += run.get(60, TimeUnit.SECONDS).claimed();
            }
            assertEquals(10, claimed);
        } finally {
            pool.shutdownNow();
        }

        assertEquals(10, delivered.size(), delivered::toString);
        assertEquals(Set.copyOf(ids), Set.copyOf(delivered), "each event exactly once");
        assertEquals(10, jdbcTemplate.queryForObject(
                "select count(*) from offer_outbox where status = 'DELIVERED' and attempts = 1", Integer.class));
    }

    // ================================================================ RESTART

    @Test
    void anEventClaimedByAWorkerThatDied_isDeliveredAfterTheClaimTimeout() {
        UUID id = pendingEvent(now.minusSeconds(1));
        // A worker claims it and then "dies" before recording anything.
        assertEquals(1, store.claimDue(now).size());
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.delivered());

        assertEquals(0, relay.runOnce(now.plusSeconds(30)).claimed(), "still claimed by the dead worker");
        assertEquals(1, relay.runOnce(now.plusMinutes(2).plusSeconds(1)).delivered());
        assertEquals("DELIVERED", row(id).get("status"));
    }

    @Test
    void aPendingRowFromBeforeARestart_isStillDeliverable() {
        // Rows are plain committed data: a fresh relay run (as after a restart) picks them up.
        UUID id = pendingEvent(now.minusHours(3));
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.delivered());

        assertEquals(1, relay.runOnce(now).delivered());
        assertEquals("DELIVERED", row(id).get("status"));
    }

    @Test
    void aRowAlreadyFinishedByAnotherWorker_isLeftAlone() {
        UUID id = pendingEvent(now.minusSeconds(1));
        store.claimDue(now);
        store.record(id, OutcomeDeliveryResult.delivered(), now);

        store.record(id, OutcomeDeliveryResult.permanent("HTTP 409 OUTCOME_CONFLICT"), now.plusSeconds(5));

        Map<String, Object> row = row(id);
        assertEquals("DELIVERED", row.get("status"));
        assertNull(row.get("last_error"));
        verify(client, never()).deliver(any());
    }

    // ============================================ RATE-CARD ORDERING (Batch 3)

    @Test
    void anAcceptanceNeverOvertakesItsRetryingSend_andFollowsOnceTheSendIsDelivered() {
        Offer offer = acceptedOffer();
        UUID sent = rateCardEvent(offer, "RateCardSent", now.minusSeconds(10));
        UUID accepted = rateCardEvent(offer, "RateCardAccepted", now.minusSeconds(5));
        List<String> deliveredInOrder = Collections.synchronizedList(new ArrayList<>());
        when(client.deliver(any())).thenAnswer(invocation -> {
            ClaimedOutboxEvent event = invocation.getArgument(0);
            deliveredInOrder.add(event.eventType());
            return event.id().equals(sent) && deliveredInOrder.size() == 1
                    ? OutcomeDeliveryResult.retry("HTTP 503 SERVICE_UNAVAILABLE")
                    : OutcomeDeliveryResult.delivered();
        });

        // Run 1: the send fails and backs off; the acceptance is held back, not sent.
        assertEquals(new OfferOutcomeRelay.RunSummary(1, 0, 1, 0), relay.runOnce(now));
        // Still inside the send's back-off: nothing of this application is due.
        assertEquals(new OfferOutcomeRelay.RunSummary(0, 0, 0, 0), relay.runOnce(now.plusSeconds(1)));
        assertEquals("PENDING", row(accepted).get("status"));
        assertEquals(0, row(accepted).get("attempts"));

        // After the back-off: the send goes, then the acceptance on the next run.
        assertEquals(1, relay.runOnce(now.plusMinutes(1)).delivered());
        assertEquals(1, relay.runOnce(now.plusMinutes(1)).delivered());
        assertEquals(List.of("RateCardSent", "RateCardSent", "RateCardAccepted"), deliveredInOrder);
        assertEquals("DELIVERED", row(accepted).get("status"));
    }

    @Test
    void invertedTimestamps_theSendIsStillDeliveredBeforeTheAcceptance() {
        Offer offer = acceptedOffer();
        // Written in this order, but a skewed clock stamped the acceptance an hour earlier.
        rateCardEvent(offer, "RateCardSent", now.minusSeconds(1));
        rateCardEvent(offer, "RateCardAccepted", now.minusHours(1));
        List<String> deliveredInOrder = Collections.synchronizedList(new ArrayList<>());
        when(client.deliver(any())).thenAnswer(invocation -> {
            deliveredInOrder.add(((ClaimedOutboxEvent) invocation.getArgument(0)).eventType());
            return OutcomeDeliveryResult.delivered();
        });

        assertEquals(1, relay.runOnce(now).delivered(), "the acceptance waits for its send");
        assertEquals(1, relay.runOnce(now).delivered());
        assertEquals(List.of("RateCardSent", "RateCardAccepted"), deliveredInOrder);
    }

    @Test
    void theRateCardSwitchIsOnByDefault() {
        assertTrue(properties.rateCardEventsEnabled());
    }

    @Test
    void anOrderingConflict_isRetried_andTheRowStaysPending() {
        UUID accepted = rateCardEvent(acceptedOffer(), "RateCardAccepted", now.minusSeconds(5));
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.retry("HTTP 409 RATE_CARD_NOT_SENT"));

        assertEquals(new OfferOutcomeRelay.RunSummary(1, 0, 1, 0), relay.runOnce(now));

        Map<String, Object> row = row(accepted);
        assertEquals("PENDING", row.get("status"));
        assertEquals(1, row.get("attempts"));
        assertEquals("HTTP 409 RATE_CARD_NOT_SENT", row.get("last_error"));
    }

    private Offer acceptedOffer() {
        Offer offer = new Offer(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 20, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FREELANCER, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(now.plusDays(7));
        return offerRepository.save(offer);
    }

    /** A rate-card row under {@code offer} (so of its application), created and due at {@code at}. */
    private UUID rateCardEvent(Offer offer, String eventType, OffsetDateTime at) {
        UUID id = UUID.randomUUID();
        UUID rateCardId = com.handigital.talenthiring.offerservice.testsupport.RateCardTestData
                .cardForOffer(jdbcTemplate, offer.getId());
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at,
                                          rate_card_id, card_version)
                values (?, ?, ?, ?, ?, 1, '{}'::jsonb, 'PENDING', 0, ?, ?, ?, 1)""",
                id, TENANT, offer.getId(), offer.getApplicationId(), eventType, at, at, rateCardId);
        return id;
    }

    // ================================================================ HELPERS

    /** An outbox row exactly as PublicOfferService writes it, due at {@code nextAttemptAt}. */
    private UUID pendingEvent(OffsetDateTime nextAttemptAt) {
        Offer offer = new Offer(TENANT, UUID.randomUUID(), 501, UUID.randomUUID(), 20, "hr.user",
                "Asha Candidate", "Backend Engineer", EmploymentType.FULL_TIME, new BigDecimal("2400000.00"), "INR");
        offer.setExpiresAt(now.plusDays(7));
        offer = offerRepository.save(offer);
        UUID id = UUID.randomUUID();
        String payload = """
                {"eventId":"%s","eventType":"OfferAccepted","eventVersion":1,"offerId":"%s","applicationId":"%s",
                 "candidateId":501,"jobId":"%s","outcome":"ACCEPTED","reason":null,"actorType":"CANDIDATE",
                 "occurredAt":"%s"}""".formatted(id, offer.getId(), offer.getApplicationId(), offer.getJobId(), now);
        jdbcTemplate.update("""
                insert into offer_outbox (id, tenant_id, offer_id, application_id, event_type, event_version,
                                          payload, status, attempts, next_attempt_at, created_at)
                values (?, ?, ?, ?, 'OfferAccepted', 1, ?::jsonb, 'PENDING', 0, ?, ?)""",
                id, TENANT, offer.getId(), offer.getApplicationId(), payload, nextAttemptAt, nextAttemptAt);
        return id;
    }

    private Map<String, Object> row(UUID id) {
        return jdbcTemplate.queryForMap("select * from offer_outbox where id = ?", id);
    }

    private OffsetDateTime nextAttempt(UUID id) {
        return jdbcTemplate.queryForObject("select next_attempt_at from offer_outbox where id = ?", OffsetDateTime.class, id);
    }
}
