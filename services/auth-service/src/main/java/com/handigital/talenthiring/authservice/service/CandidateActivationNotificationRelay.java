package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.client.ClaimedNotificationEvent;
import com.handigital.talenthiring.authservice.client.NotificationDeliveryResult;
import com.handigital.talenthiring.authservice.client.NotificationServiceClient;
import com.handigital.talenthiring.authservice.config.NotificationRelayProperties;
import com.handigital.talenthiring.authservice.entity.NotificationOutboxStatus;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Hands queued activation notifications to Notification Service. Each run
 * claims due events (short transaction), delivers each over HTTP with no
 * transaction held, then records the result (short transaction). Safe with
 * several Auth instances: SKIP LOCKED plus the claim timeout keep workers off
 * the same row, and Notification Service is idempotent on the event ID.
 *
 * It only relays — no rendering, no link resolution. Email delivery, its
 * attempts and provider failures belong to Notification Service. Logs IDs,
 * outcome and attempt counts only.
 */
@Component
public class CandidateActivationNotificationRelay {

    private static final Logger log = LoggerFactory.getLogger(CandidateActivationNotificationRelay.class);

    public record RunSummary(int claimed, int delivered, int retrying, int failed) {
    }

    private final ActivationNotificationOutboxStore store;
    private final NotificationServiceClient client;

    public CandidateActivationNotificationRelay(ActivationNotificationOutboxStore store,
                                                NotificationServiceClient client,
                                                NotificationRelayProperties properties,
                                                @Value("${notification-service.connect-timeout:2s}") Duration connectTimeout,
                                                @Value("${notification-service.read-timeout:5s}") Duration readTimeout) {
        if (properties.claimTimeout().compareTo(connectTimeout.plus(readTimeout)) <= 0) {
            throw new IllegalStateException("auth.notification-outbox.relay.claim-timeout must exceed the Notification "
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
                NotificationOutboxStatus status = store.record(event.id(), result, OffsetDateTime.now());
                int attempt = event.attempts() + 1;
                if (status == NotificationOutboxStatus.DELIVERED) {
                    delivered++;
                    log.info("Activation notification handed off: eventId={} userId={} attempt={}",
                            event.id(), event.userId(), attempt);
                } else if (status == NotificationOutboxStatus.FAILED) {
                    failed++;
                    log.error("Activation notification FAILED (needs attention): eventId={} userId={} attempt={} error={}",
                            event.id(), event.userId(), attempt, result.safeError());
                } else {
                    retrying++;
                    log.warn("Activation notification hand-off will be retried: eventId={} userId={} attempt={} error={}",
                            event.id(), event.userId(), attempt, result.safeError());
                }
            } finally {
                MDC.remove("correlationId");
            }
        }
        return new RunSummary(claimed.size(), delivered, retrying, failed);
    }
}
