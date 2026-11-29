package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ClaimedNotificationEvent;
import com.handigital.talenthiring.offerservice.client.NotificationDeliveryResult;
import com.handigital.talenthiring.offerservice.config.NotificationRelayProperties;
import com.handigital.talenthiring.offerservice.entity.OfferNotificationOutboxEvent;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxStatus;
import com.handigital.talenthiring.offerservice.repository.OfferNotificationOutboxRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * The notification relay's two short database transactions — the same
 * pattern as OfferOutboxStore, on offer_notification_outbox. Delivery itself
 * happens between them, with no transaction or row lock held.
 *
 * 1. claimDue: FOR UPDATE SKIP LOCKED picks due PENDING rows no other worker
 *    holds, then pushes each row's next_attempt_at out by the claim timeout
 *    and commits — so after commit no other worker sees it as due. If this
 *    worker dies mid-delivery, the row simply becomes due again.
 * 2. record: re-reads the row under a lock and stores the result. A row that
 *    is no longer PENDING is left alone; Notification Service is idempotent
 *    on the event ID either way.
 */
@Service
public class NotificationOutboxStore {

    private final OfferNotificationOutboxRepository repository;
    private final NotificationRelayProperties properties;

    public NotificationOutboxStore(OfferNotificationOutboxRepository repository,
                                   NotificationRelayProperties properties) {
        this.repository = repository;
        this.properties = properties;
    }

    @Transactional
    public List<ClaimedNotificationEvent> claimDue(OffsetDateTime now) {
        List<OfferNotificationOutboxEvent> due = repository.lockDuePending(now, properties.batchSize());
        OffsetDateTime claimedUntil = now.plus(properties.claimTimeout());
        return due.stream().map(event -> {
            event.claimUntil(claimedUntil);
            return new ClaimedNotificationEvent(event.getId(), event.getTenantId(), event.getOfferId(),
                    event.getNotificationType(), event.getLinkRef(), event.getPayload(), event.getAttempts());
        }).toList();
    }

    /** @return the status the row ended in, or null if it no longer exists */
    @Transactional
    public OfferOutboxStatus record(UUID eventId, NotificationDeliveryResult result, OffsetDateTime now) {
        OfferNotificationOutboxEvent event = repository.findByIdForUpdate(eventId).orElse(null);
        if (event == null || event.getStatus() != OfferOutboxStatus.PENDING) {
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
