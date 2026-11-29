package com.handigital.talenthiring.auditservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public record ServicePrincipal(
        String serviceName,
        String tenantId,
        Set<String> scopes
) {
    public static final String AUDIT_WRITE_SCOPE = "audit.events:write";

    public ServicePrincipal {
        scopes = scopes == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(scopes));
    }

    public boolean hasScope(String scope) {
        return scopes.contains(scope) || scopes.contains("*");
    }

    public boolean canSubmitForTenant(String targetTenantId) {
        if (tenantId == null || "*".equals(tenantId) || "system".equalsIgnoreCase(tenantId)) {
            return true;
        }
        return tenantId.equals(targetTenantId);
    }

    public boolean canSubmitForService(String requestedSourceService) {
        if (serviceName == null || "*".equals(serviceName) || "internal-service".equalsIgnoreCase(serviceName)) {
            return true;
        }
        return serviceName.equalsIgnoreCase(requestedSourceService != null ? requestedSourceService.trim() : null);
    }
}
