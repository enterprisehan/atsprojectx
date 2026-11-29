package com.handigital.talenthiring.applicationservice.service;

import com.handigital.talenthiring.applicationservice.client.CandidateAccountProvisioningClient;
import com.handigital.talenthiring.applicationservice.client.ProvisioningAttemptResult;
import com.handigital.talenthiring.applicationservice.config.ProvisioningRelayProperties;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent.Status;
import com.handigital.talenthiring.applicationservice.service.ProvisioningOutboxStore.ClaimedProvisioning;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Delivers queued candidate-account provisioning requests (Candidate Lifecycle
 * Step 4). Each run claims due events (short transaction), makes each attempt
 * with no transaction held (CandidateAccountProvisioningClient), then records
 * the result (short transaction). Safe with several instances: SKIP LOCKED and
 * the claim timeout keep workers off the same row, and auth-service is
 * idempotent on the event ID as the final defence.
 *
 * Outcomes are durable on the row (status, attempts, next attempt, last safe
 * error) and logged with identifiers only — applicationId, candidateId,
 * eventId — never a name, email, token or response body. A FAILED event is
 * logged at ERROR for operators.
 */
@Component
public class CandidateAccountProvisioningRelay {

    private static final Logger log = LoggerFactory.getLogger(CandidateAccountProvisioningRelay.class);

    public record RunSummary(int claimed, int delivered, int retrying, int failed) {
    }

    private final ProvisioningOutboxStore store;
    private final CandidateAccountProvisioningClient client;

    public CandidateAccountProvisioningRelay(ProvisioningOutboxStore store,
                                             CandidateAccountProvisioningClient client,
                                             ProvisioningRelayProperties properties,
                                             @Value("${application.account-provisioning.connect-timeout:2s}") Duration connectTimeout,
                                             @Value("${application.account-provisioning.read-timeout:5s}") Duration readTimeout) {
        // One attempt makes two calls; the claim must outlast both or a slow attempt could be claimed twice.
        if (properties.claimTimeout().compareTo(connectTimeout.plus(readTimeout).multipliedBy(2)) <= 0) {
            throw new IllegalStateException("application.account-provisioning.relay.claim-timeout must exceed "
                    + "2 x (connect + read timeout)");
        }
        this.store = store;
        this.client = client;
    }

    public RunSummary runOnce(OffsetDateTime now) {
        List<ClaimedProvisioning> claimed = store.claimDue(now);
        int delivered = 0;
        int retrying = 0;
        int failed = 0;
        for (ClaimedProvisioning event : claimed) {
            MDC.put("correlationId", event.eventId().toString());
            try {
                ProvisioningAttemptResult result = client.provision(event.eventId(), event.tenantId(), event.candidateId());
                Status status = store.record(event.eventId(), result, OffsetDateTime.now());
                int attempt = event.attempts() + 1;
                if (status == Status.DELIVERED) {
                    delivered++;
                    log.info("Candidate account provisioned: eventId={} applicationId={} candidateId={} outcome={} attempt={}",
                            event.eventId(), event.applicationId(), event.candidateId(), result.outcome(), attempt);
                } else if (status == Status.FAILED) {
                    failed++;
                    log.error("Candidate account provisioning FAILED (needs attention): eventId={} applicationId={} "
                                    + "candidateId={} attempt={} error={}",
                            event.eventId(), event.applicationId(), event.candidateId(), attempt, result.safeError());
                } else {
                    retrying++;
                    log.warn("Candidate account provisioning will be retried: eventId={} applicationId={} candidateId={} "
                                    + "attempt={} error={}",
                            event.eventId(), event.applicationId(), event.candidateId(), attempt, result.safeError());
                }
            } finally {
                MDC.remove("correlationId");
            }
        }
        return new RunSummary(claimed.size(), delivered, retrying, failed);
    }
}
