package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.ProvisioningAttemptResult;
import com.handigital.talenthiring.applicationservice.config.ProvisioningRelayProperties;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent.Status;
import com.handigital.talenthiring.applicationservice.repository.CandidateAccountProvisioningOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The provisioning relay's two short transactions (offer-service's outbox
 * store pattern); the service calls happen between them with no transaction
 * or lock held.
 *
 * 1. claimDue: FOR UPDATE SKIP LOCKED picks due PENDING rows no other worker
 *    holds and pushes their next_attempt_at out by the claim timeout, then
 *    commits — no other worker sees them as due until that passes. If this
 *    worker dies mid-attempt, the row simply becomes due again.
 * 2. record: re-reads the row under a lock and stores the result. A row no
 *    longer PENDING is left alone (auth-service is idempotent on the event ID).
 */
@Service
public class ProvisioningOutboxStore {

    /** A detached copy of a claimed row: identifiers only. */
    public record ClaimedProvisioning(UUID eventId, String tenantId, UUID applicationId, Integer candidateId,
                                      int attempts) {
    }

    private final CandidateAccountProvisioningOutboxRepository repository;
    private final ProvisioningRelayProperties properties;

    public ProvisioningOutboxStore(CandidateAccountProvisioningOutboxRepository repository,
                                   ProvisioningRelayProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<ClaimedProvisioning> claimDue(OffsetDateTime now) {
        List<CandidateAccountProvisioningEvent> due = repository.lockDuePending(now, properties.batchSize());
        OffsetDateTime claimedUntil = now.plus(properties.claimTimeout());
        return due.stream().map(event -> {
            event.claimUntil(claimedUntil);
            return new ClaimedProvisioning(event.getId(), event.getTenantId(), event.getApplicationId(),
                    event.getCandidateId(), event.getAttempts());
        }).toList();
    }

    /** @return the status the row ended in, or null if it no longer exists */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Status record(UUID eventId, ProvisioningAttemptResult result, OffsetDateTime now) {
        CandidateAccountProvisioningEvent event = repository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getStatus() != Status.PENDING) {
            return event == null ? null : event.getStatus();
        }
        switch (result.kind()) {
            case DELIVERED -> event.markDelivered(result.outcome(), now);
            case PERMANENT -> event.markFailed(result.safeError());
            case RETRY -> {
                int attemptsMade = event.getAttempts() + 1;
                if (attemptsMade >= properties.maxAttempts()) {
                    event.markFailed("gave up after " + attemptsMade + " attempts; last: " + result.safeError());
                } else {
                    event.scheduleRetry(result.safeError(), now.plus(properties.backoffAfter(attemptsMade)));
                }
            }
        }
        return event.getStatus();
    }
}
