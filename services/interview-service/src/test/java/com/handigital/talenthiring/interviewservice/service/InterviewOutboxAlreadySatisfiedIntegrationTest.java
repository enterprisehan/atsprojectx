package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus;
import com.handigital.talenthiring.interviewservice.exception.PanelOutcomeConflictException;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import com.handigital.talenthiring.interviewservice.testsupport.OutboxTestKeys;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * DELIVERED means this exact event ID was applied. ALREADY_SATISFIED means the
 * application got there another way, and is final. Real PostgreSQL and real
 * concurrent transactions; only the HTTP call is mocked, at the client boundary.
 */
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class InterviewOutboxAlreadySatisfiedIntegrationTest {

    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final String TENANT = "tenant-satisfied";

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

    // ------------------------------------------------------------ what each means

    @Test
    void satisfiedOtherwise_byCurrentWorker_isAlreadySatisfied_notDelivered() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);

        InterviewOutboxStore.Recorded recorded = store.record(claim, OutcomeDeliveryResult.satisfiedOtherwise(), now);

        assertTrue(recorded.stored());
        assertEquals(InterviewOutboxStatus.ALREADY_SATISFIED, recorded.status());
        Map<String, Object> row = row(eventId);
        assertEquals("ALREADY_SATISFIED", row.get("status"));
        assertNotNull(row.get("satisfied_at"));
        assertNull(row.get("delivered_at"));
        assertNull(row.get("claimed_at"));
        assertNull(row.get("last_error"));
        assertEquals(1, row.get("attempts"));
    }

    @Test
    void exactConfirmation_isDelivered_notAlreadySatisfied() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);

        store.record(claim, confirmed(eventId), now);

        Map<String, Object> row = row(eventId);
        assertEquals("DELIVERED", row.get("status"));
        assertNotNull(row.get("delivered_at"));
        assertNull(row.get("satisfied_at"));
    }

    @Test
    void alreadySatisfied_isNeverClaimedAgain_orSentAgain() {
        UUID eventId = enqueue();
        when(client.deliver(any())).thenReturn(OutcomeDeliveryResult.satisfiedOtherwise());
        assertEquals(1, relay.runOnce(now).satisfied());
        reset(client);

        for (int later = 1; later <= 3; later++) {
            assertEquals(0, relay.runOnce(now.plusDays(later)).claimed());
        }

        verify(client, never()).deliver(any());
        assertEquals("ALREADY_SATISFIED", row(eventId).get("status"));
        assertEquals(1, row(eventId).get("attempts"));
    }

    // --------------------------------------------------------------- stale workers

    @Test
    void staleWorkerSatisfied_recordsNothing_andTheLaterClaimDecides() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        Map<String, Object> before = row(eventId);

        assertFalse(store.record(stale, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE)).stored());
        assertEquals(before, row(eventId));

        store.record(current, confirmed(eventId), now.plus(LEASE));
        assertEquals("DELIVERED", row(eventId).get("status"));
        assertNull(row(eventId).get("satisfied_at"));
    }

    @Test
    void staleWorkerSatisfied_cannotDowngradeDelivered() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        store.record(current, confirmed(eventId), now.plus(LEASE));
        Map<String, Object> delivered = row(eventId);

        assertFalse(store.record(stale, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE)).stored());

        assertEquals(delivered, row(eventId));
    }

    @Test
    void staleExactConfirmation_upgradesAlreadySatisfiedToDelivered_andIsLogged(CapturedOutput output) {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        store.record(current, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE));
        Object satisfiedAt = row(eventId).get("satisfied_at");

        InterviewOutboxStore.Recorded recorded = store.record(stale, confirmed(eventId), now.plus(LEASE));

        assertTrue(recorded.stored());
        assertEquals(InterviewOutboxStatus.DELIVERED, recorded.status());
        Map<String, Object> row = row(eventId);
        assertEquals("DELIVERED", row.get("status"));
        assertNotNull(row.get("delivered_at"));
        assertEquals(satisfiedAt, row.get("satisfied_at"), "kept as the record of what came first");
        assertThat(output.getOut()).contains("Late confirmation upgrades panel outcome to DELIVERED: eventId=" + eventId);
    }

    @Test
    void staleConfirmationOfAnotherEventOrApplication_leavesAlreadySatisfied() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent stale = store.claimDue(now).get(0);
        ClaimedOutboxEvent current = store.claimDue(now.plus(LEASE)).get(0);
        store.record(current, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE));
        Map<String, Object> satisfied = row(eventId);

        for (OutcomeDeliveryResult wrong : List.of(
                OutcomeDeliveryResult.confirmed(UUID.randomUUID(), applicationOf(eventId)),
                OutcomeDeliveryResult.confirmed(eventId, UUID.randomUUID()),
                new OutcomeDeliveryResult(OutcomeDeliveryResult.Kind.CONFIRMED, null, eventId, null),
                new OutcomeDeliveryResult(OutcomeDeliveryResult.Kind.CONFIRMED, null, null, applicationOf(eventId)))) {
            assertFalse(store.record(stale, wrong, now.plus(LEASE)).stored());
        }

        assertEquals(satisfied, row(eventId));
    }

    @Test
    void retryOrFailure_afterAlreadySatisfied_isLeftAlone() {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);
        store.record(claim, OutcomeDeliveryResult.satisfiedOtherwise(), now);
        Map<String, Object> satisfied = row(eventId);

        for (OutcomeDeliveryResult result : List.of(OutcomeDeliveryResult.retry("HTTP 503"),
                OutcomeDeliveryResult.permanent("HTTP 400"), OutcomeDeliveryResult.satisfiedOtherwise())) {
            assertFalse(store.record(claim, result, now.plusMinutes(1)).stored());
        }

        assertEquals(satisfied, row(eventId));
    }

    // ----------------------------------------------------------------- concurrency

    @Test
    void concurrentSatisfiedResults_storeOnce_andCountOneAttempt() throws Exception {
        UUID eventId = enqueue();
        ClaimedOutboxEvent claim = store.claimDue(now).get(0);
        List<Callable<InterviewOutboxStore.Recorded>> results = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            results.add(() -> store.record(claim, OutcomeDeliveryResult.satisfiedOtherwise(), now));
        }

        long stored = runTogether(results).stream().filter(InterviewOutboxStore.Recorded::stored).count();

        assertEquals(1, stored);
        assertEquals(1, row(eventId).get("attempts"));
        assertEquals("ALREADY_SATISFIED", row(eventId).get("status"));
    }

    @Test
    void concurrentSatisfiedAndConfirmed_alwaysEndDelivered() throws Exception {
        for (int round = 0; round < 12; round++) {
            UUID eventId = enqueue();
            ClaimedOutboxEvent stale = claimOnly(eventId, now);
            ClaimedOutboxEvent current = claimOnly(eventId, now.plus(LEASE));
            OutcomeDeliveryResult exact = confirmed(eventId);

            runTogether(List.of(
                    () -> store.record(current, OutcomeDeliveryResult.satisfiedOtherwise(), now.plus(LEASE)),
                    () -> store.record(stale, exact, now.plus(LEASE))));

            Map<String, Object> row = row(eventId);
            assertEquals("DELIVERED", row.get("status"), "whichever arrived first");
            assertNotNull(row.get("delivered_at"));
            jdbc.update("delete from interview_outbox where id = ?", eventId);
        }
    }

    @Test
    void concurrentRelayWorkers_deliverOnce_andEndAlreadySatisfied() throws Exception {
        List<UUID> expected = new ArrayList<>();
        for (int i = 0; i < 24; i++) {
            expected.add(enqueue());
        }
        ConcurrentLinkedQueue<UUID> sent = new ConcurrentLinkedQueue<>();
        when(client.deliver(any())).thenAnswer(call -> {
            sent.add(call.<ClaimedOutboxEvent>getArgument(0).id());
            return OutcomeDeliveryResult.satisfiedOtherwise();
        });
        List<Callable<Integer>> workers = new ArrayList<>();
        for (int w = 0; w < 6; w++) {
            workers.add(() -> {
                int satisfied = 0;
                InterviewPanelOutcomeRelay.RunSummary run;
                do {
                    run = relay.runOnce(now);
                    satisfied += run.satisfied();
                } while (run.claimed() > 0);
                return satisfied;
            });
        }

        int satisfied = runTogether(workers).stream().mapToInt(Integer::intValue).sum();

        assertEquals(expected.size(), satisfied);
        assertThat(sent).containsExactlyInAnyOrderElementsOf(expected);
        assertEquals(expected.size(), jdbc.queryForObject(
                "select count(*) from interview_outbox where status = 'ALREADY_SATISFIED' and attempts = 1", Integer.class));
    }

    @Test
    void concurrentRetryRequests_onAlreadySatisfied_allRefused_rowUnchanged() throws Exception {
        UUID eventId = enqueue();
        Interview interview = interviewOf(eventId);
        store.record(store.claimDue(now).get(0), OutcomeDeliveryResult.satisfiedOtherwise(), now);
        Map<String, Object> satisfied = row(eventId);
        List<Callable<String>> requests = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            requests.add(() -> assertThrows(PanelOutcomeConflictException.class,
                    () -> store.requeueOrCreate(TENANT, interview.getId(), now)).getCode());
        }

        assertThat(runTogether(requests)).containsOnly(PanelOutcomeConflictException.ALREADY_SATISFIED);

        assertEquals(satisfied, row(eventId));
    }

    // ----------------------------------------------------------------- helpers

    private <V> List<V> runTogether(List<Callable<V>> tasks) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        try {
            List<Future<V>> running = new ArrayList<>();
            for (Callable<V> task : tasks) {
                running.add(pool.submit(() -> {
                    start.await();
                    return task.call();
                }));
            }
            start.countDown();
            List<V> results = new ArrayList<>();
            for (Future<V> future : running) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdown();
        }
    }

    /** Claims with this row the only one due, whatever other tests of the loop left behind. */
    private ClaimedOutboxEvent claimOnly(UUID eventId, OffsetDateTime at) {
        List<ClaimedOutboxEvent> claimed = store.claimDue(at);
        assertEquals(1, claimed.size());
        assertEquals(eventId, claimed.get(0).id());
        return claimed.get(0);
    }

    private UUID enqueue() {
        Interview interview = interviewRepository.save(new Interview(TENANT, UUID.randomUUID(), 501,
                UUID.randomUUID(), 9, "Subject", "L1 Interview", InterviewMode.ONLINE, now, now.plusHours(1)));
        transaction.executeWithoutResult(status -> store.closePanelAndEnqueue(interview, "l1.feedback", now));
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
        return interviewRepository.findByIdAndTenantId(interviewId, TENANT).orElseThrow();
    }

    private Map<String, Object> row(UUID eventId) {
        return jdbc.queryForMap("""
                select status, attempts, abandoned_claims, next_attempt_at, claimed_at, last_error, delivered_at, satisfied_at
                from interview_outbox where id = ?
                """, eventId);
    }
}
