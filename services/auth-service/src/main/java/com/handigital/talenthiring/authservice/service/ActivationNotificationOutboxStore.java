package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.client.ClaimedNotificationEvent;
import com.handigital.talenthiring.authservice.client.NotificationDeliveryResult;
import com.handigital.talenthiring.authservice.config.NotificationRelayProperties;
import com.handigital.talenthiring.authservice.entity.CandidateActivationOutboxEvent;
import com.handigital.talenthiring.authservice.entity.NotificationOutboxStatus;
import com.handigital.talenthiring.authservice.repository.CandidateActivationOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The activation relay's two short transactions (offer-service's
 * NotificationOutboxStore pattern). Delivery happens between them with no
 * transaction or lock held.
 *
 * 1. claimDue: FOR UPDATE SKIP LOCKED picks due PENDING rows no other worker
 *    holds and pushes each one's next_attempt_at out by the claim timeout.
 * 2. record: re-reads the row under a lock and stores the result; a row no
 *    longer PENDING is left alone (Notification is idempotent on the event ID).
 */
@Service
public class ActivationNotificationOutboxStore {

    private final CandidateActivationOutboxRepository repository;
    private final NotificationRelayProperties properties;

    public ActivationNotificationOutboxStore(CandidateActivationOutboxRepository repository,
                                             NotificationRelayProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional
    public List<ClaimedNotificationEvent> claimDue(OffsetDateTime now) {
        List<CandidateActivationOutboxEvent> due = repository.lockDuePending(now, properties.batchSize());
        OffsetDateTime claimedUntil = now.plus(properties.claimTimeout());
        return due.stream().map(event -> {
            event.claimUntil(claimedUntil);
            return new ClaimedNotificationEvent(event.getId(), event.getTenantId(), event.getUserId(),
                    event.getNotificationType(), event.getLinkRef(), event.getPayload(), event.getAttempts());
        }).toList();
    }

    /** @return the status the row ended in, or null if it no longer exists */
    @Transactional
    public NotificationOutboxStatus record(UUID eventId, NotificationDeliveryResult result, OffsetDateTime now) {
        CandidateActivationOutboxEvent event = repository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getStatus() != NotificationOutboxStatus.PENDING) {
            return event == null ? null : event.getStatus();
        }
        switch (result.kind()) {
            case DELIVERED -> event.markDelivered(now);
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
