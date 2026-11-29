package com.handigital.talenthiring.authservice.service;

import com.handigital.talenthiring.authservice.entity.RoleDef;
import com.handigital.talenthiring.authservice.exception.ConflictException;
import com.handigital.talenthiring.authservice.exception.BadRequestException;
import com.handigital.talenthiring.authservice.exception.NotFoundException;
import com.handigital.talenthiring.authservice.permissions.DefaultRoles;
import com.handigital.talenthiring.authservice.permissions.Modules;
import com.handigital.talenthiring.authservice.permissions.PermissionRegistry;
import com.handigital.talenthiring.authservice.permissions.RoleView;
import com.handigital.talenthiring.authservice.repository.RoleDefRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Role / permission service — seeds each tenant's default roles on first use,
 * loads the {@link PermissionRegistry}, and backs the Roles API. Every write
 * refreshes the registry so enforcement is immediate. Direct port of Python's
 * {@code app/services/permission_service.py}, made tenant-aware (ticket §14).
 */
@Service
public class PermissionService {

    private final RoleDefRepository roleDefRepository;
    private final PermissionRegistry registry;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();

    public PermissionService(RoleDefRepository roleDefRepository, PermissionRegistry registry) {
        this.roleDefRepository = roleDefRepository;
        this.registry = registry;
    }

    /** Seed default roles for {@code tenantId} on first use, then (re)load the registry. */
    @Transactional
    public void ensureLoaded(String tenantId) {
        if (registry.loaded(tenantId)) {
            return;
        }
        if (!roleDefRepository.existsByTenantId(tenantId)) {
            for (DefaultRoles.Seed seed : DefaultRoles.SEEDS) {
                upsert(tenantId, seed.name(), seed.label(), seed.description(),
                        seed.modules(), seed.admin(), seed.builtin());
            }
        }
        reload(tenantId);
    }

    public List<RoleView> listRoles(String tenantId) {
        ensureLoaded(tenantId);
        return reload(tenantId);
    }

    @Transactional
    public RoleView createRole(String tenantId, String name, String label, String description,
                                List<String> modules, boolean isAdmin) {
        ensureLoaded(tenantId);
        String key = normalizeName(name != null ? name : label);
        if (key.isBlank() || label == null || label.isBlank()) {
            throw new BadRequestException("Role name and label are required");
        }
        if (roleDefRepository.findByTenantIdAndName(tenantId, key).isPresent()) {
            throw new ConflictException("A role with that name already exists");
        }
        RoleDef row = upsert(tenantId, key, label, description, cleanModules(modules), isAdmin, false);
        reload(tenantId);
        return toView(row);
    }

    @Transactional
    public RoleView updateRole(String tenantId, String name, String label, String description,
                                List<String> modules, boolean isAdmin) {
        ensureLoaded(tenantId);
        RoleDef existing = roleDefRepository.findByTenantIdAndName(tenantId, name)
                .orElseThrow(() -> new NotFoundException("Role not found"));
        // Built-in admin roles keep admin status; everything else is editable.
        boolean adminFlag = (existing.isBuiltin() && existing.isAdmin()) || isAdmin;
        RoleDef row = upsert(tenantId, name, label != null ? label : existing.getLabel(), description,
                cleanModules(modules), adminFlag, existing.isBuiltin());
        reload(tenantId);
        return toView(row);
    }

    @Transactional
    public void deleteRole(String tenantId, String name) {
        ensureLoaded(tenantId);
        RoleDef row = roleDefRepository.findByTenantIdAndName(tenantId, name)
                .orElseThrow(() -> new NotFoundException("Role not found"));
        if (row.isBuiltin()) {
            throw new BadRequestException("Built-in roles cannot be deleted");
        }
        roleDefRepository.delete(row);
        reload(tenantId);
    }

    // ------------------------------------------------------------------ reads

    public boolean roleExists(String tenantId, String name) {
        ensureLoaded(tenantId);
        return registry.get(tenantId, name).isPresent();
    }

    public boolean hasPermission(String tenantId, String userType, String permission) {
        ensureLoaded(tenantId);
        return registry.hasPermission(tenantId, userType, permission);
    }

    public Set<String> permissionsFor(String tenantId, String userType) {
        ensureLoaded(tenantId);
        return registry.get(tenantId, userType).map(RoleView::permissions).orElse(Set.of());
    }

    public List<String> modulesFor(String tenantId, String userType) {
        ensureLoaded(tenantId);
        return registry.modulesFor(tenantId, userType);
    }

    public boolean isAdmin(String tenantId, String userType) {
        ensureLoaded(tenantId);
        return registry.get(tenantId, userType).map(RoleView::admin).orElse(false);
    }

    public String roleLabel(String tenantId, String userType) {
        ensureLoaded(tenantId);
        return registry.get(tenantId, userType).map(RoleView::label).orElse(userType);
    }

    // ----------------------------------------------------------------- utils

    private List<RoleView> reload(String tenantId) {
        List<RoleDef> rows = roleDefRepository.findByTenantIdOrderById(tenantId);
        List<RoleView> views = rows.stream().map(this::toView).toList();
        registry.setRoles(tenantId, views);
        return views;
    }

    private RoleDef upsert(String tenantId, String name, String label, String description,
                            List<String> modules, boolean isAdmin, boolean isBuiltin) {
        RoleDef row = roleDefRepository.findByTenantIdAndName(tenantId, name).orElseGet(() -> {
            RoleDef r = new RoleDef();
            r.setTenantId(tenantId);
            r.setName(name);
            r.setBuiltin(isBuiltin);
            return r;
        });
        row.setLabel(label);
        row.setDescription(description);
        row.setModules(writeModules(modules));
        row.setAdmin(isAdmin);
        return roleDefRepository.save(row);
    }

    private RoleView toView(RoleDef row) {
        List<String> modules = readModules(row.getModules());
        Set<String> permissions = Modules.derivePermissions(modules, row.isAdmin());
        return new RoleView(row.getName(), row.getLabel(), row.getDescription(), modules,
                row.isAdmin(), row.isBuiltin(), row.isActive(), permissions);
    }

    private List<String> cleanModules(List<String> modules) {
        Set<String> chosen = modules == null ? Set.of() : new LinkedHashSet<>(modules);
        List<String> ordered = new ArrayList<>();
        for (String key : Modules.ALL_MODULE_KEYS) {
            if (chosen.contains(key)) {
                ordered.add(key);
            }
        }
        return ordered;
    }

    private String normalizeName(String raw) {
        return (raw == null ? "" : raw).strip().toLowerCase().replace(' ', '_');
    }

    private String writeModules(List<String> modules) {
        try {
            return jsonMapper.writeValueAsString(modules == null ? List.of() : modules);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize role modules", e);
        }
    }

    private List<String> readModules(String json) {
        try {
            String[] values = jsonMapper.readValue(json == null ? "[]" : json, String[].class);
            return List.of(values);
        } catch (Exception e) {
            return List.of();
        }
    }
}
