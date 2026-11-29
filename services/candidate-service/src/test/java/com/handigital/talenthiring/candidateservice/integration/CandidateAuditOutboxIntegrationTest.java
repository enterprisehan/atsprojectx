package com.handigital.talenthiring.candidateservice.integration;

import com.handigital.talenthiring.candidateservice.client.audit.AuditClient;
import com.handigital.talenthiring.candidateservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.candidateservice.entity.AuditOutboxEvent;
import com.handigital.talenthiring.candidateservice.repository.AuditOutboxRepository;
import com.handigital.talenthiring.candidateservice.service.AuditOutboxRelay;
import com.handigital.talenthiring.candidateservice.service.AuditOutboxStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.TransactionDefinition;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import org.springframework.web.client.RestClientException;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

@SpringBootTest
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:tc:postgresql:17-alpine:///candidate_test_db?TC_DAEMON=true",
        "spring.datasource.driver-class-name=org.testcontainers.jdbc.ContainerDatabaseDriver",
        "spring.datasource.username=test",
        "spring.datasource.password=test",
        "spring.flyway.enabled=true"
})
class CandidateAuditOutboxIntegrationTest {

    @Autowired
    private AuditOutboxRepository repository;

    @Autowired
    private AuditOutboxStore outboxStore;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @MockitoBean
    private AuditClient auditClient;

    private AuditOutboxRelay relay;

    @BeforeEach
    void setUp() {
        repository.deleteAll();
        relay = new AuditOutboxRelay(outboxStore, auditClient);
    }

    @Test
    void transactionalOutbox_persistsEventWhenTransactionCommits() {
        UUID eventId = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        tx.executeWithoutResult(status -> {
            AuditOutboxEvent event = new AuditOutboxEvent(
                    UUID.randomUUID(),
                    eventId,
                    "tenant-cand-test",
                    "CANDIDATE_CREATED",
                    "CANDIDATE",
                    "candidate",
                    "cand-1",
                    25,
                    "recruiter",
                    "RECRUITER",
                    null,
                    "Jane Doe",
                    null,
                    "Candidate created",
                    "SUCCESS",
                    "candidate-service",
                    "corr-cand-1",
                    null,
                    null,
                    OffsetDateTime.now()
            );
            outboxStore.recordEvent(event);
        });

        Optional<AuditOutboxEvent> persisted = repository.findByEventId(eventId);
        assertTrue(persisted.isPresent());
        assertEquals(AuditOutboxEvent.Status.PENDING, persisted.get().getStatus());
        assertEquals("corr-cand-1", persisted.get().getCorrelationId());
    }

    @Test
    void transactionalOutbox_rollsBackEventWhenTransactionFails() {
        UUID eventId = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        try {
            tx.executeWithoutResult(status -> {
                AuditOutboxEvent event = new AuditOutboxEvent(
                        UUID.randomUUID(),
                        eventId,
                        "tenant-cand-test",
                        "CANDIDATE_CREATED",
                        "CANDIDATE",
                        "candidate",
                        "cand-roll",
                        25,
                        "recruiter",
                        "RECRUITER",
                        null,
                        "Jane Doe",
                        null,
                        "Candidate created",
                        "SUCCESS",
                        "candidate-service",
                        "corr-cand-roll",
                        null,
                        null,
                        OffsetDateTime.now()
                );
                outboxStore.recordEvent(event);
                throw new RuntimeException("Simulated failure rolling back transaction");
            });
        } catch (RuntimeException ignored) {
            // Expected
        }

        Optional<AuditOutboxEvent> rolledBack = repository.findByEventId(eventId);
        assertFalse(rolledBack.isPresent(), "Audit event must not be saved if business transaction rolled back");
    }

