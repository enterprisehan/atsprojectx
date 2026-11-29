package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.config.DispatchRetryProperties;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttempt;
import com.handigital.talenthiring.notificationservice.entity.DeliveryAttemptStatus;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.mapper.DeliveryRequestMapper;
import com.handigital.talenthiring.notificationservice.provider.ChannelProvider;
import com.handigital.talenthiring.notificationservice.provider.DeliveryRequest;
import com.handigital.talenthiring.notificationservice.provider.ProviderResult;
import com.handigital.talenthiring.notificationservice.repository.DeliveryAttemptRepository;
import com.handigital.talenthiring.notificationservice.repository.NotificationClaimRepository;
import com.handigital.talenthiring.notificationservice.repository.NotificationClaimRepository.Claimed;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.securelink.SecureLinkException;
import com.handigital.talenthiring.notificationservice.template.TemplateException;
import org.slf4j.Logger;
import org.slf4j.MDC;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * Delivers due notifications through the configured ChannelProvider, with
 * bounded retry. Invoked explicitly, or by the opt-in DispatchScheduler
 * (notification.dispatch.scheduler.enabled) — never by intake.
 *
 * One dispatch runs in three steps:
 *   1. claim (one transaction): a QUEUED notification that is due, or a
 *      PROCESSING one whose claim outlived notification.dispatch.claim-timeout,
 *      becomes PROCESSING by a single locking UPDATE (NotificationClaimRepository),
 *      then a STARTED delivery attempt numbered latest + 1. Only one
 *      dispatcher, in any JVM, wins a claim. Taking over an expired claim
 *      first closes its abandoned STARTED attempt (CLAIM_EXPIRED, retryable),
 *      so attempt numbering simply continues; the unique keys on
 *      delivery_attempts back this up.
 *   2. deliver, outside any transaction: render the template — resolving
 *      secure links just in time through their owning service — then call
 *      the provider with a provider-neutral DeliveryRequest. A rendering or
 *      secure-link failure ends the attempt without calling the provider; a
 *      provider exception becomes a RETRYABLE_FAILURE. Rendered content and
 *      resolved links are never stored or logged.
 *   3. complete (one transaction, notification row locked): the attempt takes
 *      the result; the notification becomes SENT on success, FAILED on a
 *      permanent failure, and on a retryable failure goes back to QUEUED with
 *      next_attempt_at = now + backoff(attempt) — or FAILED once
 *      notification.dispatch.max-attempts attempts have been made. If the
 *      claim expired meanwhile and another dispatcher took over, this result
 *      is not applied (CLAIM_EXPIRED).
 *
 * Retry is bounded by attempt count, never by a loop: a re-queued
 * notification is not claimable before its next_attempt_at. Delivery is
 * at-least-once only in one case — a dispatcher that sent the message but died
 * (or overran the claim timeout) before recording it. Database failures
 * propagate: if the outcome cannot be stored, the caller must know.
 */
@Service
public class NotificationDispatcher {

    private static final Logger log = LoggerFactory.getLogger(NotificationDispatcher.class);

    static final String PROVIDER_RETRYABLE = "PROVIDER_RETRYABLE";
    static final String PROVIDER_PERMANENT = "PROVIDER_PERMANENT";
    static final String PROVIDER_EXCEPTION = "PROVIDER_EXCEPTION";
    /** The attempt a dispatcher abandoned (died or overran the claim timeout) before recording a result. */
    static final String CLAIM_EXPIRED = "CLAIM_EXPIRED";
    /** Prefixes for failures before the provider is called; the suffix is the fixed failure code. */
    static final String SECURE_LINK_PREFIX = "SECURE_LINK_";
    static final String TEMPLATE_PREFIX = "TEMPLATE_";
    static final int MAX_ERROR_MESSAGE = SafeErrorText.MAX_LENGTH;

    public enum Outcome {
        /** Nothing was claimed: nothing due, or another dispatcher holds or finished it. */
        NOT_CLAIMED,
        SENT,
        /** A retryable failure with attempts left: QUEUED again, due at its next_attempt_at. */
        RETRY_SCHEDULED,
        /** Final: a permanent failure, or a retryable one with no attempts left. */
        FAILED,
        /** This dispatcher's claim expired and another took the notification over; its result was not applied. */
        CLAIM_EXPIRED
    }

    /** What one dispatch did; attemptNumber and attemptStatus are null when nothing was claimed. */
    public record DispatchResult(Outcome outcome, UUID notificationId, Integer attemptNumber,
                                 DeliveryAttemptStatus attemptStatus) {

        static DispatchResult notClaimed(UUID notificationId) {
            return new DispatchResult(Outcome.NOT_CLAIMED, notificationId, null, null);
        }
    }

