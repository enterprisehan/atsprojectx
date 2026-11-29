package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.interviewservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * How the claim lease is persisted and recovered, on real PostgreSQL with real
 * concurrent transactions: next_attempt_at is the deadline, claimed_at the fencing
 * token. Only the HTTP call is mocked, at the client boundary.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class InterviewOutboxLeaseIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(2);

    @DynamicPropertySource
    static void signingKey(DynamicPropertyRegistry registry) {
        registry.add("interview-service.jwt.private-key", OutboxTestKeys::privatePem);
    }

    @Autowired
    private InterviewOutboxStore store;

    @Autowired
    private InterviewPanelOutcomeRelay relay;

    @Autowired
    private InterviewRepository interviewRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private OutboxRelayProperties properties;

    @MockitoBean
    private ApplicationPanelOutcomeClient client;

    private final OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.MICROS);

    @BeforeEach
    void clean() {
        jdbc.execute("delete from interview_outbox");
        jdbc.execute("delete from interview_feedback");
        jdbc.execute("delete from interview_attendees");
        jdbc.execute("delete from interviews");
        reset(client);
    }

    // --------------------------------------------------------- persistence

    @Test
    void claimCommitsTheLease_beforeDelivery() {
        UUID eventId = enqueue();
        AtomicReference<Map<String, Object>> seenDuringDelivery = new AtomicReference<>();
        when(client.deliver(any())).thenAnswer(call -> {
            // jdbc is another connection: this only sees what has committed.
            seenDuringDelivery.set(row(eventId));
            return confirmed(eventId);
        });

        relay.runOnce(now);

        Map<String, Object> during = seenDuringDelivery.get();
        assertEquals("PENDING", during.get("status"));
        assertNotNull(during.get("claimed_at"));
        assertEquals(0, during.get("attempts"));
        assertThat(((java.sql.Timestamp) during.get("next_attempt_at")).toInstant()).isEqualTo(now.plus(LEASE).toInstant());
        assertEquals("DELIVERED", row(eventId).get("status"));
    }

    @Test
    void aLeasedRow_isNotDue_toAnotherWorker_untilItsDeadline() {
        UUID eventId = enqueue();

        assertThat(store.claimDue(now)).extracting(ClaimedOutboxEvent::id).containsExactly(eventId);
        assertThat(store.claimDue(now)).isEmpty();
        assertThat(store.claimDue(now.plus(LEASE).minusNanos(1000))).isEmpty();
        assertThat(store.claimDue(now.plus(LEASE))).extracting(ClaimedOutboxEvent::id).containsExactly(eventId);
    }

    // ------------------------------------------------------------- recovery

    @Test
    void workerDiesAfterClaim_rowIsDeliveredAfterTheDeadline_andNotBefore() {
        UUID eventId = enqueue();
        store.claimDue(now); // This worker dies here: nothing else happens to the row.
        assertEquals("PENDING", row(eventId).get("status"));
        when(client.deliver(any())).thenReturn(confirmed(eventId));

        assertEquals(0, relay.runOnce(now.plus(LEASE).minusSeconds(1)).claimed());
        verify(client, never()).deliver(any());

        InterviewPanelOutcomeRelay.RunSummary afterDeadline = relay.runOnce(now.plus(LEASE));
        assertEquals(1, afterDeadline.claimed());
        assertEquals(1, afterDeadline.delivered());
        verify(client, times(1)).deliver(any());
        assertEquals("DELIVERED", row(eventId).get("status"));
    }

    @Test
    void aCrash_doesNotCountAsAnAttempt() {
        UUID eventId = enqueue();
        for (int crash = 0; crash < 3; crash++) {
            assertEquals(0, store.claimDue(now.plus(LEASE.multipliedBy(crash))).get(0).attempts());
        }
        assertEquals(0, row(eventId).get("attempts"));
    }

    @Test
    void reclaimingAnAbandonedClaim_logsAWarning(CapturedOutput output) {
        UUID eventId = enqueue();
        store.claimDue(now);
        assertFalse(output.getOut().contains("Reclaiming panel outcome"));

        store.claimDue(now.plus(LEASE));

        assertThat(output.getOut()).contains("Reclaiming panel outcome abandoned by an earlier worker: eventId=" + eventId);
    }

    @Test
    void aPendingRowFromBeforeARestart_isStillDeliverable() {
        UUID eventId = enqueue();
        when(client.deliver(any())).thenReturn(confirmed(eventId));

        assertEquals(1, relay.runOnce(now.plusHours(6)).delivered());
    }

    // ---------------------------------------------------------- concurrency

    @Test
    void concurrentRelayWorkers_neverClaimTheSameRow() throws Exception {
        int rows = properties.batchSize() * 4;
        List<UUID> expected = new ArrayList<>();
        for (int i = 0; i < rows; i++) {
            expected.add(enqueue());
        }
        int workers = 8;
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<UUID> claimed = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        List<Future<?>> running = new ArrayList<>();
        for (int w = 0; w < workers; w++) {
            running.add(pool.submit(() -> {
                start.await();
                List<ClaimedOutboxEvent> batch;
                do {
                    batch = store.claimDue(now);
                    batch.forEach(event -> claimed.add(event.id()));
                } while (!batch.isEmpty());
                return null;
            }));
        }
        start.countDown();
        for (Future<?> worker : running) {
            worker.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(claimed).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void aRowLockedByAnotherWorker_isSkippedNotWaitedFor() throws Exception {
        UUID locked = enqueue();
        UUID free = enqueue();
        CountDownLatch holding = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService pool = Executors.newSingleThreadExecutor();
        Future<?> holder = pool.submit(() -> transaction.executeWithoutResult(status -> {
            jdbc.queryForList("select id from interview_outbox where id = ? for update", locked);
            holding.countDown();
            try {
                release.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }));
        assertTrue(holding.await(30, TimeUnit.SECONDS));

        assertThat(store.claimDue(now)).extracting(ClaimedOutboxEvent::id).containsExactly(free);

        release.countDown();
        holder.get(30, TimeUnit.SECONDS);
        pool.shutdown();
    }

    // -------------------------------------------- fencing and event identity

    @Test
    void staleWorkerRetry_cannotOverwriteALaterClaim() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        Map<String, Object> before = row(eventId);

        InterviewOutboxStore.Recorded recorded =
                store.record(stale, OutcomeDeliveryResult.retry("HTTP 503"), now.plus(LEASE));

        assertFalse(recorded.stored());
        assertEquals(before, row(eventId));

        assertTrue(store.record(current, confirmed(eventId), now.plus(LEASE)).stored());
        assertEquals("DELIVERED", row(eventId).get("status"));
    }

    @Test
    void staleWorkerFailure_cannotMarkFailed_afterALaterClaim() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        store.claimDue(now.plus(LEASE));

        assertFalse(store.record(stale, OutcomeDeliveryResult.permanent("HTTP 400"), now.plus(LEASE)).stored());

        assertEquals("PENDING", row(eventId).get("status"));
        assertNull(row(eventId).get("last_error"));
    }

    @Test
    void staleWorkerDelivered_recordsDelivered_onlyWithConfirmationOfThisExactEvent() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);

        assertTrue(store.record(stale, confirmed(eventId), now.plus(LEASE)).stored());

        assertEquals("DELIVERED", row(eventId).get("status"));
        assertNull(row(eventId).get("claimed_at"));
        // The later worker's own answer finds the row already finished.
        InterviewOutboxStore.Recorded later = store.record(current, OutcomeDeliveryResult.retry("HTTP 503"), now.plus(LEASE));
        assertFalse(later.stored());
        assertEquals(InterviewOutboxStatus.DELIVERED, later.status());
    }

    @Test
    void staleWorker_withConfirmationOfAnotherEvent_recordsNothing() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        store.claimDue(now.plus(LEASE));
        Map<String, Object> before = row(eventId);

        assertFalse(store.record(stale, OutcomeDeliveryResult.confirmed(UUID.randomUUID(), applicationOf(eventId)), now.plus(LEASE)).stored());
        assertFalse(store.record(stale, OutcomeDeliveryResult.confirmed(eventId, UUID.randomUUID()), now.plus(LEASE)).stored());
        assertFalse(store.record(stale, new OutcomeDeliveryResult(OutcomeDeliveryResult.Kind.CONFIRMED, null, null, null),
                now.plus(LEASE)).stored());

        assertEquals(before, row(eventId));
    }

    @Test
    void staleWorker_whoseEventWasNotTheOneApplied_recordsNothing_andTheLaterClaimDecides() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        Map<String, Object> before = row(eventId);

        assertFalse(store.record(stale, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE)).stored());
        assertEquals(before, row(eventId));

        assertTrue(store.record(current, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE)).stored());
        Map<String, Object> after = row(eventId);
        assertEquals("ALREADY_SATISFIED", after.get("status"));
        assertNull(after.get("last_error"));
    }

    @Test
    void currentWorker_withConfirmationOfAnotherEvent_isRetried_neverDelivered() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent current = store.claimDue(now).get(0);

        assertTrue(store.record(current, OutcomeDeliveryResult.confirmed(UUID.randomUUID(), applicationOf(eventId)), now).stored());

        Map<String, Object> after = row(eventId);
        assertEquals("PENDING", after.get("status"));
        assertEquals(1, after.get("attempts"));
        assertEquals("confirmation names another event or application", after.get("last_error"));
    }

    @Test
    void workerFromBeforeAManualRetry_cannotOverwriteTheRequeuedRow() {
        UUID eventId = enqueue();
        Interview interview = interviewOf(eventId);
        ClaimedOutboxEvent before = store.claimDue(now).get(0);
        assertTrue(store.record(before, OutcomeDeliveryResult.permanent("HTTP 400"), now).stored());
        store.requeueOrCreate(interview.getTenantId(), interview.getId(), now);

        assertFalse(store.record(before, OutcomeDeliveryResult.retry("HTTP 503"), now).stored());

        assertEquals("PENDING", row(eventId).get("status"));
        assertEquals(0, row(eventId).get("attempts"));
    }

    @Test
    void aRowAlreadyDelivered_isLeftAlone() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);
        assertTrue(store.record(claim, confirmed(eventId), now).stored());
        Map<String, Object> delivered = row(eventId);

        for (OutcomeDeliveryResult result : List.of(OutcomeDeliveryResult.retry("x"),
                OutcomeDeliveryResult.permanent("x"), confirmed(eventId))) {
            assertFalse(store.record(claim, result, now.plusMinutes(1)).stored());
        }
        assertEquals(delivered, row(eventId));
    }

    @Test
    void theFencingToken_survivesTheDatabaseRoundTrip_fromANanosecondClock() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now.plusSeconds(1).withNano(123456789)).get(0);

        assertTrue(store.record(claim, OutcomeDeliveryResult.retry("HTTP 503"), now).stored());
        assertEquals(1, row(eventId).get("attempts"));
    }

    // --------------------------------------------------------- retry schedule

    @Test
    void backoffAndLeaseAreTheSameColumn_aBackingOffRowIsNotDue_andHasNoClaim() {
        UUID eventId = enqueue();
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.retry("HTTP 503"));

        assertEquals(1, relay.runOnce(now).retrying());

        Map<String, Object> afterRetry = row(eventId);
        assertNull(afterRetry.get("claimed_at"));
        assertEquals(1, afterRetry.get("attempts"));
        assertThat(store.claimDue(OffsetDateTime.now(ZoneOffset.UTC))).isEmpty();
    }

    @Test
    void retryingUpToMaxAttempts_marksTheRowFailed() {
        UUID eventId = enqueue();
        jdbc.update("update interview_outbox set attempts = ? where id = ?", properties.maxAttempts() - 1, eventId);
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);

        assertEquals(InterviewOutboxStatus.FAILED,
                store.record(claim, OutcomeDeliveryResult.retry("HTTP 503"), now).status());

        assertThat((String) row(eventId).get("last_error")).startsWith("gave up after " + properties.maxAttempts());
    }

    // ---------------------------------------------------------- startup check

    @Test
    void claimTimeoutShorterThanTheBatch_failsAtStartup() {
        OutboxRelayProperties tooShort = new OutboxRelayProperties(false, Duration.ofSeconds(5), Duration.ZERO, 10,
                Duration.ofSeconds(70), 28, List.of(Duration.ofSeconds(5)), 5);

        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> new InterviewPanelOutcomeRelay(
                store, client, Mockito.mock(ServiceTokenIssuer.class), tooShort, Duration.ofSeconds(2), Duration.ofSeconds(5)));

        assertThat(refused.getMessage()).contains("claim-timeout").contains("batch-size");
    }

    @Test
    void theShippedDefaults_passTheStartupCheck() {
        assertEquals(Duration.ofMinutes(2), properties.claimTimeout());
        assertEquals(10, properties.batchSize());
        properties.requireLeaseCoversBatch(Duration.ofSeconds(2), Duration.ofSeconds(5));
    }

    // ----------------------------------------------------------------- helpers

    private UUID enqueue() {
        Interview interview = interviewRepository.save(new Interview("tenant-lease", UUID.randomUUID(), 501,
                UUID.randomUUID(), 9, "Subject", "L1 Interview", InterviewMode.ONLINE, now, now.plusHours(1)));
        Boolean written = transaction.execute(status -> store.closePanelAndEnqueue(interview, "l1.feedback", now));
        assertEquals(Boolean.TRUE, written);
        return jdbc.queryForObject("select id from interview_outbox where interview_id = ?", UUID.class, interview.getId());
    }

    private OutcomeDeliveryResult confirmed(UUID eventId) {
        return OutcomeDeliveryResult.confirmed(eventId, applicationOf(eventId));
    }

    private UUID applicationOf(UUID eventId) {
        return jdbc.queryForObject("select application_id from interview_outbox where id = ?", UUID.class, eventId);
    }

    private Interview interviewOf(UUID eventId) {
        UUID interviewId = jdbc.queryForObject("select interview_id from interview_outbox where id = ?", UUID.class, eventId);
        return interviewRepository.findByIdAndTenantId(interviewId, "tenant-lease").orElseThrow();
    }

    private Map<String, Object> row(UUID eventId) {
        return jdbc.queryForMap("select status, attempts, next_attempt_at, claimed_at, last_error from interview_outbox where id = ?",
                eventId);
    }
}
