package com.handigital.talenthiring.authservice.permissions;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory, per-tenant cache of DB-configured roles. Loaded once per tenant and
 * refreshed whenever that tenant's roles are created/edited/deleted, so
 * permission checks stay a map lookup with no per-request DB hit — direct port
 * of Python's {@code app/permissions/registry.py}, made tenant-aware since this
 * codebase adds multi-tenancy Python never had.
 */
@Component
public class PermissionRegistry {

    private final Map<String, Map<String, RoleView>> byTenant = new ConcurrentHashMap<>();

    public void setRoles(String tenantId, List<RoleView> roles) {
        Map<String, RoleView> byName = new ConcurrentHashMap<>();
        for (RoleView r : roles) {
            byName.put(r.name(), r);
        }
        byTenant.put(tenantId, byName);
    }

    public Optional<RoleView> get(String tenantId, String name) {
        Map<String, RoleView> roles = byTenant.get(tenantId);
        if (roles == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(roles.get(name));
    }

    public boolean hasPermission(String tenantId, String name, String permission) {
        return get(tenantId, name)
                .map(r -> r.permissions().contains(permission))
                .orElse(false);
    }

    public List<String> modulesFor(String tenantId, String name) {
        return get(tenantId, name).map(RoleView::modules).orElse(List.of());
    }

    public List<RoleView> allRoles(String tenantId) {
        Map<String, RoleView> roles = byTenant.get(tenantId);
        return roles == null ? List.of() : List.copyOf(roles.values());
    }

    public boolean loaded(String tenantId) {
        return byTenant.containsKey(tenantId) && !byTenant.get(tenantId).isEmpty();
    }
}
