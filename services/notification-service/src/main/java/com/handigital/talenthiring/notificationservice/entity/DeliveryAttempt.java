package com.handigital.talenthiring.notificationservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One attempt to deliver one notification. notificationId is a scalar
 * reference to this service's own notifications table — never a JPA
 * relationship — and tenantId is copied from that notification.
 *
 * Identity, tenant, notification, attempt number, provider and start time are
 * fixed when the attempt starts; complete(...) records the provider's result
 * exactly once.
 */
@Entity
@Table(
        name = "delivery_attempts",
        indexes = {
                @Index(name = "ix_delivery_attempts_status_started_at", columnList = "status,started_at"),
                @Index(name = "ix_delivery_attempts_tenant_notification", columnList = "tenant_id,notification_id")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_delivery_attempts_notification_attempt",
                        columnNames = {"notification_id", "attempt_number"})
        }
)
public class DeliveryAttempt {

    static final int MAX_PROVIDER_MESSAGE_ID_LENGTH = 255;
    static final int MAX_ERROR_MESSAGE_LENGTH = 500;

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "notification_id", nullable = false, updatable = false)
    private UUID notificationId;

    @Column(name = "attempt_number", nullable = false, updatable = false)
    private Integer attemptNumber;

    @Column(name = "provider", nullable = false, length = 50, updatable = false)
    private String provider;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 30)
    private DeliveryAttemptStatus status;

    @Column(name = "provider_message_id", length = 255)
    private String providerMessageId;

    @Column(name = "error_code", length = 50)
    private String errorCode;

    @Column(name = "error_message", length = 500)
    private String errorMessage;

    @Column(name = "started_at", nullable = false, updatable = false)
    private OffsetDateTime startedAt;

    @Column(name = "completed_at")
    private OffsetDateTime completedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected DeliveryAttempt() {
    }

    /** A running attempt, written when the dispatcher claims the notification. */
    public static DeliveryAttempt started(String tenantId, UUID notificationId, int attemptNumber,
                                          String provider, OffsetDateTime now) {
        DeliveryAttempt attempt = new DeliveryAttempt();
        attempt.tenantId = tenantId;
        attempt.notificationId = notificationId;
        attempt.attemptNumber = attemptNumber;
        attempt.provider = provider;
        attempt.status = DeliveryAttemptStatus.STARTED;
        attempt.startedAt = now;
        return attempt;
    }

    /** Records the provider's result; an attempt completes exactly once. */
    public void complete(DeliveryAttemptStatus result, String providerMessageId, String errorCode,
                         String errorMessage, OffsetDateTime now) {
        if (this.status != DeliveryAttemptStatus.STARTED) {
            throw new IllegalStateException("Delivery attempt " + id + " is already " + status);
        }
        if (result == DeliveryAttemptStatus.STARTED) {
            throw new IllegalArgumentException("An attempt cannot complete as STARTED");
        }
        boolean succeeded = result == DeliveryAttemptStatus.SUCCEEDED;
        this.status = result;
        this.providerMessageId = succeeded ? truncate(providerMessageId, MAX_PROVIDER_MESSAGE_ID_LENGTH) : null;
        this.errorCode = succeeded ? null : errorCode;
        this.errorMessage = succeeded ? null : truncate(errorMessage, MAX_ERROR_MESSAGE_LENGTH);
        this.completedAt = now.isBefore(startedAt) ? startedAt : now;
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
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

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public UUID getNotificationId() {
        return notificationId;
    }

    public Integer getAttemptNumber() {
        return attemptNumber;
    }

    public String getProvider() {
        return provider;
    }

    public DeliveryAttemptStatus getStatus() {
        return status;
    }

    public String getProviderMessageId() {
        return providerMessageId;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public OffsetDateTime getStartedAt() {
        return startedAt;
    }

    public OffsetDateTime getCompletedAt() {
        return completedAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
