package com.handigital.talenthiring.notificationservice.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One notification a producer asked for: one recipient, one type, for one
 * producer event.
 *
 * tenantId and sourceService come from the verified service token, never from
 * a request body. recipientId is a scalar reference to data owned by another
 * service — never a JPA relationship. variables and secureLinks are JSON text
 * kept in separate columns; secureLinks holds opaque resolver references only,
 * never a token or a URL carrying one.
 *
 * Everything except status, nextAttemptAt and updatedAt is fixed at intake.
 * Intake creates it QUEUED and due at once; only the dispatcher moves it on
 * (see NotificationStatus). nextAttemptAt is internal delivery scheduling and
 * is never part of an API response.
 */
@Entity
@Table(
        name = "notifications",
        indexes = {
                @Index(name = "ix_notifications_tenant_created_at", columnList = "tenant_id,created_at"),
                @Index(name = "ix_notifications_tenant_status_created_at", columnList = "tenant_id,status,created_at"),
                @Index(name = "ix_notifications_tenant_recipient", columnList = "tenant_id,recipient_type,recipient_id"),
                @Index(name = "ix_notifications_status_created_at", columnList = "status,created_at")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_notifications_idempotency", columnNames = {
                        "tenant_id", "source_service", "source_event_id",
                        "notification_type", "recipient_type", "recipient_id"})
        }
)
public class Notification {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "source_service", nullable = false, length = 100, updatable = false)
    private String sourceService;

    @Column(name = "source_event_id", nullable = false, updatable = false)
    private UUID sourceEventId;

    @Column(name = "notification_type", nullable = false, length = 100, updatable = false)
    private String notificationType;

    @Column(name = "template_version", updatable = false)
    private Integer templateVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "recipient_type", nullable = false, length = 30, updatable = false)
    private RecipientType recipientType;

    @Column(name = "recipient_id", nullable = false, length = 100, updatable = false)
    private String recipientId;

    @Column(name = "recipient_email", nullable = false, length = 320, updatable = false)
    private String recipientEmail;

    @Column(name = "recipient_name", length = 255, updatable = false)
    private String recipientName;

    /** Template variables, as JSON text. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "variables", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String variables;

    /** Opaque resolver references, as JSON text; null when the notification has no links. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "secure_links", columnDefinition = "jsonb", updatable = false)
    private String secureLinks;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private NotificationStatus status;

    @Column(name = "correlation_id", length = 100, updatable = false)
    private String correlationId;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private OffsetDateTime occurredAt;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    /** Earliest time the dispatcher may claim it (V3); pushed out by each retryable failure. */
    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Notification() {
    }

    /** A newly accepted notification; always starts QUEUED. */
    public Notification(String tenantId, String sourceService, UUID sourceEventId,
                        String notificationType, Integer templateVersion,
                        RecipientType recipientType, String recipientId,
                        String recipientEmail, String recipientName,
                        String variables, String secureLinks,
                        String correlationId, OffsetDateTime occurredAt, String requestFingerprint) {
        this.tenantId = tenantId;
        this.sourceService = sourceService;
        this.sourceEventId = sourceEventId;
        this.notificationType = notificationType;
        this.templateVersion = templateVersion;
        this.recipientType = recipientType;
        this.recipientId = recipientId;
        this.recipientEmail = recipientEmail;
        this.recipientName = recipientName;
        this.variables = variables;
        this.secureLinks = secureLinks;
        this.correlationId = correlationId;
        this.occurredAt = occurredAt;
        this.requestFingerprint = requestFingerprint;
        this.status = NotificationStatus.QUEUED;
    }

    /** The provider reported SUCCESS for this dispatcher's claim. */
    public void markSent() {
        completeProcessing(NotificationStatus.SENT);
    }

    /**
     * Finished without success for good: a permanent failure, or a retryable
     * one with no attempts left (the attempt rows say which).
     */
    public void markFailed() {
        completeProcessing(NotificationStatus.FAILED);
    }

    /** A retryable failure with attempts left: back to QUEUED, not claimable before {@code nextAttempt}. */
    public void scheduleRetry(OffsetDateTime nextAttempt) {
        if (nextAttempt == null) {
            throw new IllegalArgumentException("nextAttempt is required");
        }
        completeProcessing(NotificationStatus.QUEUED);
        this.nextAttemptAt = nextAttempt;
    }

    private void completeProcessing(NotificationStatus outcome) {
        if (this.status != NotificationStatus.PROCESSING) {
            throw new IllegalStateException("Notification " + id + " is " + status + ", not PROCESSING");
        }
        this.status = outcome;
    }

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        this.createdAt = now;
        this.updatedAt = now;
        if (this.nextAttemptAt == null) {
            this.nextAttemptAt = now;
        }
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

    public String getSourceService() {
        return sourceService;
    }

    public UUID getSourceEventId() {
        return sourceEventId;
    }

    public String getNotificationType() {
        return notificationType;
    }

    public Integer getTemplateVersion() {
        return templateVersion;
    }

    public RecipientType getRecipientType() {
        return recipientType;
    }

    public String getRecipientId() {
        return recipientId;
    }

    public String getRecipientEmail() {
        return recipientEmail;
    }

    public String getRecipientName() {
        return recipientName;
    }

    public String getVariables() {
        return variables;
    }

    public String getSecureLinks() {
        return secureLinks;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public String getCorrelationId() {
        return correlationId;
    }

    public OffsetDateTime getOccurredAt() {
        return occurredAt;
    }

    public String getRequestFingerprint() {
        return requestFingerprint;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
