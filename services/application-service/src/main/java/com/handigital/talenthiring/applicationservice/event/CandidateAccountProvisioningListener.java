package com.handigital.talenthiring.applicationservice.event;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.entity.CandidateAccountProvisioningEvent;
import com.handigital.talenthiring.applicationservice.repository.ApplicationRepository;
import com.handigital.talenthiring.applicationservice.repository.CandidateAccountProvisioningOutboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.Set;
import java.util.UUID;

/**
 * Queues candidate-account provisioning when an application reaches a
 * qualifying status (SCREENING_SELECTED, SELECTED) — Candidate Lifecycle Step 4.
 *
 * Runs synchronously INSIDE the status change's transaction (MANDATORY): the
 * status change and its provisioning outbox row commit or roll back together.
 * Nothing calls another service here; CandidateAccountProvisioningRelay
 * delivers the row to auth-service later, with retries. So an unavailable
 * auth-service or candidate-service can neither block the recruiter's status
 * change nor lose the request, and no staff token is ever reused for it.
 */
@Component
public class CandidateAccountProvisioningListener {

    private static final Logger log = LoggerFactory.getLogger(CandidateAccountProvisioningListener.class);

    static final Set<String> QUALIFYING_STATUSES = Set.of("SCREENING_SELECTED", "SELECTED");

    private final ApplicationRepository applicationRepository;
    private final CandidateAccountProvisioningOutboxRepository outboxRepository;

    public CandidateAccountProvisioningListener(ApplicationRepository applicationRepository,
                                                CandidateAccountProvisioningOutboxRepository outboxRepository) {
        this.applicationRepository = applicationRepository;
        this.outboxRepository = outboxRepository;
    }

    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void onApplicationStatusChanged(ApplicationStatusChangedEvent event) {
        if (event == null || event.toStatus() == null || !QUALIFYING_STATUSES.contains(event.toStatus())) {
            return;
        }

        Application application = applicationRepository.findByIdAndTenantId(event.applicationId(), event.tenantId())
                .orElseThrow(() -> new IllegalStateException(
                        "Application " + event.applicationId() + " vanished inside its own status change"));
        if (application.getCandidateId() == null || application.getCandidateId() <= 0) {
            throw new IllegalStateException("Application " + application.getId() + " has no candidateId");
        }

        int changed = outboxRepository.enqueue(UUID.randomUUID(), application.getTenantId(), application.getId(),
                application.getCandidateId(), CandidateAccountProvisioningEvent.EVENT_TYPE,
                CandidateAccountProvisioningEvent.EVENT_VERSION, event.toStatus(), OffsetDateTime.now());

        if (changed == 1) {
            log.info("Candidate account provisioning queued: applicationId={} candidateId={} trigger={} tenant={}",
                    application.getId(), application.getCandidateId(), event.toStatus(), application.getTenantId());
        } else {
            log.debug("Candidate account provisioning already queued or delivered for applicationId={}",
                    application.getId());
        }
    }
}
