package com.handigital.talenthiring.auditservice.service;

import com.handigital.talenthiring.auditservice.dto.AuditEventIngestRequest;
import com.handigital.talenthiring.auditservice.dto.AuditEventResponse;
import com.handigital.talenthiring.auditservice.dto.AuditEventSearchCriteria;
import com.handigital.talenthiring.auditservice.entity.AuditEvent;
import com.handigital.talenthiring.auditservice.exception.AuditAccessDeniedException;
import com.handigital.talenthiring.auditservice.exception.AuditNotFoundException;
import com.handigital.talenthiring.auditservice.repository.AuditEventRepository;
import com.handigital.talenthiring.auditservice.repository.AuditEventSpecification;
import com.handigital.talenthiring.auditservice.security.AuthenticatedUser;
import com.handigital.talenthiring.auditservice.security.SanitizationUtils;
import com.handigital.talenthiring.auditservice.security.SecurityEventPolicy;
import com.handigital.talenthiring.auditservice.security.ServicePrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AuditEventService {

    private static final Logger log = LoggerFactory.getLogger(AuditEventService.class);

    private final AuditEventRepository auditEventRepository;

    public AuditEventService(AuditEventRepository auditEventRepository) {
        this.auditEventRepository = auditEventRepository;
    }

    @Transactional
    public AuditEventResponse ingest(AuditEventIngestRequest request, ServicePrincipal principal) {
        if (principal != null && !principal.canSubmitForTenant(request.tenantId())) {
            throw new AuditAccessDeniedException("Producer not authorized to submit audit events for tenant: " + request.tenantId());
        }
        if (principal != null && !principal.canSubmitForService(request.sourceService())) {
            throw new AuditAccessDeniedException("Producer service mismatch: principal=" + principal.serviceName() + ", requested=" + request.sourceService());
        }

        // Idempotency: return existing event without duplicate insert
        Optional<AuditEvent> existing = auditEventRepository.findByEventId(request.eventId());
        if (existing.isPresent()) {
            return AuditEventResponse.from(existing.get());
        }

        // Redaction and sanitization
        Map<String, Object> safeMetadata = SanitizationUtils.redactMap(request.metadata());
        String safePrev = SanitizationUtils.sanitizeText(request.previousValue(), 2000);
        String safeNew = SanitizationUtils.sanitizeText(request.newValue(), 2000);
        String safeReason = SanitizationUtils.sanitizeText(request.reason(), 1000);
        String safeUserAgent = SanitizationUtils.sanitizeText(request.userAgent(), 500);

        String detail = request.detail();
        if (detail == null || detail.isBlank()) {
            detail = defaultDetail(request);
        }
        String safeDetail = SanitizationUtils.sanitizeText(detail, 2000);

        Instant occurredAt = request.occurredAt() != null ? request.occurredAt() : Instant.now();
        Instant ingestedAt = Instant.now();

        AuditEvent event = new AuditEvent(
                request.eventId(),
                request.tenantId() != null ? request.tenantId().trim() : null,
                request.actorId(),
                SanitizationUtils.sanitizeText(request.actorName(), 150),
                SanitizationUtils.sanitizeText(request.actorRole(), 64),
                request.action().trim().toUpperCase(),
                request.module().trim().toUpperCase(),
                request.entityType().trim().toLowerCase(),
                request.entityId() != null ? request.entityId().trim() : null,
                safePrev,
                safeNew,
                safeReason,
                safeDetail,
                request.resolvedOutcome(),
                request.sourceService().trim().toLowerCase(),
                request.correlationId(),
                request.ipAddress(),
                safeUserAgent,
                safeMetadata,
                occurredAt,
                ingestedAt
        );

        AuditEvent saved = auditEventRepository.save(event);
        log.info("auditEvent action={} module={} entityType={} entityId={} tenantId={} correlationId={}",
                saved.getAction(), saved.getModule(), saved.getEntityType(), saved.getEntityId(),
                saved.getTenantId(), saved.getCorrelationId());
        return AuditEventResponse.from(saved);
    }

    @Transactional(readOnly = true)
    public AuditEventResponse getByEventId(UUID eventId) {
        if (eventId == null) return null;
        for (int i = 0; i < 5; i++) {
            Optional<AuditEvent> found = auditEventRepository.findByEventId(eventId);
            if (found.isPresent()) {
                return AuditEventResponse.from(found.get());
            }
            try {
                Thread.sleep(30);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        return null;
    }

    @Transactional(readOnly = true)
    public List<AuditEventResponse> search(AuditEventSearchCriteria criteria, AuthenticatedUser user) {
        String effectiveTenantId;
        if (user.isCrossTenantAdmin()) {
            effectiveTenantId = (criteria.tenantId() != null && !criteria.tenantId().isBlank())
                    ? criteria.tenantId().trim()
                    : null;
        } else {
            effectiveTenantId = user.tenantId();
            if (effectiveTenantId == null || effectiveTenantId.isBlank()) {
                throw new AuditAccessDeniedException("Tenant ID is required for audit search");
            }
        }

        // Forensic audit capability: forensic administrators can explicitly view security events
        boolean canIncludeSecurity = criteria.includeSecurity() && user.isForensicAdmin();

        AuditEventSearchCriteria effectiveCriteria = new AuditEventSearchCriteria(
                effectiveTenantId,
                criteria.action(),
                criteria.actor(),
                criteria.entityType(),
                criteria.entityId(),
                criteria.sourceService(),
                criteria.outcome(),
                criteria.from(),
                criteria.to(),
                criteria.limit(),
                criteria.offset(),
                canIncludeSecurity
        );

        Specification<AuditEvent> spec = AuditEventSpecification.fromCriteria(effectiveCriteria);
        int pageIndex = effectiveCriteria.offset() / effectiveCriteria.limit();
        PageRequest pageRequest = PageRequest.of(
                pageIndex,
                effectiveCriteria.limit(),
                Sort.by(Sort.Direction.DESC, "occurredAt", "id")
        );

        Page<AuditEvent> page = auditEventRepository.findAll(spec, pageRequest);
        return page.stream().map(AuditEventResponse::from).toList();
    }

    @Transactional(readOnly = true)
    public AuditEventResponse getById(String idOrUuid, AuthenticatedUser user) {
        if (idOrUuid == null || idOrUuid.isBlank()) {
            throw new AuditNotFoundException("Identifier cannot be blank");
        }

        AuditEvent event = null;
        try {
            UUID uuid = UUID.fromString(idOrUuid.trim());
            event = auditEventRepository.findByEventId(uuid).orElse(null);
        } catch (IllegalArgumentException ignored) {
            // Not a UUID, try long ID
            try {
                long id = Long.parseLong(idOrUuid.trim());
                event = auditEventRepository.findById(id).orElse(null);
            } catch (NumberFormatException nfe) {
                throw new AuditNotFoundException("Audit event not found with identifier: " + idOrUuid);
            }
        }

        if (event == null) {
            throw new AuditNotFoundException("Audit event not found with identifier: " + idOrUuid);
        }

        // Cross-tenant check: if not cross-tenant admin, caller must match tenant
        if (!user.isCrossTenantAdmin()) {
            if (event.getTenantId() == null || !event.getTenantId().equals(user.tenantId())) {
                throw new AuditNotFoundException("Audit event not found with identifier: " + idOrUuid);
            }
        }

        // Security action check on single event: only forensic admins can view single security events
        if (SecurityEventPolicy.isSecurityAction(event.getAction())) {
            if (!user.isForensicAdmin()) {
                throw new AuditNotFoundException("Audit event not found with identifier: " + idOrUuid);
            }
        }

        return AuditEventResponse.from(event);
    }

    private String defaultDetail(AuditEventIngestRequest request) {
        StringBuilder sb = new StringBuilder();
        if (request.actorName() != null && !request.actorName().isBlank()) {
            sb.append(request.actorName()).append(" performed ");
        }
        sb.append(request.action()).append(" on ").append(request.entityType());
        if (request.entityId() != null && !request.entityId().isBlank()) {
            sb.append(" #").append(request.entityId());
        }
        return sb.toString();
    }
}
