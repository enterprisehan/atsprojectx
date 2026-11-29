package com.handigital.talenthiring.interviewservice.service;

import com.handigital.talenthiring.interviewservice.client.ClaimedOutboxEvent;
import com.handigital.talenthiring.interviewservice.client.OutcomeDeliveryResult;
import com.handigital.talenthiring.interviewservice.config.OutboxRelayProperties;
import com.handigital.talenthiring.interviewservice.entity.Interview;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxEvent;
import com.handigital.talenthiring.interviewservice.entity.InterviewOutboxStatus;
import com.handigital.talenthiring.interviewservice.exception.InterviewNotFoundException;
import com.handigital.talenthiring.interviewservice.exception.PanelOutcomeConflictException;
import com.handigital.talenthiring.interviewservice.repository.InterviewFeedbackRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewOutboxRepository;
import com.handigital.talenthiring.interviewservice.repository.InterviewRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The outbox's short database transactions. Delivery itself happens between
 * claimDue and record, with no transaction or row lock held.
 *
 * <p>next_attempt_at is the single due time and lease deadline:
 * <ol>
 *   <li>claimDue: FOR UPDATE SKIP LOCKED picks due PENDING rows no other worker
 *       holds, pushes each row's next_attempt_at out by the claim timeout, stamps
 *       claimed_at and commits, all before any HTTP call. If this worker then
 *       dies, nothing needs cleaning up: the row becomes due again at the deadline,
 *       and the crash has not used up an attempt.</li>
 *   <li>record: re-reads the row under a lock and stores the result.</li>
 * </ol>
 *
 * <p>claimed_at fences a worker that overran its lease. Once a later claim or a
 * manual retry has changed the row's claimed_at, the earlier worker can no longer
 * reschedule or fail the row. It may still mark the row DELIVERED, but only with
 * Application Service's confirmation that it applied, or had already applied, this
 * exact event ID on this exact application, because that is a fact about the event
 * rather than about the lease. Anything less from a stale worker is ignored, and the
 * later claim decides.
 *
 * <p>A due row that still has a claimed_at was abandoned: its last claim ended with
 * no recorded result. Such a suspect is claimed alone, ahead of the normal batch, so
 * if it takes the worker down again it is the only row affected and the only one
 * blamed. After max-abandoned-claims in a row it is marked FAILED instead of being
 * sent again.
 */
@Service
public class InterviewOutboxStore {

    private static final Logger log = LoggerFactory.getLogger(InterviewOutboxStore.class);

    /** The status the row ended in, and whether this result was stored. Status is null if the row no longer exists. */
    public record Recorded(InterviewOutboxStatus status, boolean stored) {
    }

    private final InterviewOutboxRepository repository;
    private final InterviewRepository interviewRepository;
    private final InterviewFeedbackRepository feedbackRepository;
    private final InterviewPanelOutcomeEvents events;
    private final OutboxRelayProperties properties;

    public InterviewOutboxStore(InterviewOutboxRepository repository,
                                InterviewRepository interviewRepository,
                                InterviewFeedbackRepository feedbackRepository,
                                InterviewPanelOutcomeEvents events,
                                OutboxRelayProperties properties) {
        this.repository = repository;
        this.interviewRepository = interviewRepository;
        this.feedbackRepository = feedbackRepository;
        this.events = events;
        this.properties = properties;
    }