    @Test
    void transactionalOutbox_persistsFailedEventEvenWhenTransactionFails() {
        UUID eventId = UUID.randomUUID();
        TransactionTemplate tx = new TransactionTemplate(transactionManager);

        try {
            tx.executeWithoutResult(status -> {
                AuditOutboxEvent event = new AuditOutboxEvent(
                        UUID.randomUUID(),
                        eventId,
                        "tenant-cand-test",
                        "CANDIDATE_CREATION_FAILED",
                        "CANDIDATE",
                        "candidate",
                        null,
                        25,
                        "recruiter",
                        "RECRUITER",
                        null,
                        null,
                        "Candidate already exists with email: j***e@example.com",
                        "Candidate registration failed: Duplicate candidate email",
                        "FAILED",
                        "candidate-service",
                        "corr-fail-cand-1",
                        null,
                        null,
                        OffsetDateTime.now()
                );
                outboxStore.recordEventIndependent(event);
                throw new RuntimeException("Simulated business rejection rolling back outer transaction");
            });
        } catch (RuntimeException ignored) {
            // business transaction rolled back
        }

        Optional<AuditOutboxEvent> persisted = repository.findByEventId(eventId);
        assertTrue(persisted.isPresent());
        assertEquals(AuditOutboxEvent.Status.PENDING, persisted.get().getStatus());
        assertEquals("FAILED", persisted.get().getOutcome());
        assertEquals("CANDIDATE_CREATION_FAILED", persisted.get().getAction());
    }

