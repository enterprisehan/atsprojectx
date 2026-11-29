package com.handigital.talenthiring.authservice.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One CANDIDATE_ACTIVATION notification Auth will ask Notification Service to
 * send (V8). Written in the same transaction that issues the activation token,
 * exactly one per token.
 *
 * The id is the event ID — Notification Service's idempotency key and the
 * eventId inside the payload. The payload is the Notification intake request
 * exactly as it will be sent: no URL, token, seed or hash, only the opaque
 * link reference. tenantId comes from the token row, never from a request; it
 * is not in the payload, because Notification takes the tenant from the
 * service token.
 */
@Entity
@Table(
        name = "candidate_activation_outbox",
        indexes = {
                @Index(name = "ix_candidate_activation_outbox_status_next_attempt", columnList = "status,next_attempt_at"),
                @Index(name = "ix_candidate_activation_outbox_tenant_user", columnList = "tenant_id,user_id")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_candidate_activation_outbox_token", columnNames = {"activation_token_id"})
        }
)
public class CandidateActivationOutboxEvent {

    public static final String CANDIDATE_ACTIVATION = "CANDIDATE_ACTIVATION";

    /** Max length kept for diagnostics; last_error only ever holds fixed, safe text. */
    static final int MAX_ERROR_LENGTH = 500;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "user_id", nullable = false, updatable = false)
    private Integer userId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "activation_token_id", nullable = false, updatable = false)
    private UUID activationTokenId;

    @Column(name = "notification_type", nullable = false, length = 50, updatable = false)
    private String notificationType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    @Column(name = "link_ref", nullable = false, length = 100, updatable = false)
    private String linkRef;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private NotificationOutboxStatus status;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Column(name = "delivered_at")
    private OffsetDateTime deliveredAt;

    protected CandidateActivationOutboxEvent() {
    }

    /** A new event for this token, due for delivery immediately. */
    public static CandidateActivationOutboxEvent queue(UUID eventId, CandidateActivationToken token, Integer candidateId,
                                                       int eventVersion, String payload, OffsetDateTime now) {
        CandidateActivationOutboxEvent event = new CandidateActivationOutboxEvent();
        event.id = eventId;
        event.tenantId = token.getTenantId();
        event.userId = token.getUserId();
        event.candidateId = candidateId;
        event.activationTokenId = token.getId();
        event.notificationType = CANDIDATE_ACTIVATION;
        event.eventVersion = eventVersion;
        event.linkRef = token.getLinkRef();
        event.payload = payload;
        event.status = NotificationOutboxStatus.PENDING;
        event.attempts = 0;
        event.nextAttemptAt = now;
        event.createdAt = now;
        event.updatedAt = now;
        return event;
    }

    /** Reserves the event for one relay worker until {@code until}; if that worker dies it becomes due again. */
    public void claimUntil(OffsetDateTime until) {
        this.nextAttemptAt = until;
    }

    public void markDelivered(OffsetDateTime now) {
        this.attempts = attempts + 1;
        this.status = NotificationOutboxStatus.DELIVERED;
        this.deliveredAt = now;
        this.lastError = null;
    }

    public void scheduleRetry(String safeError, OffsetDateTime nextAttempt) {
        this.attempts = attempts + 1;
        this.nextAttemptAt = nextAttempt;
        this.lastError = truncate(safeError);
    }

    public void markFailed(String safeError) {
        this.attempts = attempts + 1;
        this.status = NotificationOutboxStatus.FAILED;
        this.lastError = truncate(safeError);
    }

    private static String truncate(String text) {
        if (text == null) {
            return null;
        }
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    @PreUpdate
    protected void onUpdate() {
        this.updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public Integer getUserId() {
        return userId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public UUID getActivationTokenId() {
        return activationTokenId;
    }

    public String getNotificationType() {
        return notificationType;
    }

    public Integer getEventVersion() {
        return eventVersion;
    }

    public String getLinkRef() {
        return linkRef;
    }

    public String getPayload() {
        return payload;
    }

    public NotificationOutboxStatus getStatus() {
        return status;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public String getLastError() {
        return lastError;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getDeliveredAt() {
        return deliveredAt;
    }

    @Override
    public String toString() {
        return "CandidateActivationOutboxEvent[id=" + id + ", userId=" + userId + ", status=" + status
                + ", payload redacted]";
    }
}
