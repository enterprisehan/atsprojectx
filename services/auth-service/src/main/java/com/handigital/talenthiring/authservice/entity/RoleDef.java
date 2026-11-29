package com.handigital.talenthiring.authservice.entity;

import jakarta.persistence.*;

/**
 * Editable role definition — powers the configurable RBAC/module matrix.
 * Direct port of Python's {@code RoleDef} (app/models/roledef.py), tenant-scoped
 * (ticket §14; Python has no tenant concept). {@code name} is the value stored in
 * {@link User#getUserType()} for accounts holding this role.
 */
@Entity
@Table(
        name = "role_defs",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_role_defs_tenant_name", columnNames = {"tenant_id", "name"})
        },
        indexes = {
                @Index(name = "ix_role_defs_tenant_id", columnList = "tenant_id")
        }
)
public class RoleDef {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "name", nullable = false, length = 50)
    private String name;

    @Column(name = "label", nullable = false, length = 80)
    private String label;

    @Column(name = "description", length = 300)
    private String description;

    /** JSON array of module keys (see {@code permissions.Modules}). */
    @Column(name = "modules", nullable = false, columnDefinition = "TEXT")
    private String modules = "[]";

    @Column(name = "is_admin", nullable = false)
    private boolean admin = false;

    @Column(name = "is_builtin", nullable = false)
    private boolean builtin = false;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    public Long getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getLabel() {
        return label;
    }

    public void setLabel(String label) {
        this.label = label;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getModules() {
        return modules;
    }

    public void setModules(String modules) {
        this.modules = modules;
    }

    public boolean isAdmin() {
        return admin;
    }

    public void setAdmin(boolean admin) {
        this.admin = admin;
    }

    public boolean isBuiltin() {
        return builtin;
    }

    public void setBuiltin(boolean builtin) {
        this.builtin = builtin;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }
}