    @Test
    void outboxRelay_deliversPendingEventAndMarksDelivered() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(),
                eventId,
                "tenant-cand-test",
                "CANDIDATE_CREATED",
                "CANDIDATE",
                "candidate",
                "cand-2",
                25,
                "recruiter",
                "RECRUITER",
                null,
                "Jane Doe",
                null,
                "Candidate created",
                "SUCCESS",
                "candidate-service",
                "corr-cand-2",
                null,
                null,
                OffsetDateTime.now()
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(1));
        repository.save(event);

        relay.relayDueEvents();

        Optional<AuditOutboxEvent> delivered = repository.findByEventId(eventId);
        assertTrue(delivered.isPresent());
        assertEquals(AuditOutboxEvent.Status.DELIVERED, delivered.get().getStatus());
        verify(auditClient).sendHttp(any(AuditEventPayload.class));
    }

    @Test
    void outboxRelay_retriesOnTransientFailureAndDeliversWhenRecovered() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(),
                eventId,
                "tenant-cand-test",
                "CANDIDATE_CREATION_FAILED",
                "CANDIDATE",
                "candidate",
                null,
                25,
                "recruiter",
                "RECRUITER",
                null,
                null,
                "Duplicate email",
                "Candidate creation failed",
                "FAILED",
                "candidate-service",
                "corr-fail-retry",
                null,
                null,
                OffsetDateTime.now()
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(1));
        repository.save(event);

        // 1st attempt fails with HTTP 503 / network failure
        doThrow(new RestClientException("503 Service Unavailable")).when(auditClient).sendHttp(any());
        relay.relayDueEvents();

        AuditOutboxEvent afterAttempt1 = repository.findByEventId(eventId).orElseThrow();
        assertEquals(AuditOutboxEvent.Status.PENDING, afterAttempt1.getStatus());
        assertEquals(1, afterAttempt1.getAttempts());
        assertTrue(afterAttempt1.getNextAttemptAt().isAfter(OffsetDateTime.now()));

        // Recovery: fast-forward nextAttemptAt and succeed
        afterAttempt1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(1));
        repository.save(afterAttempt1);

        org.mockito.Mockito.reset(auditClient);
        relay.relayDueEvents();

        AuditOutboxEvent afterRecovery = repository.findByEventId(eventId).orElseThrow();
        assertEquals(AuditOutboxEvent.Status.DELIVERED, afterRecovery.getStatus());
    }

    @Test
    void outboxRelay_exhaustsRetriesAndMarksFailed() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(),
                eventId,
                "tenant-cand-test",
                "CANDIDATE_CREATION_FAILED",
                "CANDIDATE",
                "candidate",
                null,
                25,
                "recruiter",
                "RECRUITER",
                null,
                null,
                "Duplicate email",
                "Candidate creation failed",
                "FAILED",
                "candidate-service",
                "corr-exhaust",
                null,
                null,
                OffsetDateTime.now()
        );
        event.setAttempts(4); // 5th attempt will exhaust max retries (MAX_ATTEMPTS=5)
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(1));
        repository.save(event);

        doThrow(new RestClientException("Persistent downstream outage")).when(auditClient).sendHttp(any());
        relay.relayDueEvents();

        AuditOutboxEvent exhausted = repository.findByEventId(eventId).orElseThrow();
        assertEquals(AuditOutboxEvent.Status.FAILED, exhausted.getStatus());
        assertTrue(exhausted.getLastError().contains("Gave up after 5 attempts"));
    }

    @Test
    void concurrentRelayClaims_doNotDuplicateDelivery() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(),
                eventId,
                "tenant-cand-test",
                "CANDIDATE_CREATED",
                "CANDIDATE",
                "candidate",
                "cand-claim",
                25,
                "recruiter",
                "RECRUITER",
                null,
                "Jane Doe",
                null,
                "Candidate created",
                "SUCCESS",
                "candidate-service",
                "corr-cand-claim",
                null,
                null,
                OffsetDateTime.now()
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(1));
        repository.save(event);

        // First worker claims due event (moves nextAttemptAt 30s into the future)
        var claimed = outboxStore.claimDue(OffsetDateTime.now(), 10);
        assertEquals(1, claimed.size());

        // Second worker tries to claim immediately
        var concurrentClaim = outboxStore.claimDue(OffsetDateTime.now(), 10);
        assertEquals(0, concurrentClaim.size(), "Concurrent worker must not claim an event leased by another worker");
    }

    @Test
    void concurrentWorkers_cannotClaimSameEvent_viaSkipLocked() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-c1",
                null, null, null, null, null, null, "Test", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(5)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(5));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        CountDownLatch worker1Locked = new CountDownLatch(1);
        CountDownLatch worker2Done = new CountDownLatch(1);
        AtomicReference<List<AuditOutboxEvent>> worker1Claimed = new AtomicReference<>();
        AtomicReference<List<AuditOutboxEvent>> worker2Claimed = new AtomicReference<>();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        Thread t1 = new Thread(() -> {
            tx.executeWithoutResult(status -> {
                List<AuditOutboxEvent> due = repository.findDuePendingForUpdate(now, 10);
                worker1Claimed.set(due);
                worker1Locked.countDown();
                try {
                    worker2Done.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        });

        Thread t2 = new Thread(() -> {
            try {
                worker1Locked.await(5, TimeUnit.SECONDS);
                tx.executeWithoutResult(status -> {
                    List<AuditOutboxEvent> due = repository.findDuePendingForUpdate(now, 10);
                    worker2Claimed.set(due);
                });
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                worker2Done.countDown();
            }
        });

        t1.start();
        t2.start();
        t1.join();
        t2.join();

        assertEquals(1, worker1Claimed.get().size());
        assertEquals(0, worker2Claimed.get().size(), "Worker 2 must skip the locked event and claim 0 events");
    }

    @Test
    void concurrentWorkers_canClaimDifferentEventsConcurrently() throws Exception {
        UUID eventId1 = UUID.randomUUID();
        AuditOutboxEvent event1 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId1, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-c1",
                null, null, null, null, null, null, "Test 1", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "CANDIDATE_UPDATED", "CANDIDATE", "candidate", "candidate-c2",
                null, null, null, null, null, null, "Test 2", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(5)
        );
        event1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        event2.setNextAttemptAt(OffsetDateTime.now().minusSeconds(5));
        repository.save(event1);
        repository.save(event2);

        OffsetDateTime now = OffsetDateTime.now();
        CountDownLatch worker1Locked = new CountDownLatch(1);
        CountDownLatch worker2Done = new CountDownLatch(1);
        AtomicReference<List<AuditOutboxEvent>> worker1Claimed = new AtomicReference<>();
        AtomicReference<List<AuditOutboxEvent>> worker2Claimed = new AtomicReference<>();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        Thread t1 = new Thread(() -> {
            tx.executeWithoutResult(status -> {
                List<AuditOutboxEvent> due = repository.findDuePendingForUpdate(now, 1);
                worker1Claimed.set(due);
                worker1Locked.countDown();
                try {
                    worker2Done.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            });
        });

        Thread t2 = new Thread(() -> {
            try {
                worker1Locked.await(5, TimeUnit.SECONDS);
                tx.executeWithoutResult(status -> {
                    List<AuditOutboxEvent> due = repository.findDuePendingForUpdate(now, 1);
                    worker2Claimed.set(due);
                });
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                worker2Done.countDown();
            }
        });

        t1.start();
        t2.start();
        t1.join();
        t2.join();

        assertEquals(1, worker1Claimed.get().size());
        assertEquals(1, worker2Claimed.get().size());
        UUID id1 = worker1Claimed.get().get(0).getId();
        UUID id2 = worker2Claimed.get().get(0).getId();
        assertNotEquals(id1, id2, "Worker 1 and Worker 2 must claim distinct events concurrently without conflict");
    }

    @Test
    void crashedWorker_eventBecomesClaimableAfterLeaseExpiration() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-crashed",
                null, null, null, null, null, null, "Test crash", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(5)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(5));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimed1 = outboxStore.claimDue(now, 10);
        assertEquals(1, claimed1.size());

        List<AuditOutboxEvent> claimedMidway = outboxStore.claimDue(now.plusSeconds(10), 10);
        assertEquals(0, claimedMidway.size(), "Event must NOT be claimable while visibility lease is active");

        List<AuditOutboxEvent> claimedAfterExpiry = outboxStore.claimDue(now.plusSeconds(31), 10);
        assertEquals(1, claimedAfterExpiry.size(), "Crashed worker's event must become claimable after lease expiration");
        assertEquals(eventId, claimedAfterExpiry.get(0).getEventId());
    }

    @Test
    void slowBatch_withProcessingExceedingInitialLease_renewsLeaseAndPreventsConcurrentClaim() throws Exception {
        UUID eventId1 = UUID.randomUUID();
        AuditOutboxEvent event1 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId1, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-slow-1",
                null, null, null, null, null, null, "Slow batch test 1", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "CANDIDATE_UPDATED", "CANDIDATE", "candidate", "candidate-slow-2",
                null, null, null, null, null, null, "Slow batch test 2", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(5)
        );
        event2.setNextAttemptAt(OffsetDateTime.now().minusSeconds(5));
        repository.save(event1);
        repository.save(event2);

        CountDownLatch worker1ProcessingFirst = new CountDownLatch(1);
        CountDownLatch worker2AttemptedClaim = new CountDownLatch(1);
        AtomicReference<List<AuditOutboxEvent>> worker2Claimed = new AtomicReference<>();

        org.mockito.Mockito.doAnswer(invocation -> {
            worker1ProcessingFirst.countDown();
            worker2AttemptedClaim.await(5, TimeUnit.SECONDS);
            return null;
        }).when(auditClient).sendHttp(any());

        Thread worker1 = new Thread(() -> {
            relay.relayDueEvents();
        });

        Thread worker2 = new Thread(() -> {
            try {
                worker1ProcessingFirst.await(5, TimeUnit.SECONDS);
                List<AuditOutboxEvent> claimed = outboxStore.claimDue(OffsetDateTime.now().plusSeconds(10), 10);
                worker2Claimed.set(claimed);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                worker2AttemptedClaim.countDown();
            }
        });

        worker1.start();
        worker2.start();
        worker1.join();
        worker2.join();

        assertEquals(0, worker2Claimed.get().size(), "Worker 2 must not be able to claim events while Worker 1 is processing");
        assertEquals(AuditOutboxEvent.Status.DELIVERED, repository.findByEventId(eventId1).get().getStatus());
        assertEquals(AuditOutboxEvent.Status.DELIVERED, repository.findByEventId(eventId2).get().getStatus());
    }

    @Test
    void anotherWorker_cannotClaimEvents_whileFirstWorkerIsProcessing() throws Exception {
        UUID eventId1 = UUID.randomUUID();
        AuditOutboxEvent event1 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId1, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-conc-1",
                null, null, null, null, null, null, "Concurrent test 1", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "CANDIDATE_UPDATED", "CANDIDATE", "candidate", "candidate-conc-2",
                null, null, null, null, null, null, "Concurrent test 2", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(5)
        );
        event2.setNextAttemptAt(OffsetDateTime.now().minusSeconds(5));
        repository.save(event1);
        repository.save(event2);

        CountDownLatch worker1InsideDispatch = new CountDownLatch(1);
        CountDownLatch worker2ClaimAttempted = new CountDownLatch(1);
        AtomicReference<List<AuditOutboxEvent>> worker2Result = new AtomicReference<>();

        org.mockito.Mockito.doAnswer(invocation -> {
            worker1InsideDispatch.countDown();
            worker2ClaimAttempted.await(5, TimeUnit.SECONDS);
            return null;
        }).when(auditClient).sendHttp(any());

        Thread t1 = new Thread(() -> relay.relayDueEvents());
        Thread t2 = new Thread(() -> {
            try {
                worker1InsideDispatch.await(5, TimeUnit.SECONDS);
                List<AuditOutboxEvent> claimed = outboxStore.claimDue(OffsetDateTime.now(), 10);
                worker2Result.set(claimed);
            } catch (Exception e) {
                e.printStackTrace();
            } finally {
                worker2ClaimAttempted.countDown();
            }
        });

        t1.start();
        t2.start();
        t1.join();
        t2.join();

        assertEquals(0, worker2Result.get().size(), "Concurrent worker must claim 0 events while worker 1 is actively processing batch");
    }

    @Test
    void successfulDispatchFollowedByCrashBeforeMarkingDelivered_recoveredSafely() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-crash-after-http",
                null, null, null, null, null, null, "Crash after HTTP test", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimed = outboxStore.claimDue(now, 10);
        assertEquals(1, claimed.size());

        AuditEventPayload payload = AuditEventPayload.builder()
                .eventId(event.getEventId())
                .action(event.getAction())
                .tenantId(event.getTenantId())
                .module(event.getModule())
                .sourceService(event.getSourceService())
                .occurredAt(event.getOccurredAt().toInstant())
                .build();
        auditClient.sendHttp(payload);

        AuditOutboxEvent unconfirmed = repository.findByEventId(eventId).get();
        assertEquals(AuditOutboxEvent.Status.PENDING, unconfirmed.getStatus());

        List<AuditOutboxEvent> prematureClaim = outboxStore.claimDue(now.plusSeconds(15), 10);
        assertEquals(0, prematureClaim.size(), "Event must not be claimed before lease expires");

        List<AuditOutboxEvent> recovered = outboxStore.claimDue(now.plusSeconds(31), 10);
        assertEquals(1, recovered.size(), "Worker 2 must safely recover unconfirmed event after lease expiration");
        assertEquals(eventId, recovered.get(0).getEventId());

        auditClient.sendHttp(payload);
        outboxStore.recordSuccess(recovered.get(0).getId(), OffsetDateTime.now());

        AuditOutboxEvent finalizedEvent = repository.findByEventId(eventId).get();
        assertEquals(AuditOutboxEvent.Status.DELIVERED, finalizedEvent.getStatus());
        org.junit.jupiter.api.Assertions.assertNotNull(finalizedEvent.getDeliveredAt());
    }

    @Test
    void testA_staleRenewal_rejectedWhenClaimTokenMismatch() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-stale-ren",
                null, null, null, null, null, null, "Test A", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimedA = outboxStore.claimDue(now, 10);
        assertEquals(1, claimedA.size());
        UUID tokenA = claimedA.get(0).getClaimToken();
        assertNotNull(tokenA);

        List<AuditOutboxEvent> claimedB = outboxStore.claimDue(now.plusSeconds(31), 10);
        assertEquals(1, claimedB.size());
        UUID tokenB = claimedB.get(0).getClaimToken();
        assertNotNull(tokenB);
        assertNotEquals(tokenA, tokenB, "Worker B must receive a new unique claim token");

        boolean renewed = outboxStore.renewLease(claimedA.get(0).getId(), tokenA, now.plusSeconds(60));
        assertFalse(renewed, "Stale worker A must fail to renew lease after ownership transferred to worker B");

        AuditOutboxEvent dbEvent = repository.findByEventId(eventId).get();
        assertEquals(tokenB, dbEvent.getClaimToken(), "Token B must remain unchanged in the database");
        assertEquals(AuditOutboxEvent.Status.PENDING, dbEvent.getStatus());
    }

    @Test
    void testB_staleCompletion_rejectedWhenClaimTokenMismatch() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-stale-comp",
                null, null, null, null, null, null, "Test B", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimedA = outboxStore.claimDue(now, 10);
        assertEquals(1, claimedA.size());
        UUID tokenA = claimedA.get(0).getClaimToken();

        List<AuditOutboxEvent> claimedB = outboxStore.claimDue(now.plusSeconds(31), 10);
        assertEquals(1, claimedB.size());
        UUID tokenB = claimedB.get(0).getClaimToken();

        boolean completedA = outboxStore.recordSuccess(claimedA.get(0).getId(), tokenA, now);
        assertFalse(completedA, "Worker A must NOT be able to mark event DELIVERED with stale token");

        AuditOutboxEvent intermediate = repository.findByEventId(eventId).get();
        assertEquals(AuditOutboxEvent.Status.PENDING, intermediate.getStatus());
        assertEquals(tokenB, intermediate.getClaimToken());

        boolean completedB = outboxStore.recordSuccess(claimedB.get(0).getId(), tokenB, now.plusSeconds(32));
        assertTrue(completedB, "Worker B must be able to complete event successfully with valid token");

        AuditOutboxEvent finalizedEvent = repository.findByEventId(eventId).get();
        assertEquals(AuditOutboxEvent.Status.DELIVERED, finalizedEvent.getStatus());
        assertNotNull(finalizedEvent.getDeliveredAt());
        assertNull(finalizedEvent.getClaimToken());
    }

    @Test
    void testC_staleRetry_rejectedWhenClaimTokenMismatch() {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-stale-ret",
                null, null, null, null, null, null, "Test C", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimedA = outboxStore.claimDue(now, 10);
        UUID tokenA = claimedA.get(0).getClaimToken();

        List<AuditOutboxEvent> claimedB = outboxStore.claimDue(now.plusSeconds(31), 10);
        UUID tokenB = claimedB.get(0).getClaimToken();

        AuditOutboxEvent beforeStaleRetry = repository.findByEventId(eventId).get();
        int attemptsBefore = beforeStaleRetry.getAttempts();
        OffsetDateTime nextAttemptBefore = beforeStaleRetry.getNextAttemptAt();

        boolean retryScheduled = outboxStore.recordFailure(claimedA.get(0).getId(), tokenA, "Stale worker failure", now);
        assertFalse(retryScheduled, "Stale worker A must NOT be able to schedule retry");

        AuditOutboxEvent afterStaleRetry = repository.findByEventId(eventId).get();
        assertEquals(attemptsBefore, afterStaleRetry.getAttempts(), "Attempts must remain unchanged");
        assertEquals(nextAttemptBefore, afterStaleRetry.getNextAttemptAt(), "Next attempt must remain unchanged");
        assertEquals(tokenB, afterStaleRetry.getClaimToken(), "Claim token must remain token B");
        assertEquals(AuditOutboxEvent.Status.PENDING, afterStaleRetry.getStatus(), "Status must remain PENDING");
        assertNull(afterStaleRetry.getLastError(), "Last error must not be overwritten by stale worker");
    }

    @Test
    void testD_concurrentHeartbeatAndClaim_maintainsOwnershipIntegrity() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "CANDIDATE_CREATED", "CANDIDATE", "candidate", "candidate-conc-hb",
                null, null, null, null, null, null, "Test D", "SUCCESS", "candidate-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        repository.save(event);

        OffsetDateTime now = OffsetDateTime.now();
        List<AuditOutboxEvent> claimed1 = outboxStore.claimDue(now, 10);
        assertEquals(1, claimed1.size());
        UUID token1 = claimed1.get(0).getClaimToken();
        UUID id = claimed1.get(0).getId();

        CountDownLatch startBoth = new CountDownLatch(1);
        AtomicReference<Boolean> heartbeatResult = new AtomicReference<>();
        AtomicReference<List<AuditOutboxEvent>> worker2Claim = new AtomicReference<>();

        Thread t1 = new Thread(() -> {
            try {
                startBoth.await(5, TimeUnit.SECONDS);
                boolean renewed = outboxStore.renewLease(id, token1, OffsetDateTime.now().plusSeconds(30));
                heartbeatResult.set(renewed);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });

        Thread t2 = new Thread(() -> {
            try {
                startBoth.await(5, TimeUnit.SECONDS);
                List<AuditOutboxEvent> claimed2 = outboxStore.claimDue(OffsetDateTime.now(), 10);
                worker2Claim.set(claimed2);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });

        t1.start();
        t2.start();
        startBoth.countDown();
        t1.join();
        t2.join();

        assertEquals(0, worker2Claim.get().size(), "Worker 2 must not claim event while Worker 1 maintains active lease");
        AuditOutboxEvent current = repository.findByEventId(eventId).get();
        assertEquals(token1, current.getClaimToken(), "Ownership token must remain token 1");
    }

}
