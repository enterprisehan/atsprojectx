package com.handigital.talenthiring.notificationservice.service;

import com.handigital.talenthiring.notificationservice.dto.NotificationIntakeRequest;
import com.handigital.talenthiring.notificationservice.entity.Notification;
import com.handigital.talenthiring.notificationservice.exception.NotificationIdempotencyConflictException;
import com.handigital.talenthiring.notificationservice.exception.ServiceTokenBindingException;
import com.handigital.talenthiring.notificationservice.repository.NotificationRepository;
import com.handigital.talenthiring.notificationservice.security.ServicePrincipal;
import com.handigital.talenthiring.notificationservice.validation.NotificationRequestValidator;
import com.handigital.talenthiring.notificationservice.validation.NotificationRequestValidator.ValidatedRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.util.UUID;

/**
 * Accepts one notification from a verified producer and stores it QUEUED.
 * Nothing is delivered here and no other service is called.
 *
 * Trust: tenant and source service come from the verified ServicePrincipal
 * only; the body's eventId and sourceService must match the token or the
 * request is refused (403) before anything is stored.
 *
 * Idempotency is decided by the database unique key (uq_notifications_idempotency):
 *   no row                      → insert, 202 ACCEPTED
 *   row, same fingerprint       → 200 ALREADY_ACCEPTED, nothing written
 *   row, different fingerprint  → 409, the existing row untouched
 * The pre-check only saves work; when two requests race past it, the loser's
 * insert hits the unique key and is answered from the winner's committed row.
 * Deliberately not @Transactional: each repository call runs in its own
 * transaction, so a failed insert never poisons the follow-up read.
 */
@Service
public class NotificationIntakeService {

    private static final Logger log = LoggerFactory.getLogger(NotificationIntakeService.class);

    public record IntakeResult(UUID notificationId, boolean created) {
    }

    private final NotificationRepository notificationRepository;
    private final NotificationRequestValidator validator;

    public NotificationIntakeService(NotificationRepository notificationRepository,
                                     NotificationRequestValidator validator) {
        this.notificationRepository = notificationRepository;
        this.validator = validator;
    }

    public IntakeResult accept(ServicePrincipal caller, NotificationIntakeRequest request) {
        if (!caller.eventId().equals(request.eventId())) {
            throw new ServiceTokenBindingException("The service token is not valid for this event.");
        }
        if (!caller.serviceName().equals(request.sourceService())) {
            throw new ServiceTokenBindingException("The service token is not valid for this source service.");
        }

        ValidatedRequest validated = validator.validate(request, caller.serviceName());
        String fingerprint = RequestFingerprint.of(caller.serviceName(), request, validated);

        Optional<Notification> existing = findExisting(caller, request);
        if (existing.isPresent()) {
            return replayOrConflict(existing.get(), fingerprint);
        }

        try {
            Notification saved = notificationRepository.saveAndFlush(newNotification(caller, request, validated, fingerprint));
            log.info("Notification {} accepted: type={} source={}",
                    saved.getId(), saved.getNotificationType(), saved.getSourceService());
            return new IntakeResult(saved.getId(), true);
        } catch (DataIntegrityViolationException race) {
            // Lost an insert race to an identical identity: answer from the winner's row.
            // Any other integrity failure has no such row and is rethrown.
            Notification winner = findExisting(caller, request).orElseThrow(() -> race);
            return replayOrConflict(winner, fingerprint);
        }
    }

    private Optional<Notification> findExisting(ServicePrincipal caller, NotificationIntakeRequest request) {
        return notificationRepository.findByIdempotencyKey(
                caller.tenantId(), caller.serviceName(), request.eventId(), request.notificationType(),
                request.recipient().type(), request.recipient().id());
    }

    private static IntakeResult replayOrConflict(Notification existing, String fingerprint) {
        if (!existing.getRequestFingerprint().equals(fingerprint)) {
            throw new NotificationIdempotencyConflictException();
        }
        return new IntakeResult(existing.getId(), false);
    }

    private static Notification newNotification(ServicePrincipal caller, NotificationIntakeRequest request,
                                                ValidatedRequest validated, String fingerprint) {
        return new Notification(
                caller.tenantId(),
                caller.serviceName(),
                request.eventId(),
                request.notificationType(),
                request.templateVersion(),
                request.recipient().type(),
                request.recipient().id(),
                request.recipient().email(),
                request.recipient().name(),
                CanonicalJson.write(validated.variables()),
                validated.secureLinks() == null ? null : CanonicalJson.write(validated.secureLinks()),
                validated.correlationId(),
                validated.occurredAt(),
                fingerprint);
    }
}
