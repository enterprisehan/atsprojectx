package com.handigital.talenthiring.jobservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One tenant's business option (V19), e.g. the HOURLY pricing model. Jobs and
 * APIs identify it by its immutable {@code code}; the label is display-only and
 * may be edited. Never deleted: deactivated options stay valid on the jobs that
 * already use them (database trigger trg_job_options_protect).
 */
@Entity
@Table(name = "job_options")
public class JobOption {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "category_code", nullable = false, length = 40, updatable = false)
    private String categoryCode;

    @Column(name = "code", nullable = false, length = 50, updatable = false)
    private String code;

    @Column(name = "label", nullable = false, length = 100)
    private String label;

    @Column(name = "description", length = 500)
    private String description;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "active", nullable = false)
    private boolean active = true;

    @Column(name = "system_default", nullable = false, updatable = false)
    private boolean systemDefault;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "attributes", nullable = false, columnDefinition = "jsonb")
    private Map<String, Object> attributes = new LinkedHashMap<>();

    @Version
    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_by_user_id", updatable = false)
    private Integer createdByUserId;

    @Column(name = "updated_by_user_id")
    private Integer updatedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected JobOption() {
    }

    public JobOption(String tenantId, String categoryCode, String code, String label, String description,
                     int sortOrder, Map<String, Object> attributes, Integer createdByUserId) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.categoryCode = categoryCode;
        this.code = code;
        this.label = label;
        this.description = description;
        this.sortOrder = sortOrder;
        this.attributes = attributes == null ? new LinkedHashMap<>() : new LinkedHashMap<>(attributes);
        this.createdByUserId = createdByUserId;
        this.updatedByUserId = createdByUserId;
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public void edit(String label, String description, int sortOrder, Map<String, Object> attributes,
                     Integer updatedByUserId) {
        this.label = label;
        this.description = description;
        this.sortOrder = sortOrder;
        this.attributes = attributes == null ? new LinkedHashMap<>() : new LinkedHashMap<>(attributes);
        this.updatedByUserId = updatedByUserId;
    }

    public void setActive(boolean active, Integer updatedByUserId) {
        this.active = active;
        this.updatedByUserId = updatedByUserId;
    }

    /** A string attribute, or null when absent. */
    public String stringAttribute(String key) {
        Object value = getAttributes().get(key);
        return value == null ? null : value.toString();
    }

    public boolean booleanAttribute(String key) {
        return Boolean.TRUE.equals(getAttributes().get(key));
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getCategoryCode() {
        return categoryCode;
    }

    public String getCode() {
        return code;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public boolean isActive() {
        return active;
    }

    public boolean isSystemDefault() {
        return systemDefault;
    }

    public Map<String, Object> getAttributes() {
        return attributes == null ? Map.of() : attributes;
    }

    public int getVersion() {
        return version;
    }

    public Integer getCreatedByUserId() {
        return createdByUserId;
    }

    public Integer getUpdatedByUserId() {
        return updatedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
