package com.handigital.talenthiring.applicationservice.event;

import com.handigital.talenthiring.applicationservice.client.audit.AuditClient;
import com.handigital.talenthiring.applicationservice.client.audit.AuditEventPayload;
import com.handigital.talenthiring.applicationservice.entity.AuditOutboxEvent;
import com.handigital.talenthiring.applicationservice.security.AuthenticatedUser;
import com.handigital.talenthiring.applicationservice.service.AuditOutboxStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Consumer for domain events. Persists transactional audit outbox records
 * atomically within the business mutation's transaction.
 */
@Component
public class DomainEventLogger {

    private static final Logger log = LoggerFactory.getLogger("domain.events");

    private final AuditClient auditClient;
    private final AuditOutboxStore outboxStore;

    public DomainEventLogger() {
        this(null, null);
    }

    public DomainEventLogger(AuditClient auditClient) {
        this(auditClient, null);
    }

    @Autowired
    public DomainEventLogger(@Autowired(required = false) AuditClient auditClient,
                             @Autowired(required = false) AuditOutboxStore outboxStore) {
        this.auditClient = auditClient;
        this.outboxStore = outboxStore;
    }

    @EventListener
    public void on(ApplicationCreatedEvent event) {
        log.info("event=ApplicationCreated applicationId={} tenantId={} candidateId={} jobId={}",
                event.applicationId(), event.tenantId(), event.candidateId(), event.jobId());
        ActorInfo actor = resolveActor(event.actorUserId(), event.actorName(), event.actorRole());
        recordOrEmit(
                UUID.randomUUID(),
                event.tenantId(),
                "APPLICATION_CREATED",
                "APPLICATION",
                "application",
                event.applicationId() != null ? event.applicationId().toString() : null,
                actor.userId(),
                actor.username(),
                actor.role(),
                null,
                null,
                null,
                "Application created for candidate=" + event.candidateId() + " job=" + event.jobId(),
                "SUCCESS"
        );
    }

    @EventListener
    public void on(ApplicationStatusChangedEvent event) {
        log.info("event=ApplicationStatusChanged applicationId={} tenantId={} from={} to={} action={} actorUserId={}",
                event.applicationId(), event.tenantId(), event.fromStatus(), event.toStatus(),
                event.action(), event.actorUserId());
        String actionName = event.action() != null
                ? "APPLICATION_" + event.action().replace(".", "_").toUpperCase()
                : "APPLICATION_STATUS_CHANGED";
        ActorInfo actor = resolveActor(event.actorUserId(), event.actorName(), event.actorRole());
        recordOrEmit(
                UUID.randomUUID(),
                event.tenantId(),
                actionName,
                "APPLICATION",
                "application",
                event.applicationId() != null ? event.applicationId().toString() : null,
                actor.userId(),
                actor.username(),
                actor.role(),
                event.fromStatus(),
                event.toStatus(),
                null,
                "Application status changed from " + event.fromStatus() + " to " + event.toStatus()
                        + (event.action() != null ? " via action " + event.action() : ""),
                "SUCCESS"
        );
    }

    @EventListener
    public void on(LogisticsSubmittedEvent event) {
        log.info("event=LogisticsSubmitted applicationId={} tenantId={}", event.applicationId(), event.tenantId());
        ActorInfo actor = resolveActor(null, null, null);
        String username = actor.username() != null && !"System".equalsIgnoreCase(actor.username()) ? actor.username() : "Candidate";
        String role = actor.role() != null && !"SYSTEM".equalsIgnoreCase(actor.role()) ? actor.role() : "CANDIDATE";
        recordOrEmit(
                UUID.randomUUID(),
                event.tenantId(),
                "APPLICATION_LOGISTICS_SUBMITTED",
                "APPLICATION",
                "application",
                event.applicationId() != null ? event.applicationId().toString() : null,
                actor.userId(),
                username,
                role,
                null,
                null,
                null,
                "Candidate logistics submitted",
                "SUCCESS"
        );
    }

