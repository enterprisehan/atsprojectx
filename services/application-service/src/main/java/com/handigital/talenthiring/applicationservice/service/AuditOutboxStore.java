package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.entity.AuditOutboxEvent;
import com.handigital.talenthiring.applicationservice.repository.AuditOutboxRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuditOutboxStore {

    public OffsetDateTime currentDatabaseTime() {
        try {
            Instant instant = repository.currentDatabaseTime();
            return instant != null ? instant.atOffset(ZoneOffset.UTC) : OffsetDateTime.now();
        } catch (Exception e) {
            return OffsetDateTime.now();
        }
    }

    private static final int MAX_ATTEMPTS = 5;

    private final AuditOutboxRepository repository;

    public AuditOutboxStore(AuditOutboxRepository repository) {
        this.repository = repository;
    }

    /**
     * Persists an audit event in the caller's ongoing database transaction.
     * If the business operation rolls back, the audit outbox row rolls back atomically.
     */
    @Transactional(propagation = Propagation.REQUIRED)
    public AuditOutboxEvent recordEvent(AuditOutboxEvent event) {
        return repository.save(event);
    }

    /**
     * Persists an audit outbox event in an independent transaction.
     * Used for failed business operations so the audit event is committed
     * even when the caller's business transaction rolls back.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public AuditOutboxEvent recordEventIndependent(AuditOutboxEvent event) {
        return repository.save(event);
    }

    /**
     * Atomically claims due events with a brand new ownership token and 30s visibility lease.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public List<AuditOutboxEvent> claimDue(OffsetDateTime now, int batchSize) {
        List<AuditOutboxEvent> due = repository.findDuePendingForUpdate(now, batchSize);
        for (AuditOutboxEvent event : due) {
            UUID claimToken = UUID.randomUUID();
            event.setClaimToken(claimToken);
            event.setClaimExpiresAt(now.plusSeconds(30));
            event.setNextAttemptAt(now.plusSeconds(30));
            repository.save(event);
        }
        return due;
    }

    /**
     * Ownership-guarded lease renewal. Returns true if renewed, false if ownership was lost.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean renewLease(UUID id, UUID claimToken, OffsetDateTime newLeaseUntil) {
        if (id == null || claimToken == null) {
            return false;
        }
        int updated = repository.renewLeaseWithToken(id, claimToken, newLeaseUntil);
        return updated > 0;
    }



    /**
     * Ownership-guarded successful completion. Returns true if marked DELIVERED, false if ownership was lost.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean recordSuccess(UUID id, UUID claimToken, OffsetDateTime now) {
        if (id == null || claimToken == null) {
            return false;
        }
        int updated = repository.markDeliveredWithToken(id, claimToken, now);
        return updated > 0;
    }

    /**
     * Direct completion without claim token (for admin / manual test support).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSuccess(UUID id, OffsetDateTime now) {
        Optional<AuditOutboxEvent> opt = repository.findByIdForUpdate(id);
        opt.ifPresent(event -> {
            if (event.getStatus() == AuditOutboxEvent.Status.DELIVERED) {
                return;
            }
            event.markDelivered(now);
            repository.save(event);
        });
    }

    /**
     * Ownership-guarded failure handling. Returns true if updated, false if ownership was lost.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean recordFailure(UUID id, UUID claimToken, String error, OffsetDateTime now) {
        if (id == null || claimToken == null) {
            return false;
        }
        Optional<AuditOutboxEvent> opt = repository.findByIdForUpdate(id);
        if (opt.isEmpty()) {
            return false;
        }
        AuditOutboxEvent event = opt.get();
        if (event.getStatus() != AuditOutboxEvent.Status.PENDING ||
            event.getClaimToken() == null ||
            !claimToken.equals(event.getClaimToken())) {
            return false; // Stale worker lost ownership!
        }

        if (event.getAttempts() + 1 >= MAX_ATTEMPTS) {
            String finalError = "Gave up after " + (event.getAttempts() + 1) + " attempts: " + error;
            int updated = repository.markFailedWithToken(id, claimToken, finalError, now);
            return updated > 0;
        } else {
            long delaySeconds = (long) Math.min(300, Math.pow(2, event.getAttempts() + 1));
            OffsetDateTime nextAttemptAt = now.plusSeconds(delaySeconds);
            int updated = repository.scheduleRetryWithToken(id, claimToken, error, nextAttemptAt);
            return updated > 0;
        }
    }

    /**
     * Direct failure recording without claim token (for admin / manual test support).
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(UUID id, String error, OffsetDateTime now) {
        Optional<AuditOutboxEvent> opt = repository.findByIdForUpdate(id);
        opt.ifPresent(event -> {
            if (event.getStatus() == AuditOutboxEvent.Status.DELIVERED) {
                return; // Do not revert an already delivered event
            }
            if (event.getAttempts() + 1 >= MAX_ATTEMPTS) {
                event.markFailed("Gave up after " + (event.getAttempts() + 1) + " attempts: " + error, now);
            } else {
                long delaySeconds = (long) Math.min(300, Math.pow(2, event.getAttempts() + 1));
                event.scheduleRetry(error, now.plusSeconds(delaySeconds));
            }
            repository.save(event);
        });
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public int retryFailed(int maxToRetry) {
        List<AuditOutboxEvent> failed = repository.findFailed(PageRequest.of(0, maxToRetry));
        for (AuditOutboxEvent event : failed) {
            event.resetForRetry(OffsetDateTime.now());
            repository.save(event);
        }
        return failed.size();
    }
}
