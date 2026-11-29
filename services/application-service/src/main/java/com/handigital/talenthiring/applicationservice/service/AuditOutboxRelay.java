package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.audit.AuditClient;
import com.handigital.talenthiring.applicationservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.applicationservice.entity.AuditOutboxEvent;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

@Component
@ConditionalOnProperty(name = "audit.outbox.relay.enabled", havingValue = "true", matchIfMissing = true)
public class AuditOutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(AuditOutboxRelay.class);

    private final AuditOutboxStore outboxStore;
    private final AuditClient auditClient;
    private final int batchSize;
    private final ScheduledExecutorService leaseRenewalScheduler;
    private final AtomicBoolean heartbeatRunning = new AtomicBoolean(false);

    @Autowired
    public AuditOutboxRelay(AuditOutboxStore outboxStore,
                            AuditClient auditClient,
                            @Value("${audit.outbox.relay.batch-size:10}") int batchSize) {
        this.outboxStore = outboxStore;
        this.auditClient = auditClient;
        this.batchSize = batchSize > 0 ? batchSize : 10;
        this.leaseRenewalScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "application-service-lease-renewer");
            t.setDaemon(true);
            return t;
        });
    }

    public AuditOutboxRelay(AuditOutboxStore outboxStore, AuditClient auditClient) {
        this(outboxStore, auditClient, 10);
    }

    @PreDestroy
    public void shutdown() {
        leaseRenewalScheduler.shutdownNow();
    }

    @Scheduled(fixedDelayString = "${audit.outbox.relay.interval-ms:2000}", initialDelay = 3000)
    public int relayDueEvents() {
        OffsetDateTime now = outboxStore.currentDatabaseTime();
        List<AuditOutboxEvent> due = outboxStore.claimDue(now, batchSize);
        if (due.isEmpty()) {
            return 0;
        }

        Map<UUID, UUID> activeTokens = Collections.synchronizedMap(new LinkedHashMap<>());
        for (AuditOutboxEvent e : due) {
            activeTokens.put(e.getId(), e.getClaimToken());
        }

        ScheduledFuture<?> heartbeat = null;
        try {
            heartbeat = leaseRenewalScheduler.scheduleWithFixedDelay(() -> {
                if (!heartbeatRunning.compareAndSet(false, true)) {
                    return; // Prevent overlapping executions
                }
                try {
                    Map<UUID, UUID> snapshot;
                    synchronized (activeTokens) {
                        snapshot = new LinkedHashMap<>(activeTokens);
                    }
                    if (!snapshot.isEmpty()) {
                        OffsetDateTime leaseUntil = outboxStore.currentDatabaseTime().plusSeconds(30);
                        for (Map.Entry<UUID, UUID> entry : snapshot.entrySet()) {
                            boolean renewed = outboxStore.renewLease(entry.getKey(), entry.getValue(), leaseUntil);
                            if (!renewed) {
                                synchronized (activeTokens) {
                                    activeTokens.remove(entry.getKey());
                                }
                                log.warn("Lost claim ownership of event [id={}], evicted from relay worker", entry.getKey());
                            }
                        }
                    }
                } catch (Exception e) {
                    log.warn("Failed to renew audit outbox leases in heartbeat: {}", e.getMessage());
                } finally {
                    heartbeatRunning.set(false);
                }
            }, 5, 5, TimeUnit.SECONDS);
        } catch (Exception e) {
            log.warn("Could not schedule lease renewal heartbeat: {}", e.getMessage());
        }

        int dispatched = 0;
        try {
            for (AuditOutboxEvent event : due) {
                UUID eventId = event.getId();
                UUID claimToken = event.getClaimToken();

                // Fencing check: verify worker still owns the event before sending HTTP
                boolean stillOwned;
                synchronized (activeTokens) {
                    stillOwned = activeTokens.containsKey(eventId);
                }
                if (!stillOwned) {
                    log.warn("Skipping dispatch for audit event [id={}]: claim ownership was lost", eventId);
                    continue;
                }

                // Proactively renew lease with our claim token before dispatching this event
                boolean renewed = outboxStore.renewLease(eventId, claimToken, outboxStore.currentDatabaseTime().plusSeconds(30));
                if (!renewed) {
                    log.warn("Skipping dispatch for audit event [id={}]: lease renewal rejected, ownership lost", eventId);
                    synchronized (activeTokens) {
                        activeTokens.remove(eventId);
                    }
                    continue;
                }

                // Proactively renew remaining events in batch that we still own
                synchronized (activeTokens) {
                    OffsetDateTime leaseUntil = outboxStore.currentDatabaseTime().plusSeconds(30);
                    for (Map.Entry<UUID, UUID> entry : activeTokens.entrySet()) {
                        if (!entry.getKey().equals(eventId)) {
                            outboxStore.renewLease(entry.getKey(), entry.getValue(), leaseUntil);
                        }
                    }
                }

                String corrId = event.getCorrelationId();
                if (corrId != null && !corrId.isBlank()) {
                    MDC.put("correlationId", corrId);
                }
                try {
                    AuditEventPayload payload = AuditEventPayload.builder()
                            .eventId(event.getEventId())
                            .tenantId(event.getTenantId())
                            .action(event.getAction())
                            .module(event.getModule())
                            .entityType(event.getEntityType())
                            .entityId(event.getEntityId())
                            .actorId(event.getActorId())
                            .actorName(event.getActorName())
                            .actorRole(event.getActorRole())
                            .previousValue(event.getPreviousValue())
                            .newValue(event.getNewValue())
                            .reason(event.getReason())
                            .detail(event.getDetail())
                            .outcome(event.getOutcome())
                            .sourceService(event.getSourceService())
                            .correlationId(event.getCorrelationId())
                            .ipAddress(event.getIpAddress())
                            .userAgent(event.getUserAgent())
                            .occurredAt(event.getOccurredAt().toInstant())
                            .build();

                    auditClient.sendHttp(payload);
                    boolean recorded = outboxStore.recordSuccess(eventId, claimToken, outboxStore.currentDatabaseTime());
                    if (recorded) {
                        dispatched++;
                    } else {
                        log.warn("Event [id={}] HTTP sent, but recordSuccess rejected due to lost claim ownership", eventId);
                    }
                } catch (Exception ex) {
                    log.warn("Failed to relay audit outbox event [id={}, action={}]: {}",
                            eventId, event.getAction(), ex.getMessage());
                    boolean recordedFail = outboxStore.recordFailure(eventId, claimToken, ex.getMessage(), outboxStore.currentDatabaseTime());
                    if (!recordedFail) {
                        log.warn("recordFailure for event [id={}] rejected due to lost claim ownership", eventId);
                    }
                } finally {
                    MDC.remove("correlationId");
                    synchronized (activeTokens) {
                        activeTokens.remove(eventId);
                    }
                }
            }
        } finally {
            if (heartbeat != null) {
                heartbeat.cancel(true);
            }
        }
        return dispatched;
    }
}
