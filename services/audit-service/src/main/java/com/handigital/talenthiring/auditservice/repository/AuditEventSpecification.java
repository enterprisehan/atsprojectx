package com.handigital.talenthiring.auditservice.repository;

import com.handigital.talenthiring.auditservice.dto.AuditEventSearchCriteria;
import com.handigital.talenthiring.auditservice.entity.AuditEvent;
import com.handigital.talenthiring.auditservice.security.SecurityEventPolicy;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.jpa.domain.Specification;

import java.util.ArrayList;
import java.util.List;

public final class AuditEventSpecification {

    private AuditEventSpecification() {
    }

    public static Specification<AuditEvent> fromCriteria(AuditEventSearchCriteria criteria) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (criteria.tenantId() != null && !criteria.tenantId().isBlank()) {
                predicates.add(cb.equal(root.get("tenantId"), criteria.tenantId().trim()));
            }

            if (criteria.action() != null && !criteria.action().isBlank()) {
                String requestedAction = criteria.action().trim().toUpperCase();
                // If a non-forensic query requests an excluded security action, it matches nothing
                if (!criteria.includeSecurity() && SecurityEventPolicy.isSecurityAction(requestedAction)) {
                    predicates.add(cb.disjunction());
                } else {
                    predicates.add(cb.equal(cb.upper(root.get("action")), requestedAction));
                }
            }

            // Server-side security event exclusion for normal business audit searches
            if (!criteria.includeSecurity()) {
                for (String secAction : SecurityEventPolicy.SECURITY_ACTIONS) {
                    predicates.add(cb.notEqual(cb.upper(root.get("action")), secAction));
                }
                predicates.add(cb.notLike(cb.upper(root.get("action")), "%LOGIN%"));
                predicates.add(cb.notLike(cb.upper(root.get("action")), "%PASSWORD%"));
                predicates.add(cb.notLike(cb.upper(root.get("action")), "%TOKEN%"));
                predicates.add(cb.notLike(cb.upper(root.get("action")), "%OTP%"));
                predicates.add(cb.notLike(cb.upper(root.get("action")), "%AUTH_%"));
            }

            if (criteria.entityType() != null && !criteria.entityType().isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("entityType")), criteria.entityType().trim().toLowerCase()));
            }

            if (criteria.entityId() != null && !criteria.entityId().isBlank()) {
                predicates.add(cb.equal(root.get("entityId"), criteria.entityId().trim()));
            }

            if (criteria.sourceService() != null && !criteria.sourceService().isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("sourceService")), criteria.sourceService().trim().toLowerCase()));
            }

            if (criteria.outcome() != null && !criteria.outcome().isBlank()) {
                String requestedOutcome = criteria.outcome().trim().toUpperCase();
                if ("FAILED".equals(requestedOutcome) || "FAILURE".equals(requestedOutcome)) {
                    predicates.add(cb.upper(root.get("outcome")).in(List.of("FAILED", "FAILURE")));
                } else {
                    predicates.add(cb.equal(cb.upper(root.get("outcome")), requestedOutcome));
                }
            }

            if (criteria.actor() != null && !criteria.actor().isBlank()) {
                String actorTrim = criteria.actor().trim();
                Predicate nameMatch = cb.like(cb.lower(root.get("actorName")), "%" + actorTrim.toLowerCase() + "%");
                try {
                    int actorId = Integer.parseInt(actorTrim);
                    Predicate idMatch = cb.equal(root.get("actorId"), actorId);
                    predicates.add(cb.or(nameMatch, idMatch));
                } catch (NumberFormatException ignored) {
                    predicates.add(nameMatch);
                }
            }

            if (criteria.from() != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("occurredAt"), criteria.from()));
            }

            if (criteria.to() != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("occurredAt"), criteria.to()));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }
}
