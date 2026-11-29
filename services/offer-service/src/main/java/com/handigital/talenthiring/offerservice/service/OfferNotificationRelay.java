package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ClaimedNotificationEvent;
import com.handigital.talenthiring.offerservice.client.NotificationDeliveryResult;
import com.handigital.talenthiring.offerservice.client.NotificationServiceClient;
import com.handigital.talenthiring.offerservice.config.NotificationRelayProperties;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxStatus;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Delivers queued notification events from offer_notification_outbox to
 * Notification Service. Separate from — and never touching — the
 * offer-outcome relay to Application Service.
 *
 * Each run claims due events (short transaction), delivers each one over HTTP
 * with no transaction held, then records the result (short transaction).
 * Safe with several Offer Service instances: SKIP LOCKED plus the claim
 * timeout keep two workers off the same event, and Notification Service is
 * idempotent on the event ID anyway. Run on a schedule by
 * NotificationRelayScheduler, or directly (tests).
 *
 * It only relays: no rendering, no secure-link resolution, no review-token
 * signing, no other service called. Logs IDs, outcome and attempt counts
 * only — never a token, header, payload, address or link reference.
 */
@Component
public class OfferNotificationRelay {

    private static final Logger log = LoggerFactory.getLogger(OfferNotificationRelay.class);

    public record RunSummary(int claimed, int delivered, int retrying, int failed) {
    }

    private final NotificationOutboxStore store;
    private final NotificationServiceClient client;

    public OfferNotificationRelay(NotificationOutboxStore store,
                                  NotificationServiceClient client,
                                  NotificationRelayProperties properties,
                                  @Value("${notification-service.connect-timeout}") Duration connectTimeout,
                                  @Value("${notification-service.read-timeout}") Duration readTimeout) {
        if (properties.claimTimeout().compareTo(connectTimeout.plus(readTimeout)) <= 0) {
            throw new IllegalStateException("offer.notification-outbox.relay.claim-timeout must exceed the Notification "
                    + "Service connect + read timeouts, or a slow delivery could be claimed twice");
        }
        this.store = store;
        this.client = client;
    }

    public RunSummary runOnce(OffsetDateTime now) {
        List<ClaimedNotificationEvent> claimed = store.claimDue(now);
        int delivered = 0;
        int retrying = 0;
        int failed = 0;
        for (ClaimedNotificationEvent event : claimed) {
            MDC.put("correlationId", event.id().toString());
            try {
                NotificationDeliveryResult result = client.deliver(event);
                OfferOutboxStatus status = store.record(event.id(), result, OffsetDateTime.now(OfferService.PROJECT_ZONE));
                int attempt = event.attempts() + 1;
                if (status == OfferOutboxStatus.DELIVERED) {
                    delivered++;
                    log.info("Offer notification delivered: eventId={} offerId={} type={} attempt={}",
                            event.id(), event.offerId(), event.notificationType(), attempt);
                } else if (status == OfferOutboxStatus.FAILED) {
                    failed++;
                    log.error("Offer notification FAILED (needs attention): eventId={} offerId={} type={} attempt={} error={}",
                            event.id(), event.offerId(), event.notificationType(), attempt, result.safeError());
                } else {
                    retrying++;
                    log.warn("Offer notification delivery will be retried: eventId={} offerId={} type={} attempt={} error={}",
                            event.id(), event.offerId(), event.notificationType(), attempt, result.safeError());
                }
            } finally {
                MDC.remove("correlationId");
            }
        }
        return new RunSummary(claimed.size(), delivered, retrying, failed);
    }
}
