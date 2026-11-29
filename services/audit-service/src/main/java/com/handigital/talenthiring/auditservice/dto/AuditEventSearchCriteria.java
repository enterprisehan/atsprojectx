package com.handigital.talenthiring.auditservice.dto;

import java.time.Instant;

public record AuditEventSearchCriteria(
        String tenantId,
        String action,
        String actor,
        String entityType,
        String entityId,
        String sourceService,
        String outcome,
        Instant from,
        Instant to,
        int limit,
        int offset,
        boolean includeSecurity
) {
    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;

    public AuditEventSearchCriteria(
            String tenantId,
            String action,
            String actor,
            String entityType,
            String entityId,
            String sourceService,
            String outcome,
            Instant from,
            Instant to,
            int limit,
            int offset
    ) {
        this(tenantId, action, actor, entityType, entityId, sourceService, outcome, from, to, limit, offset, false);
    }

    public AuditEventSearchCriteria {
        if (limit <= 0) {
            limit = DEFAULT_LIMIT;
        } else if (limit > MAX_LIMIT) {
            limit = MAX_LIMIT;
        }
        if (offset < 0) {
            offset = 0;
        }
    }
}
