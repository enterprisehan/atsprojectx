package com.handigital.talenthiring.offerservice.service;

import com.handigital.talenthiring.offerservice.client.ApplicationOutcomeClient;
import com.handigital.talenthiring.offerservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.offerservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.offerservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.offerservice.entity.OfferOutboxStatus;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Delivers committed offer outcomes from offer_outbox to Application Service.
 *
 * Runs on a fixed delay when offer.outbox.relay.enabled=true. Each run claims
 * due events (short transaction), delivers each one over HTTP with no
 * transaction held, then records the result (short transaction). Safe with
 * several Offer Service instances: SKIP LOCKED plus the claim timeout keep two
 * workers off the same event, and Application Service is idempotent anyway.
 *
 * Logs IDs, HTTP status and attempt counts only — never a token or header.
 */
@Component
public class OfferOutcomeRelay {

    private static final Logger log = LoggerFactory.getLogger(OfferOutcomeRelay.class);

    public record RunSummary(int claimed, int delivered, int retrying, int failed) {
    }

    private final OfferOutboxStore store;
    private final ApplicationOutcomeClient client;

    public OfferOutcomeRelay(OfferOutboxStore store,
            ApplicationOutcomeClient client,
            OutboxRelayProperties properties,
            @Value("${application-service.connect-timeout}") Duration connectTimeout,
            @Value("${application-service.read-timeout}") Duration readTimeout) {
        if (properties.claimTimeout().compareTo(connectTimeout.plus(readTimeout)) <= 0) {
            throw new IllegalStateException("offer.outbox.relay.claim-timeout must exceed the Application Service "
                    + "connect + read timeouts, or a slow delivery could be claimed twice");
        }
        this.store = store;
        this.client = client;
    }

    @Scheduled(fixedDelayString = "${offer.outbox.relay.interval}", initialDelayString = "${offer.outbox.relay.initial-delay}")
    public void scheduledRun() {
        try {
            runOnce(OffsetDateTime.now(OfferService.PROJECT_ZONE));
        } catch (RuntimeException exception) {
            // Keep the schedule alive; the next run retries everything still due.
            log.error("Offer outcome relay run failed: {}", exception.getClass().getSimpleName(), exception);
        }
    }

    public RunSummary runOnce(OffsetDateTime now) {
        List<ClaimedOutboxEvent> claimed = store.claimDue(now);
        int delivered = 0;
        int retrying = 0;
        int failed = 0;
        for (ClaimedOutboxEvent event : claimed) {
            MDC.put("correlationId", event.id().toString());
            try {
                OutcomeDeliveryResult result = client.deliver(event);
                OfferOutboxStatus status = store.record(event.id(), result, OffsetDateTime.now(OfferService.PROJECT_ZONE));
                int attempt = event.attempts() + 1;
                if (status == OfferOutboxStatus.DELIVERED) {
                    delivered++;
                    log.info("Offer outcome delivered: eventId={} offerId={} applicationId={} attempt={}",
                            event.id(), event.offerId(), event.applicationId(), attempt);
                } else if (status == OfferOutboxStatus.FAILED) {
                    failed++;
                    log.error(
                            "Offer outcome FAILED (needs attention): eventId={} offerId={} applicationId={} attempt={} error={}",
                            event.id(), event.offerId(), event.applicationId(), attempt, result.safeError());
                } else {
                    retrying++;
                    log.warn(
                            "Offer outcome delivery will be retried: eventId={} offerId={} applicationId={} attempt={} error={}",
                            event.id(), event.offerId(), event.applicationId(), attempt, result.safeError());
                }
            } finally {
                MDC.remove("correlationId");
            }
        }
        return new RunSummary(claimed.size(), delivered, retrying, failed);
    }
}
