package com.handigital.talenthiring.applicationservice.event;

import com.handigital.talenthiring.applicationservice.client.audit.AuditClient;

import com.handigital.talenthiring.applicationservice.client.audit.AuditEventPayload;

import com.handigital.talenthiring.applicationservice.entity.AuditOutboxEvent;

import com.handigital.talenthiring.applicationservice.repository.AuditOutboxRepository;

import com.handigital.talenthiring.applicationservice.service.AuditOutboxRelay;

import com.handigital.talenthiring.applicationservice.service.AuditOutboxStore;

import org.junit.jupiter.api.BeforeEach;

import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;

import org.springframework.boot.test.context.SpringBootTest;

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

class AuditOutboxIntegrationTest {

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

                    "tenant-tx-test",

                    "APPLICATION_CREATED",

                    "APPLICATION",

                    "application",

                    "app-1",

                    null,

                    null,

                    null,

                    null,

                    null,

                    null,

                    "Application created",

                    "SUCCESS",

                    "application-service",

                    null,

                    null,

                    null,

                    OffsetDateTime.now()

            );

            outboxStore.recordEvent(event);

        });

        Optional<AuditOutboxEvent> persisted = repository.findByEventId(eventId);

        assertTrue(persisted.isPresent());

        assertEquals(AuditOutboxEvent.Status.PENDING, persisted.get().getStatus());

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

                        "tenant-tx-test",

                        "APPLICATION_CREATED",

                        "APPLICATION",

                        "application",

                        "app-2",

                        null,

                        null,

                        null,

                        null,

                        null,

                        null,

                        "Application created",

                        "SUCCESS",

                        "application-service",

                        null,

                        null,

                        null,

                        OffsetDateTime.now()

                );

                outboxStore.recordEvent(event);

                throw new RuntimeException("Simulated business error rolling back transaction");

            });

        } catch (RuntimeException ignored) {

            // Expected business failure

        }

        // Must NOT persist audit outbox event if transaction rolled back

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

                        "tenant-tx-test",

                        "APPLICATION_STATUS_CHANGE_FAILED",

                        "APPLICATION",

                        "application",

                        "app-fail-1",

                        12,

                        "recruiter",

                        "RECRUITER",

                        "APPLIED",

                        "HIRED",

                        "Invalid transition",

                        "Application status transition failed",

                        "FAILED",

                        "application-service",

                        "corr-app-fail",

                        null,

                        null,

                        OffsetDateTime.now()

                );

                outboxStore.recordEventIndependent(event);

                throw new RuntimeException("Simulated business rejection rolling back outer transaction");

            });

        } catch (RuntimeException ignored) {

            // Expected business failure

        }

        Optional<AuditOutboxEvent> persisted = repository.findByEventId(eventId);

        assertTrue(persisted.isPresent(), "Failed audit event must persist even when outer business transaction rolls back");

        assertEquals(AuditOutboxEvent.Status.PENDING, persisted.get().getStatus());

        assertEquals("FAILED", persisted.get().getOutcome());

        assertEquals("APPLICATION_STATUS_CHANGE_FAILED", persisted.get().getAction());

    }

    @Test

    void outboxRelay_deliversPendingEventAndMarksDelivered() {

        UUID eventId = UUID.randomUUID();

        AuditOutboxEvent event = new AuditOutboxEvent(

                UUID.randomUUID(),

                eventId,

                "tenant-tx-test",

                "APPLICATION_STATUS_CHANGED",

                "APPLICATION",

                "application",

                "app-3",

                12,

                "dan",

                "RECRUITER",

                "APPLIED",

                "SCREENING",

                null,

                "Status moved",

                "SUCCESS",

                "application-service",

                null,

                null,

                null,

                OffsetDateTime.now()

        );

        repository.save(event);

        int dispatched = relay.relayDueEvents();

        assertEquals(1, dispatched);

        verify(auditClient).sendHttp(any(AuditEventPayload.class));

        AuditOutboxEvent updated = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.DELIVERED, updated.getStatus());

        assertTrue(updated.getDeliveredAt() != null);

    }

    @Test

    void outboxRelay_retriesOnAuditServiceFailureWithBackoff() {

        doThrow(new RestClientException("Audit service 503 Unavailable"))

                .when(auditClient).sendHttp(any(AuditEventPayload.class));

        UUID eventId = UUID.randomUUID();

        AuditOutboxEvent event = new AuditOutboxEvent(

                UUID.randomUUID(),

                eventId,

                "tenant-tx-test",

                "APPLICATION_LOGISTICS_SUBMITTED",

                "APPLICATION",

                "application",

                "app-4",

                null,

                null,

                null,

                null,

                null,

                null,

                "Logistics submitted",

                "SUCCESS",

                "application-service",

                null,

                null,

                null,

                OffsetDateTime.now()

        );

        repository.save(event);

        int dispatched = relay.relayDueEvents();

        assertEquals(0, dispatched);

        AuditOutboxEvent updated = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.PENDING, updated.getStatus());

        assertEquals(1, updated.getAttempts());

        assertTrue(updated.getLastError().contains("503 Unavailable"));

        assertTrue(updated.getNextAttemptAt().isAfter(OffsetDateTime.now()));

    }

    @Test

    void outboxRecovery_failedEventCanBeRetriedAndDelivered() {

        UUID eventId = UUID.randomUUID();

        AuditOutboxEvent event = new AuditOutboxEvent(

                UUID.randomUUID(),

                eventId,

                "tenant-tx-test",

                "APPLICATION_CREATED",

                "APPLICATION",

                "application",

                "app-failed-recovery",

                null,

                null,

                null,

                null,

                null,

                null,

                "Testing recovery",

                "SUCCESS",

                "application-service",

                null,

                null,

                null,

                OffsetDateTime.now()

        );

        repository.save(event);

        // Exhaust all 5 attempts

        for (int i = 0; i < 5; i++) {

            outboxStore.recordFailure(event.getId(), "Connection refused attempt " + (i + 1), OffsetDateTime.now());

        }

        AuditOutboxEvent failed = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.FAILED, failed.getStatus());

        assertTrue(failed.getFailedAt() != null);

        assertTrue(failed.getLastError().contains("Gave up after 5 attempts"));

        // Trigger retry recovery

        int recoveredCount = outboxStore.retryFailed(10);

        assertEquals(1, recoveredCount);

        AuditOutboxEvent retried = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.PENDING, retried.getStatus());

        assertEquals(0, retried.getAttempts());

        assertTrue(retried.getFailedAt() == null);

        // Scheduled relay picks it up and successfully delivers it

        int dispatched = relay.relayDueEvents();

        assertEquals(1, dispatched);

        AuditOutboxEvent delivered = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.DELIVERED, delivered.getStatus());

        assertTrue(delivered.getDeliveredAt() != null);

    }

    @Test

    void outboxTerminalState_deliveredEventCannotRevertToPendingOrFailed() {

        UUID eventId = UUID.randomUUID();

        AuditOutboxEvent event = new AuditOutboxEvent(

                UUID.randomUUID(),

                eventId,

                "tenant-tx-test",

                "APPLICATION_CREATED",

                "APPLICATION",

                "application",

                "app-delivered-terminal",

                null,

                null,

                null,

                null,

                null,

                null,

                "Testing terminal delivered state",

                "SUCCESS",

                "application-service",

                null,

                null,

                null,

                OffsetDateTime.now()

        );

        event.markDelivered(OffsetDateTime.now());

        repository.save(event);

        OffsetDateTime originalDeliveredAt = event.getDeliveredAt();

        // Attempting to record failure on delivered event must be ignored

        outboxStore.recordFailure(event.getId(), "Late failure", OffsetDateTime.now());

        AuditOutboxEvent stillDelivered = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.DELIVERED, stillDelivered.getStatus());

        assertTrue(stillDelivered.getDeliveredAt() != null);

        assertTrue(Math.abs(originalDeliveredAt.toInstant().toEpochMilli() - stillDelivered.getDeliveredAt().toInstant().toEpochMilli()) < 1000);

        // Attempting to retry failed must not touch delivered events

        int retried = outboxStore.retryFailed(10);

        assertEquals(0, retried);

        AuditOutboxEvent untouched = repository.findByEventId(eventId).orElseThrow();

        assertEquals(AuditOutboxEvent.Status.DELIVERED, untouched.getStatus());

    }

    @Test
    void concurrentWorkers_cannotClaimSameEvent_viaSkipLocked() throws Exception {
        UUID eventId = UUID.randomUUID();
        AuditOutboxEvent event = new AuditOutboxEvent(
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_CREATED", "APPLICATION", "application", "app-c1",
                null, null, null, null, null, null, "Test", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId1, "tenant-1", "APPLICATION_CREATED", "APPLICATION", "application", "app-c1",
                null, null, null, null, null, null, "Test 1", "SUCCESS", "application-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "APPLICATION_SUBMITTED", "APPLICATION", "application", "app-c2",
                null, null, null, null, null, null, "Test 2", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_CREATED", "APPLICATION", "application", "app-crashed",
                null, null, null, null, null, null, "Test crash", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId1, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-slow-1",
                null, null, null, null, null, null, "Slow batch test 1", "SUCCESS", "application-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "APPLICATION_STATUS_UPDATED", "APPLICATION", "application", "application-slow-2",
                null, null, null, null, null, null, "Slow batch test 2", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId1, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-conc-1",
                null, null, null, null, null, null, "Concurrent test 1", "SUCCESS", "application-service",
                null, null, null, OffsetDateTime.now().minusSeconds(10)
        );
        event1.setNextAttemptAt(OffsetDateTime.now().minusSeconds(10));
        UUID eventId2 = UUID.randomUUID();
        AuditOutboxEvent event2 = new AuditOutboxEvent(
                UUID.randomUUID(), eventId2, "tenant-1", "APPLICATION_STATUS_UPDATED", "APPLICATION", "application", "application-conc-2",
                null, null, null, null, null, null, "Concurrent test 2", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-crash-after-http",
                null, null, null, null, null, null, "Crash after HTTP test", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-stale-ren",
                null, null, null, null, null, null, "Test A", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-stale-comp",
                null, null, null, null, null, null, "Test B", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-stale-ret",
                null, null, null, null, null, null, "Test C", "SUCCESS", "application-service",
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
                UUID.randomUUID(), eventId, "tenant-1", "APPLICATION_LOGISTICS_SUBMITTED", "APPLICATION", "application", "application-conc-hb",
                null, null, null, null, null, null, "Test D", "SUCCESS", "application-service",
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