    /** Everything delivery needs, copied inside the claim transaction. toString() never prints content. */
    private record ClaimedDelivery(Claimed claim, UUID attemptId, int attemptNumber, DeliveryRequest request,
                                   Integer templateVersion, String storedSecureLinks) {
    }

    /** The claim transaction's result: an attempt to deliver, or an already-final result. */
    private record Started(ClaimedDelivery delivery, DispatchResult finished) {
    }

    private final NotificationClaimRepository claimRepository;
    private final NotificationRepository notificationRepository;
    private final DeliveryAttemptRepository attemptRepository;
    private final DeliveryRequestMapper requestMapper;
    private final ChannelProvider provider;
    private final DeliveryContentRenderer contentRenderer;
    private final DispatchRetryProperties retry;
    private final TransactionTemplate transaction;

    public NotificationDispatcher(NotificationClaimRepository claimRepository,
                                  NotificationRepository notificationRepository,
                                  DeliveryAttemptRepository attemptRepository,
                                  DeliveryRequestMapper requestMapper,
                                  ChannelProvider provider,
                                  DeliveryContentRenderer contentRenderer,
                                  DispatchRetryProperties retry,
                                  PlatformTransactionManager transactionManager,
                                  @Value("${auth-service.connect-timeout:2s}") Duration resolverConnectTimeout,
                                  @Value("${auth-service.read-timeout:5s}") Duration resolverReadTimeout,
                                  @Value("${notification.smtp.connection-timeout:5s}") Duration smtpConnectionTimeout,
                                  @Value("${notification.smtp.timeout:10s}") Duration smtpTimeout,
                                  @Value("${notification.smtp.write-timeout:10s}") Duration smtpWriteTimeout) {
        // One attempt resolves a link and then sends; a claim must outlast both
        // or a slow (not dead) dispatcher could have its claim taken over.
        Duration longestAttempt = resolverConnectTimeout.plus(resolverReadTimeout)
                .plus(smtpConnectionTimeout).plus(smtpTimeout).plus(smtpWriteTimeout);
        if (retry.claimTimeout().compareTo(longestAttempt) <= 0) {
            throw new IllegalStateException("notification.dispatch.claim-timeout must exceed one delivery attempt "
                    + "(auth-service connect + read and SMTP connection + timeout + write timeouts)");
        }
        this.claimRepository = claimRepository;
        this.notificationRepository = notificationRepository;
        this.attemptRepository = attemptRepository;
        this.requestMapper = requestMapper;
        this.provider = provider;
        this.contentRenderer = contentRenderer;
        this.retry = retry;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /** Dispatches this tenant's notification if it is claimable now; otherwise does nothing. */
    public DispatchResult dispatch(String tenantId, UUID notificationId) {
        OffsetDateTime now = OffsetDateTime.now();
        Optional<Started> started = transaction.execute(status -> claimRepository
                .claim(tenantId, notificationId, now, staleBefore(now))
                .map(claim -> start(claim, now)));
        return started.map(this::finish).orElseGet(() -> DispatchResult.notClaimed(notificationId));
    }

    /** Dispatches the oldest claimable notification of any tenant, if there is one. */
    public DispatchResult dispatchNext() {
        OffsetDateTime now = OffsetDateTime.now();
        Optional<Started> started = transaction.execute(status -> claimRepository
                .claimNext(now, staleBefore(now))
                .map(claim -> start(claim, now)));
        return started.map(this::finish).orElseGet(() -> DispatchResult.notClaimed(null));
    }

    private OffsetDateTime staleBefore(OffsetDateTime now) {
        return now.minus(retry.claimTimeout());
    }

    private DispatchResult finish(Started started) {
        return started.finished() != null ? started.finished() : deliverAndComplete(started.delivery());
    }

    /** Inside the claim transaction: close an expired claim's attempt, then start the next one. */
    private Started start(Claimed claim, OffsetDateTime now) {
        Notification notification = notificationRepository
                .findByTenantIdAndId(claim.tenantId(), claim.notificationId())
                .orElseThrow(() -> new IllegalStateException("Claimed notification " + claim.notificationId() + " vanished"));
        if (claim.reclaimed()) {
            closeAbandonedAttempt(claim, now);
        }

        int attemptsMade = attemptRepository.findLatestAttemptNumber(claim.tenantId(), claim.notificationId());
        if (attemptsMade >= retry.maxAttempts()) {
            // Only reachable through an expired claim: its abandoned attempt was the last one allowed.
            notification.markFailed();
            notificationRepository.save(notification);
            log.error("Notification {} FAILED (needs attention): no attempts left after {} attempts",
                    claim.notificationId(), attemptsMade);
            return new Started(null, new DispatchResult(Outcome.FAILED, claim.notificationId(), attemptsMade,
                    DeliveryAttemptStatus.RETRYABLE_FAILURE));
        }

        int attemptNumber = attemptsMade + 1;
        DeliveryAttempt attempt = attemptRepository.saveAndFlush(DeliveryAttempt.started(
                claim.tenantId(), claim.notificationId(), attemptNumber, provider.name(), now));
        return new Started(new ClaimedDelivery(claim, attempt.getId(), attemptNumber,
                requestMapper.toDeliveryRequest(notification), notification.getTemplateVersion(),
                notification.getSecureLinks()), null);
    }

    /**
     * The expired claim's STARTED attempt becomes a retryable failure, so it
     * still counts towards max-attempts and the new attempt can start (only one
     * STARTED attempt may exist). Flushed now: Hibernate would otherwise insert
     * the new attempt before applying this update.
     */
    private void closeAbandonedAttempt(Claimed claim, OffsetDateTime now) {
        attemptRepository.findByTenantIdAndNotificationIdAndStatus(
                        claim.tenantId(), claim.notificationId(), DeliveryAttemptStatus.STARTED)
                .ifPresent(abandoned -> {
                    abandoned.complete(DeliveryAttemptStatus.RETRYABLE_FAILURE, null, CLAIM_EXPIRED,
                            "The dispatcher's claim expired before the attempt recorded a result", now);
                    attemptRepository.saveAndFlush(abandoned);
                    log.warn("Notification {} attempt {} abandoned (claim expired); notification reclaimed",
                            claim.notificationId(), abandoned.getAttemptNumber());
                });
    }

    private DispatchResult deliverAndComplete(ClaimedDelivery delivery) {
        MDC.put("correlationId", delivery.claim().notificationId().toString());
        try {
            Delivered delivered = renderAndDeliver(delivery);
        ProviderResult result = delivered.result();
        DeliveryAttemptStatus attemptStatus = DeliveryAttemptStatus.of(result.outcome());
        String errorCode = delivered.errorCode() != null ? delivered.errorCode() : switch (attemptStatus) {
            case RETRYABLE_FAILURE -> delivered.providerFailed() ? PROVIDER_EXCEPTION : PROVIDER_RETRYABLE;
            case PERMANENT_FAILURE -> PROVIDER_PERMANENT;
            default -> null;
        };
        String errorMessage = SafeErrorText.sanitize(result.error());
        UUID notificationId = delivery.claim().notificationId();
        int attemptNumber = delivery.attemptNumber();

        Recorded recorded = transaction.execute(status -> {
            String tenantId = delivery.claim().tenantId();
            OffsetDateTime now = OffsetDateTime.now();
            // Lock first: a concurrent reclaim of this notification either waits for us or is skipped.
            Notification notification = notificationRepository.findByTenantIdAndIdForUpdate(tenantId, notificationId)
                    .orElseThrow(() -> new IllegalStateException("Notification " + notificationId + " vanished"));
            DeliveryAttempt attempt = attemptRepository.findByTenantIdAndId(tenantId, delivery.attemptId())
                    .orElseThrow(() -> new IllegalStateException("Delivery attempt " + delivery.attemptId() + " vanished"));
            if (attempt.getStatus() != DeliveryAttemptStatus.STARTED) {
                // Our claim expired and another dispatcher closed this attempt and took over.
                return new Recorded(Outcome.CLAIM_EXPIRED, null);
            }
            attempt.complete(attemptStatus, result.providerMessageId(), errorCode, errorMessage, now);
            attemptRepository.save(attempt);

            Recorded outcome;
            if (attemptStatus == DeliveryAttemptStatus.SUCCEEDED) {
                notification.markSent();
                outcome = new Recorded(Outcome.SENT, null);
            } else if (attemptStatus == DeliveryAttemptStatus.RETRYABLE_FAILURE && attemptNumber < retry.maxAttempts()) {
                OffsetDateTime nextAttempt = now.plus(retry.backoffAfter(attemptNumber));
                notification.scheduleRetry(nextAttempt);
                outcome = new Recorded(Outcome.RETRY_SCHEDULED, nextAttempt);
            } else {
                notification.markFailed();
                outcome = new Recorded(Outcome.FAILED, null);
            }
            notificationRepository.save(notification);
            return outcome;
        });

        switch (recorded.outcome()) {
            case CLAIM_EXPIRED -> log.warn("Notification {} attempt {} result not recorded: claim expired and was "
                    + "taken over by another dispatcher", notificationId, attemptNumber);
            case RETRY_SCHEDULED -> log.warn("Notification {} attempt {} via provider={}: {} ({}); next attempt at {}",
                    notificationId, attemptNumber, provider.name(), recorded.outcome(), attemptStatus,
                    recorded.nextAttemptAt());
            case FAILED -> {
                if (attemptStatus == DeliveryAttemptStatus.RETRYABLE_FAILURE) {
                    log.error("Notification {} attempt {} via provider={}: FAILED (needs attention): no attempts left "
                            + "after {} attempts", notificationId, attemptNumber, provider.name(), attemptNumber);
                } else {
                    log.info("Notification {} attempt {} via provider={}: {} ({})",
                            notificationId, attemptNumber, provider.name(), recorded.outcome(), attemptStatus);
                }
            }
            default -> log.info("Notification {} attempt {} via provider={}: {} ({})",
                    notificationId, attemptNumber, provider.name(), recorded.outcome(), attemptStatus);
        }
        return new DispatchResult(recorded.outcome(), notificationId, attemptNumber, attemptStatus);
        } finally {
            MDC.remove("correlationId");
        }
    }

    private record Recorded(Outcome outcome, OffsetDateTime nextAttemptAt) {
    }

    /**
     * Renders the message — resolving secure links just in time, outside any
     * transaction — and only then calls the provider. A template or secure-link
     * failure ends the attempt without calling the provider; only its fixed code
     * and safe message are recorded (never a URL, token or rendered text). A link
     * the owning service could not hand out right now (LINK_NOT_RESOLVED: Auth
     * unreachable, timed out or 5xx) is RETRYABLE_FAILURE; every other rendering
     * failure — including LINK_NOT_AVAILABLE, a link the owning service says it
     * will never hand out — is PERMANENT_FAILURE.
     */
    private Delivered renderAndDeliver(ClaimedDelivery delivery) {
        DeliveryRequest request = delivery.request();
        try {
            DeliveryRequest.Content content = contentRenderer.render(delivery.claim().tenantId(),
                    request.notificationType(), delivery.templateVersion(), request.variables(),
                    delivery.storedSecureLinks());
            if (content != null) {
                request = new DeliveryRequest(request.notificationId(), request.notificationType(),
                        request.recipientType(), request.recipientId(), request.recipientEmail(),
                        request.recipientName(), request.templateVersion(), request.variables(), content);
            }
        } catch (SecureLinkException failure) {
            log.warn("Notification {} attempt {} not sent: secure link {}", delivery.claim().notificationId(),
                    delivery.attemptNumber(), failure.getCode());
            boolean transientFailure = failure.getCode() == SecureLinkException.Code.LINK_NOT_RESOLVED;
            ProviderResult result = transientFailure
                    ? ProviderResult.retryableFailure(provider.name(), failure.getMessage())
                    : ProviderResult.permanentFailure(provider.name(), failure.getMessage());
            return new Delivered(result, false, SECURE_LINK_PREFIX + failure.getCode());
        } catch (TemplateException failure) {
            log.warn("Notification {} attempt {} not sent: template {}", delivery.claim().notificationId(),
                    delivery.attemptNumber(), failure.getCode());
            return new Delivered(ProviderResult.permanentFailure(provider.name(), failure.getMessage()),
                    false, TEMPLATE_PREFIX + failure.getCode());
        }
        return safeDeliver(new ClaimedDelivery(delivery.claim(), delivery.attemptId(), delivery.attemptNumber(),
                request, delivery.templateVersion(), delivery.storedSecureLinks()));
    }

    /**
     * The provider boundary: an exception or a missing result never escapes or
     * strands the claim — it becomes a RETRYABLE_FAILURE. Only the exception
     * type is kept; its message could carry provider or recipient details.
     */
    private Delivered safeDeliver(ClaimedDelivery delivery) {
        try {
            ProviderResult result = provider.deliver(delivery.request());
            if (result == null) {
                return new Delivered(ProviderResult.retryableFailure(provider.name(), "Provider returned no result"), true, null);
            }
            return new Delivered(result, false, null);
        } catch (RuntimeException exception) {
            log.warn("Provider {} threw {} for notification {} attempt {}", provider.name(),
                    exception.getClass().getSimpleName(), delivery.claim().notificationId(), delivery.attemptNumber());
            return new Delivered(ProviderResult.retryableFailure(provider.name(),
                    "Provider threw " + exception.getClass().getSimpleName()), true, null);
        }
    }

    /**
     * The attempt's result; providerFailed when the dispatcher had to make one up
     * (exception or no result); errorCode set when rendering failed before the provider.
     */
    private record Delivered(ProviderResult result, boolean providerFailed, String errorCode) {
    }
}