    /**
     * Closes the panel and writes its event, if the panel is still open. The
     * conditional update takes the interview's row lock: a concurrent first
     * submission waits, then finds the panel closed and writes nothing. If this
     * transaction rolls back, that one becomes the first instead, so no event is
     * lost and none is doubled.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean closePanelAndEnqueue(Interview interview, String action, OffsetDateTime now) {
        if (interviewRepository.closePanelIfOpen(interview.getId(), interview.getTenantId(), now) != 1) {
            return false;
        }
        return repository.insertIfAbsent(events.panelCompleted(interview, action, now)) == 1;
    }

    @Transactional
    public List<ClaimedOutboxEvent> claimDue(OffsetDateTime now) {
        // PostgreSQL keeps microseconds, so the token must survive the round trip unchanged.
        OffsetDateTime claimedAt = now.truncatedTo(ChronoUnit.MICROS);
        OffsetDateTime claimedUntil = claimedAt.plus(properties.claimTimeout());

        for (int checked = 0; checked < properties.batchSize(); checked++) {
            Optional<InterviewOutboxEvent> suspect = repository.lockDueSuspect(now);
            if (suspect.isEmpty()) {
                break;
            }
            InterviewOutboxEvent event = suspect.get();
            int abandoned = event.recordAbandonedClaim();
            if (abandoned < properties.maxAbandonedClaims()) {
                log.warn("Reclaiming panel outcome abandoned by an earlier worker: eventId={} claimedAt={} abandonedClaims={}",
                        event.getId(), event.getClaimedAt(), abandoned);
                return List.of(claim(event, claimedAt, claimedUntil));
            }
            event.markFailedAfterAbandonedClaims("abandoned by " + abandoned + " workers in a row; not sent again");
            log.error("Panel outcome FAILED (needs attention): eventId={} interviewId={} applicationId={} abandonedClaims={}",
                    event.getId(), event.getInterviewId(), event.getApplicationId(), abandoned);
            repository.flush();
        }

        return repository.lockDuePending(now, properties.batchSize()).stream()
                .map(event -> claim(event, claimedAt, claimedUntil))
                .toList();
    }

    private static ClaimedOutboxEvent claim(InterviewOutboxEvent event, OffsetDateTime claimedAt, OffsetDateTime until) {
        event.claim(claimedAt, until);
        return new ClaimedOutboxEvent(event.getId(), event.getTenantId(), event.getInterviewId(),
                event.getApplicationId(), event.getEventType(), event.getPayload(), event.getAttempts(), claimedAt);
    }

    @Transactional
    public Recorded record(ClaimedOutboxEvent claim, OutcomeDeliveryResult result, OffsetDateTime now) {
        InterviewOutboxEvent event = repository.findByIdForUpdate(claim.id()).orElse(null);
        if (event == null) {
            return new Recorded(null, false);
        }
        boolean confirmedThisEvent = result.kind() == OutcomeDeliveryResult.Kind.CONFIRMED
                && event.getId().equals(result.confirmedEventId())
                && event.getApplicationId().equals(result.confirmedApplicationId());
        if (event.getStatus() == InterviewOutboxStatus.ALREADY_SATISFIED && confirmedThisEvent) {
            // This event was applied after all, so the row must say so. Rare: a worker
            // overran its lease, and the application returned to a source status meanwhile.
            log.warn("Late confirmation upgrades panel outcome to DELIVERED: eventId={} interviewId={} applicationId={}",
                    event.getId(), event.getInterviewId(), event.getApplicationId());
            event.markDelivered(now);
            return new Recorded(event.getStatus(), true);
        }
        if (event.getStatus() != InterviewOutboxStatus.PENDING) {
            return new Recorded(event.getStatus(), false);
        }
        boolean stale = event.getClaimedAt() == null || !event.getClaimedAt().isEqual(claim.claimedAt());

        if (stale && !confirmedThisEvent) {
            log.info("Ignoring a stale panel-outcome result: eventId={} kind={}", event.getId(), result.kind());
            return new Recorded(event.getStatus(), false);
        }
        switch (result.kind()) {
            case CONFIRMED -> {
                if (confirmedThisEvent) {
                    event.markDelivered(now);
                } else {
                    retryOrFail(event, "confirmation names another event or application", now);
                }
            }
            case SATISFIED_OTHERWISE -> event.markAlreadySatisfied(now);
            case PERMANENT -> event.markFailed(result.safeError());
            case RETRY -> retryOrFail(event, result.safeError(), now);
        }
        return new Recorded(event.getStatus(), true);
    }

    private void retryOrFail(InterviewOutboxEvent event, String safeError, OffsetDateTime now) {
        int attemptsMade = event.getAttempts() + 1;
        if (attemptsMade >= properties.maxAttempts()) {
            event.markFailed("gave up after " + attemptsMade + " attempts; last: " + safeError);
        } else {
            event.scheduleRetry(safeError, now.plus(properties.backoffAfter(attemptsMade)));
        }
    }

    /**
     * The retry endpoint. Requeues a FAILED event with its identity and payload
     * unchanged, or creates the event for an open panel that has feedback and no
     * event yet (an interview left over with only FAILED feedback rows). A panel
     * closed by the V5 backfill has already delivered, so it gets nothing.
     */
    @Transactional
    public InterviewOutboxEvent requeueOrCreate(String tenantId, UUID interviewId, OffsetDateTime now) {
        Optional<InterviewOutboxEvent> existing = repository.findByTenantIdAndInterviewIdForUpdate(tenantId, interviewId);
        if (existing.isPresent()) {
            return requeue(existing.get(), now);
        }
        Interview interview = interviewRepository.findByIdAndTenantId(interviewId, tenantId)
                .orElseThrow(() -> new InterviewNotFoundException("Interview " + interviewId + " was not found."));
        String action = InterviewFeedbackService.determineFeedbackAction(interview.getRound());
        if (action == null) {
            throw new PanelOutcomeConflictException(PanelOutcomeConflictException.NOT_APPLICABLE,
                    "This interview's round has no application status to report.");
        }
        if (interview.getPanelClosedAt() != null) {
            throw new PanelOutcomeConflictException(PanelOutcomeConflictException.ALREADY_ADVANCED,
                    "This interview's panel already moved the application.");
        }
        if (!feedbackRepository.existsByTenantIdAndInterviewId(tenantId, interviewId)) {
            throw new PanelOutcomeConflictException(PanelOutcomeConflictException.NO_FEEDBACK,
                    "This interview has no feedback yet.");
        }
        if (!closePanelAndEnqueue(interview, action, now)) {
            throw new PanelOutcomeConflictException(PanelOutcomeConflictException.ALREADY_PENDING,
                    "Another request has just started this interview's panel outcome.");
        }
        return repository.findByTenantIdAndInterviewId(tenantId, interviewId).orElseThrow();
    }

    private static InterviewOutboxEvent requeue(InterviewOutboxEvent event, OffsetDateTime now) {
        switch (event.getStatus()) {
            case PENDING -> throw new PanelOutcomeConflictException(PanelOutcomeConflictException.ALREADY_PENDING,
                    "This interview's panel outcome is already waiting for delivery.");
            case DELIVERED -> throw new PanelOutcomeConflictException(PanelOutcomeConflictException.ALREADY_DELIVERED,
                    "This interview's panel outcome has already been delivered.");
            case ALREADY_SATISFIED -> throw new PanelOutcomeConflictException(PanelOutcomeConflictException.ALREADY_SATISFIED,
                    "The application reached this step another way, so this panel outcome will not be sent again.");
            case FAILED -> event.requeue(now);
        }
        return event;
    }
}
