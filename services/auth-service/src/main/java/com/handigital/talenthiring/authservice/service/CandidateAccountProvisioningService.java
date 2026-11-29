package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.dto.ProvisionCandidateRequest;
import com.handigital.talenthiring.authservice.dto.ProvisionCandidateResponse;
import com.handigital.talenthiring.authservice.entity.CandidateProvisioningEvent;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.repository.CandidateProvisioningEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Service-to-service candidate provisioning with event-level idempotency
 * (Candidate Lifecycle Step 4). Wraps CandidateActivationService's existing,
 * tenant-trusted provisioning — every Step 1–3 rule still applies unchanged.
 *
 * The first delivery of an eventId claims it (V9) in the same transaction as
 * the provisioning and records the outcome. Any later delivery of that eventId
 * — a retry after a lost response, a restart, a concurrent duplicate — gets
 * the recorded outcome back without provisioning again, so it cannot create
 * an account, issue an activation token or queue an activation email. The
 * same eventId for a different candidate or tenant is a permanent conflict.
 * If provisioning fails the claim rolls back with it.
 */
@Service
public class CandidateAccountProvisioningService {

    private static final Logger log = LoggerFactory.getLogger(CandidateAccountProvisioningService.class);

    public static final String EVENT_CONFLICT_CODE = "PROVISIONING_EVENT_CONFLICT";

    /** The internal provisioning outcome; never carries the email or username. */
    public record Result(String status, Integer userId, boolean tokenGenerated, boolean replayed) {
    }

    private final CandidateProvisioningEventRepository eventRepository;
    private final CandidateActivationService activationService;

    public CandidateAccountProvisioningService(CandidateProvisioningEventRepository eventRepository,
                                               CandidateActivationService activationService) {
        this.eventRepository = eventRepository;
        this.activationService = activationService;
    }

    @Transactional
    public Result provision(String sourceService, String tenantId, UUID eventId, Integer candidateId,
                            String email, String name) {
        if (eventId == null) {
            throw new BadRequestException("eventId is required");
        }
        if (candidateId == null || candidateId <= 0) {
            throw new BadRequestException("A valid candidateId is required for provisioning");
        }

        OffsetDateTime now = OffsetDateTime.now();
        if (eventRepository.claim(eventId, tenantId, sourceService, candidateId, now) == 0) {
            CandidateProvisioningEvent previous = eventRepository.findById(eventId)
                    .orElseThrow(() -> new IllegalStateException("Claimed provisioning event vanished"));
            if (!previous.getTenantId().equals(tenantId) || !previous.getSourceService().equals(sourceService)
                    || !previous.getCandidateId().equals(candidateId) || previous.getOutcome() == null) {
                log.warn("Provisioning event {} refused: it was already used for a different request (tenant={})",
                        eventId, tenantId);
                throw new ConflictException(EVENT_CONFLICT_CODE, "This provisioning event was already used for a different request.");
            }
            log.info("Provisioning event {} replayed: outcome={} userId={} tenant={}",
                    eventId, previous.getOutcome(), previous.getUserId(), tenantId);
            return new Result(previous.getOutcome(), previous.getUserId(), false, true);
        }

        ProvisionCandidateResponse response = activationService.provisionCandidate(
                new ProvisionCandidateRequest(candidateId, email, name, tenantId), tenantId);

        CandidateProvisioningEvent claimed = eventRepository.findById(eventId)
                .orElseThrow(() -> new IllegalStateException("Claimed provisioning event vanished"));
        claimed.complete(response.userId(), response.status(), now);
        eventRepository.save(claimed);

        log.info("Provisioning event {} processed: outcome={} userId={} candidateId={} tenant={}",
                eventId, response.status(), response.userId(), candidateId, tenantId);
        return new Result(response.status(), response.userId(), response.tokenGenerated(), false);
    }
}
