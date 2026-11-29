package com.handigital.talenthiring.auditservice.security;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

public record AuthenticatedUser(
        Integer userId,
        String username,
        String userType,
        String tenantId,
        Set<String> permissions
) {
    public AuthenticatedUser {
        permissions = permissions == null
                ? Set.of()
                : Collections.unmodifiableSet(new LinkedHashSet<>(permissions));
    }

    public boolean hasPermission(String permission) {
        return permission != null && permissions.contains(permission);
    }

    public boolean isCrossTenantAdmin() {
        return hasPermission("audit.manage")
                || hasPermission("system.admin")
                || "SUPER_ADMIN".equalsIgnoreCase(userType)
                || (permissions.contains("super_admin"));
    }

    public boolean isForensicAdmin() {
        return isCrossTenantAdmin();
    }
}
