package com.handigital.talenthiring.applicationservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Immutable audit trail of every application status transition. Written
 * exactly once per successful transition — never updated, never deleted.
 *
 * {@code actorUserId}/{@code actorRole} come from the authenticated JWT for
 * staff-driven transitions, and are {@code null} for the two candidate-facing,
 * public-token-driven transitions (logistics submission, JD confirmation/
 * decline) — those are recorded with {@code actorRole = "candidate"} instead.
 */
@Entity
@Table(
        name = "application_status_history",
        indexes = {
                @Index(name = "ix_app_status_history_tenant_app", columnList = "tenant_id,application_id"),
                @Index(name = "ix_app_status_history_created_at", columnList = "created_at")
        }
)
public class ApplicationStatusHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "from_status", length = 50, updatable = false)
    private String fromStatus;

    @Column(name = "to_status", nullable = false, length = 50, updatable = false)
    private String toStatus;

    @Column(name = "action", length = 50, updatable = false)
    private String action;

    @Column(name = "reason", columnDefinition = "TEXT", updatable = false)
    private String reason;

    @Column(name = "actor_user_id", updatable = false)
    private Integer actorUserId;

    @Column(name = "actor_role", length = 50, updatable = false)
    private String actorRole;

    @Column(name = "correlation_id", length = 100, updatable = false)
    private String correlationId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected ApplicationStatusHistory() {
    }

    public ApplicationStatusHistory(UUID applicationId, String tenantId, String fromStatus, String toStatus,
                                     String action, String reason, Integer actorUserId, String actorRole,
                                     String correlationId) {
        this.applicationId = applicationId;
        this.tenantId = tenantId;
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
        this.action = action;
        this.reason = reason;
        this.actorUserId = actorUserId;
        this.actorRole = actorRole;
        this.correlationId = correlationId;
    }

    @PrePersist
    protected void onCreate() {
        this.createdAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public String getFromStatus() {
        return fromStatus;
    }

    public String getToStatus() {
        return toStatus;
    }

    public String getAction() {
        return action;
    }

    public String getReason() {
        return reason;
    }

    public Integer getActorUserId() {
        return actorUserId;
    }

    public String getActorRole() {
        return actorRole;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