    @EventListener
    public void on(JdConfirmationRespondedEvent event) {
        log.info("event={} applicationId={} tenantId={}",
                event.agree() ? "JDConfirmed" : "JDDeclined", event.applicationId(), event.tenantId());
        ActorInfo actor = resolveActor(null, null, null);
        String username = actor.username() != null && !"System".equalsIgnoreCase(actor.username()) ? actor.username() : "Candidate";
        String role = actor.role() != null && !"SYSTEM".equalsIgnoreCase(actor.role()) ? actor.role() : "CANDIDATE";
        recordOrEmit(
                UUID.randomUUID(),
                event.tenantId(),
                event.agree() ? "APPLICATION_JD_CONFIRMED" : "APPLICATION_JD_DECLINED",
                "APPLICATION",
                "application",
                event.applicationId() != null ? event.applicationId().toString() : null,
                actor.userId(),
                username,
                role,
                null,
                event.agree() ? "CONFIRMED" : "DECLINED",
                null,
                "Candidate " + (event.agree() ? "confirmed" : "declined") + " JD",
                "SUCCESS"
        );
    }

    private record ActorInfo(Integer userId, String username, String role) {}

    private ActorInfo resolveActor(Integer eventActorId, String eventActorName, String eventActorRole) {
        Integer userId = eventActorId;
        String username = eventActorName;
        String role = eventActorRole;

        if (userId == null || username == null || role == null) {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.getPrincipal() instanceof AuthenticatedUser user) {
                if (userId == null) {
                    userId = user.userId();
                }
                if (username == null) {
                    username = user.username();
                }
                if (role == null) {
                    role = user.userType();
                }
            } else if (auth != null && auth.getPrincipal() instanceof String principalStr && !"anonymousUser".equals(principalStr)) {
                if (username == null) {
                    username = principalStr;
                }
            }
        }

        if (username == null) {
            String mdcUser = MDC.get("userId");
            if (mdcUser != null && !mdcUser.isBlank()) {
                username = mdcUser;
            }
        }
        if (role == null) {
            String mdcRole = MDC.get("userRole");
            if (mdcRole != null && !mdcRole.isBlank()) {
                role = mdcRole;
            }
        }

        if (username == null) {
            username = userId != null ? "User #" + userId : "System";
        }
        if (role == null) {
            role = "SYSTEM";
        }

        return new ActorInfo(userId, username, role);
    }

    @EventListener
    public void on(ApplicationOperationFailedEvent event) {
        log.warn("event=ApplicationOperationFailed applicationId={} tenantId={} action={} reason={}",
                event.applicationId(), event.tenantId(), event.action(), event.reason());
        ActorInfo actor = resolveActor(event.actorUserId(), event.actorName(), event.actorRole());
        recordOrEmit(
                UUID.randomUUID(),
                event.tenantId(),
                event.action(),
                "APPLICATION",
                "application",
                event.applicationId() != null ? event.applicationId().toString() : null,
                actor.userId(),
                actor.username(),
                actor.role(),
                event.previousStatus(),
                event.targetValue(),
                event.reason(),
                "Application operation failed: " + event.reason(),
                "FAILED"
        );
    }

    private void recordOrEmit(UUID eventId, String tenantId, String action, String module,
                              String entityType, String entityId, Integer actorId, String actorName,
                              String actorRole, String previousValue, String newValue, String reason,
                              String detail, String outcome) {
        String correlationId = org.slf4j.MDC.get("correlationId");
        boolean isFailure = "FAILED".equalsIgnoreCase(outcome) || "FAILURE".equalsIgnoreCase(outcome);
        if (outboxStore != null) {
            AuditOutboxEvent outboxEvent = new AuditOutboxEvent(
                    UUID.randomUUID(),
                    eventId,
                    tenantId,
                    action,
                    module,
                    entityType,
                    entityId,
                    actorId,
                    actorName,
                    actorRole,
                    previousValue,
                    newValue,
                    reason,
                    detail,
                    outcome,
                    "application-service",
                    correlationId,
                    null,
                    null,
                    OffsetDateTime.now()
            );
            if (isFailure) {
                outboxStore.recordEventIndependent(outboxEvent);
            } else {
                outboxStore.recordEvent(outboxEvent);
            }
        } else if (auditClient != null) {
            AuditEventPayload payload = AuditEventPayload.builder()
                    .eventId(eventId)
                    .tenantId(tenantId)
                    .action(action)
                    .module(module)
                    .entityType(entityType)
                    .entityId(entityId)
                    .actorId(actorId)
                    .actorName(actorName)
                    .actorRole(actorRole)
                    .previousValue(previousValue)
                    .newValue(newValue)
                    .reason(reason)
                    .detail(detail)
                    .outcome(outcome)
                    .correlationId(correlationId)
                    .build();
            if (isFailure) {
                auditClient.emitFailure(payload);
            } else {
                auditClient.emit(payload);
            }
        }
    }
}
