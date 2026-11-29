package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ApplicationPanelOutcomeClient;
import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.interviewservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus;
import com.handigital.talenthiring.interviewservice.security.ServiceTokenIssuer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;

/**
 * Delivers committed panel outcomes from interview_outbox to Application Service.
 *
 * Runs on a fixed delay when interview.outbox.relay.enabled=true. Each run claims
 * due events (short transaction), delivers each one over HTTP with no transaction
 * held, then records the result (short transaction). With no signing key it claims
 * nothing, so events simply wait. An unexpected exception affects only its own event:
 * a delivery error becomes a retry, and a result that cannot be recorded leaves the
 * claim to expire. The rest of the batch carries on.
 *
 * Reads only the claimed outbox row: it never loads the interview, so a retry
 * cannot pick up data that changed after the event was written.
 *
 * Logs IDs, HTTP status and attempt counts only, never a token or header.
 */
@Component
public class InterviewPanelOutcomeRelay {

    private static final Logger log = LoggerFactory.getLogger(InterviewPanelOutcomeRelay.class);
    private static final ZoneId PROJECT_ZONE = ZoneId.of("Asia/Kolkata");

    public record RunSummary(int claimed, int delivered, int satisfied, int retrying, int failed, int ignored) {
    }

    private final InterviewOutboxStore store;
    private final ApplicationPanelOutcomeClient client;
    private final ServiceTokenIssuer tokenIssuer;

    public InterviewPanelOutcomeRelay(InterviewOutboxStore store,
                                      ApplicationPanelOutcomeClient client,
                                      ServiceTokenIssuer tokenIssuer,
                                      OutboxRelayProperties properties,
                                      @Value("${application-service.connect-timeout}") Duration connectTimeout,
                                      @Value("${application-service.read-timeout}") Duration readTimeout) {
        properties.requireLeaseCoversBatch(connectTimeout, readTimeout);
        this.store = store;
        this.client = client;
        this.tokenIssuer = tokenIssuer;
    }

    @Scheduled(fixedDelayString = "${interview.outbox.relay.interval}",
            initialDelayString = "${interview.outbox.relay.initial-delay}")
    public void scheduledRun() {
        try {
            runOnce(OffsetDateTime.now(PROJECT_ZONE));
        } catch (RuntimeException exception) {
            // Keep the schedule alive; the next run retries everything still due.
            log.error("Panel outcome relay run failed: {}", exception.getClass().getSimpleName(), exception);
        }
    }

    public RunSummary runOnce(OffsetDateTime now) {
        if (!tokenIssuer.canSign()) {
            return new RunSummary(0, 0, 0, 0, 0, 0);
        }
        List<ClaimedOutboxEvent> claimed = store.claimDue(now);
        int delivered = 0;
        int satisfied = 0;
        int retrying = 0;
        int failed = 0;
        int ignored = 0;
        for (ClaimedOutboxEvent event : claimed) {
            OutcomeDeliveryResult result = deliver(event);
            InterviewOutboxStore.Recorded recorded;
            try {
                recorded = store.record(event, result, OffsetDateTime.now(PROJECT_ZONE));
            } catch (RuntimeException exception) {
                log.error("Panel outcome result could not be recorded: eventId={} error={}",
                        event.id(), exception.getClass().getSimpleName(), exception);
                ignored++;
                continue;
            }
            int attempt = event.attempts() + 1;
            if (!recorded.stored()) {
                ignored++;
            } else if (recorded.status() == InterviewOutboxStatus.ALREADY_SATISFIED) {
                satisfied++;
                log.info("Panel outcome already satisfied, not applied by this event: eventId={} interviewId={} applicationId={} attempt={}",
                        event.id(), event.interviewId(), event.applicationId(), attempt);
            } else if (recorded.status() == InterviewOutboxStatus.DELIVERED) {
                delivered++;
                log.info("Panel outcome delivered: eventId={} interviewId={} applicationId={} attempt={}",
                        event.id(), event.interviewId(), event.applicationId(), attempt);
            } else if (recorded.status() == InterviewOutboxStatus.FAILED) {
                failed++;
                log.error("Panel outcome FAILED (needs attention): eventId={} interviewId={} applicationId={} attempt={} error={}",
                        event.id(), event.interviewId(), event.applicationId(), attempt, result.safeError());
            } else {
                retrying++;
                log.warn("Panel outcome delivery will be retried: eventId={} interviewId={} applicationId={} attempt={} error={}",
                        event.id(), event.interviewId(), event.applicationId(), attempt, result.safeError());
            }
        }
        return new RunSummary(claimed.size(), delivered, satisfied, retrying, failed, ignored);
    }

    private OutcomeDeliveryResult deliver(ClaimedOutboxEvent event) {
        try {
            return client.deliver(event);
        } catch (RuntimeException exception) {
            log.error("Panel outcome delivery error: eventId={} error={}",
                    event.id(), exception.getClass().getSimpleName(), exception);
            return OutcomeDeliveryResult.retry("delivery error (" + exception.getClass().getSimpleName() + ")");
        }
    }
}
