package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.interviewservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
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
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

/**
 * An event that keeps taking its worker down is stopped, and cannot delay or fail its
 * neighbours. Real PostgreSQL. A worker dying is simulated by an Error, which the
 * relay's per-event handling deliberately does not catch, so the row is left exactly
 * as a dead JVM would leave it: claimed, with no result.
 */
@SpringBootTest
class InterviewOutboxCrashControlIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final int LIMIT = 5;

    private static final class WorkerDied extends Error {
    }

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

    @Test
    void repeatedCrashes_reachFailedAtTheLimit_andNotBefore() {
        assertEquals(LIMIT, properties.maxAbandonedClaims());
        UUID eventId = enqueue();

        // Claim 1 is fresh; claims 2 to 5 each find the one before abandoned.
        for (int claim = 0; claim < LIMIT; claim++) {
            assertThat(store.claimDue(lease(claim))).extracting(ClaimedOutboxEvent::id).containsExactly(eventId);
            assertEquals("PENDING", row(eventId).get("status"));
            assertEquals(claim, row(eventId).get("abandoned_claims"));
        }

        assertThat(store.claimDue(lease(LIMIT))).isEmpty();

        Map<String, Object> stopped = row(eventId);
        assertEquals("FAILED", stopped.get("status"));
        assertEquals(LIMIT, stopped.get("abandoned_claims"));
        assertEquals(0, stopped.get("attempts"), "a crash is not a delivery attempt");
        assertNull(stopped.get("claimed_at"));
        assertEquals("abandoned by 5 workers in a row; not sent again", stopped.get("last_error"));
    }

    @Test
    void aStoppedEvent_isNeverSentAgain() {
        UUID eventId = enqueue();
        when(client.deliver(any())).thenThrow(new WorkerDied());
        for (int claim = 0; claim < LIMIT; claim++) {
            OffsetDateTime at = lease(claim);
            assertThrows(WorkerDied.class, () -> relay.runOnce(at));
        }

        assertEquals(0, relay.runOnce(lease(LIMIT)).claimed());
        assertEquals(0, relay.runOnce(lease(LIMIT + 50)).claimed());

        Mockito.verify(client, Mockito.times(LIMIT)).deliver(any());
        assertEquals("FAILED", row(eventId).get("status"));
    }

    @Test
    void aRecordedResult_resetsTheCount() {
        UUID eventId = enqueue();
        store.claimDue(now);
        ClaimedOutboxEvent reclaimed = store.claimDue(lease(1)).get(0);
        assertEquals(1, row(eventId).get("abandoned_claims"));

        store.record(reclaimed, OutcomeDeliveryResult.retry("HTTP 503"), lease(1));

        Map<String, Object> row = row(eventId);
        assertEquals(0, row.get("abandoned_claims"));
        assertNull(row.get("claimed_at"));
        assertEquals(1, row.get("attempts"));
    }

    @Test
    void aStaleWorkersIgnoredResult_doesNotResetTheCount() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        store.claimDue(lease(1));

        store.record(stale, OutcomeDeliveryResult.retry("HTTP 503"), lease(1));

        assertEquals(1, row(eventId).get("abandoned_claims"));
    }

    @Test
    void aSuspect_isClaimedAlone_aheadOfTheBatch() {
        UUID suspect = enqueue();
        store.claimDue(now);
        List<UUID> healthy = List.of(enqueue(), enqueue(), enqueue());
        jdbc.update("update interview_outbox set next_attempt_at = ? where id = ?", now, suspect);

        assertThat(store.claimDue(now)).extracting(ClaimedOutboxEvent::id).containsExactly(suspect);
        assertThat(store.claimDue(now)).extracting(ClaimedOutboxEvent::id).containsExactlyInAnyOrderElementsOf(healthy);
    }

    @Test
    void aPoisonRow_cannotDelayOrFailItsNeighbours() {
        UUID poison = enqueueAt(now.minusSeconds(1)); // The oldest, so the worker reaches it first.
        List<UUID> neighbours = List.of(enqueue(), enqueue(), enqueue());
        when(client.deliver(any())).thenAnswer(call -> {
            ClaimedOutboxEvent event = call.getArgument(0);
            if (event.id().equals(poison)) {
                throw new WorkerDied();
            }
            return OutcomeDeliveryResult.confirmed(event.id(), event.applicationId());
        });

        // The first run takes the whole batch down, and the neighbours are left claimed with it.
        assertThrows(WorkerDied.class, () -> relay.runOnce(now));
        neighbours.forEach(id -> assertEquals("PENDING", row(id).get("status")));

        // One lease later the poison row is reclaimed alone, kills the worker again and is
        // leased once more. The next runs reach each neighbour on its own.
        OffsetDateTime afterLease = lease(1);
        assertThrows(WorkerDied.class, () -> relay.runOnce(afterLease));
        for (int run = 0; run < neighbours.size(); run++) {
            assertEquals(1, relay.runOnce(afterLease).delivered());
        }
        neighbours.forEach(id -> {
            Map<String, Object> row = row(id);
            assertEquals("DELIVERED", row.get("status"));
            assertEquals(0, row.get("abandoned_claims"));
            assertEquals(1, row.get("attempts"));
        });

        // The poison row alone carries the blame, up to the limit.
        for (int claim = 2; claim < LIMIT; claim++) {
            OffsetDateTime at = lease(claim);
            assertThrows(WorkerDied.class, () -> relay.runOnce(at));
        }
        assertEquals(0, relay.runOnce(lease(LIMIT)).claimed());
        assertEquals("FAILED", row(poison).get("status"));
        assertEquals(LIMIT, row(poison).get("abandoned_claims"));
    }

    @Test
    void aSigningFailure_affectsOneEventOnly() {
        UUID broken = enqueue();
        List<UUID> others = List.of(enqueue(), enqueue());
        when(client.deliver(any())).thenAnswer(call -> {
            ClaimedOutboxEvent event = call.getArgument(0);
            if (event.id().equals(broken)) {
                throw new IllegalStateException("no signing key");
            }
            return OutcomeDeliveryResult.confirmed(event.id(), event.applicationId());
        });

        InterviewPanelOutcomeRelay.RunSummary run = relay.runOnce(now);

        assertEquals(3, run.claimed());
        assertEquals(2, run.delivered());
        assertEquals(1, run.retrying());
        others.forEach(id -> assertEquals("DELIVERED", row(id).get("status")));
        Map<String, Object> row = row(broken);
        assertEquals("PENDING", row.get("status"));
        assertEquals(1, row.get("attempts"));
        assertEquals(0, row.get("abandoned_claims"));
        assertEquals("delivery error (IllegalStateException)", row.get("last_error"));
    }

    @Test
    void aResultThatCannotBeRecorded_doesNotStopTheBatch() {
        ClaimedOutboxEvent first = new ClaimedOutboxEvent(UUID.randomUUID(), "t", UUID.randomUUID(), UUID.randomUUID(),
                "InterviewPanelCompleted", "{}", 0, now);
        ClaimedOutboxEvent second = new ClaimedOutboxEvent(UUID.randomUUID(), "t", UUID.randomUUID(), UUID.randomUUID(),
                "InterviewPanelCompleted", "{}", 0, now);
        InterviewOutboxStore brokenStore = Mockito.mock(InterviewOutboxStore.class);
        ApplicationPanelOutcomeClient anyClient = Mockito.mock(ApplicationPanelOutcomeClient.class);
        ServiceTokenIssuer issuer = Mockito.mock(ServiceTokenIssuer.class);
        when(issuer.canSign()).thenReturn(true);
        when(brokenStore.claimDue(any())).thenReturn(List.of(first, second));
        when(anyClient.deliver(any())).thenReturn(OutcomeDeliveryResult.retry("HTTP 503"));
        when(brokenStore.record(Mockito.eq(first), any(), any())).thenThrow(new IllegalStateException("database down"));
        when(brokenStore.record(Mockito.eq(second), any(), any()))
                .thenReturn(new InterviewOutboxStore.Recorded(com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus.PENDING, true));

        InterviewPanelOutcomeRelay.RunSummary run = new InterviewPanelOutcomeRelay(brokenStore, anyClient, issuer, properties,
                Duration.ofSeconds(2), Duration.ofSeconds(5)).runOnce(now);

        assertEquals(1, run.ignored());
        assertEquals(1, run.retrying());
    }

    @Test
    void concurrentWorkers_neverClaimTheSameSuspect() throws Exception {
        List<UUID> suspects = new ArrayList<>();
        for (int i = 0; i < 12; i++) {
            suspects.add(enqueue());
        }
        for (int claimed = 0; claimed < suspects.size(); claimed += properties.batchSize()) {
            store.claimDue(now);
        }
        OffsetDateTime afterLease = lease(1);
        CountDownLatch start = new CountDownLatch(1);
        ConcurrentLinkedQueue<UUID> reclaimed = new ConcurrentLinkedQueue<>();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> running = new ArrayList<>();
        for (int w = 0; w < 8; w++) {
            running.add(pool.submit(() -> {
                start.await();
                List<ClaimedOutboxEvent> claimed;
                do {
                    claimed = store.claimDue(afterLease);
                    assertThat(claimed.size()).isLessThanOrEqualTo(1);
                    claimed.forEach(event -> reclaimed.add(event.id()));
                } while (!claimed.isEmpty());
                return null;
            }));
        }
        start.countDown();
        for (Future<?> worker : running) {
            worker.get(60, TimeUnit.SECONDS);
        }
        pool.shutdown();

        assertThat(reclaimed).containsExactlyInAnyOrderElementsOf(suspects);
        assertEquals(suspects.size(), jdbc.queryForObject(
                "select count(*) from interview_outbox where abandoned_claims = 1", Integer.class));
    }

    @Test
    void aManualRetry_resetsBothCounters_andKeepsTheEvent() {
        UUID eventId = enqueue();
        UUID interviewId = jdbc.queryForObject("select interview_id from interview_outbox where id = ?", UUID.class, eventId);
        String payload = payload(eventId);
        for (int claim = 0; claim <= LIMIT; claim++) {
            store.claimDue(lease(claim));
        }
        assertEquals("FAILED", row(eventId).get("status"));

        store.requeueOrCreate("tenant-crash", interviewId, lease(LIMIT));

        Map<String, Object> row = row(eventId);
        assertEquals("PENDING", row.get("status"));
        assertEquals(0, row.get("abandoned_claims"));
        assertEquals(0, row.get("attempts"));
        assertNull(row.get("claimed_at"));
        assertEquals(payload, payload(eventId));
        assertThat(store.claimDue(lease(LIMIT))).extracting(ClaimedOutboxEvent::id).containsExactly(eventId);
    }

    @Test
    void theLimit_defaultsTo5_andMustBeAtLeast1() {
        assertEquals(5, new OutboxRelayProperties(false, Duration.ofSeconds(5), Duration.ZERO, 10, LEASE, 28,
                List.of(Duration.ofSeconds(5)), null).maxAbandonedClaims());
        assertThrows(IllegalStateException.class, () -> new OutboxRelayProperties(false, Duration.ofSeconds(5),
                Duration.ZERO, 10, LEASE, 28, List.of(Duration.ofSeconds(5)), 0));
    }

    // ----------------------------------------------------------------- helpers

    private OffsetDateTime lease(int leases) {
        return now.plus(LEASE.multipliedBy(leases));
    }

    private UUID enqueue() {
        return enqueueAt(now);
    }

    private UUID enqueueAt(OffsetDateTime at) {
        Interview interview = interviewRepository.save(new Interview("tenant-crash", UUID.randomUUID(), 501,
                UUID.randomUUID(), 9, "Subject", "L1 Interview", InterviewMode.ONLINE, now, now.plusHours(1)));
        transaction.executeWithoutResult(status -> store.closePanelAndEnqueue(interview, "l1.feedback", at));
        return jdbc.queryForObject("select id from interview_outbox where interview_id = ?", UUID.class, interview.getId());
    }

    private Map<String, Object> row(UUID eventId) {
        return jdbc.queryForMap(
                "select status, attempts, abandoned_claims, claimed_at, last_error from interview_outbox where id = ?", eventId);
    }

    private String payload(UUID eventId) {
        return jdbc.queryForObject("select payload::text from interview_outbox where id = ?", String.class, eventId);
    }
}
