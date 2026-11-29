package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One notification Offer Service will ask Notification Service to send.
 *
 * Written in the same transaction that creates the offer. The id is the event
 * ID — Notification Service's idempotency key and the eventId inside the
 * payload — and the payload is the Notification intake request exactly as it
 * will be sent. tenantId comes from the offer row, never from a request; it
 * is not in the payload, because Notification takes the tenant from the
 * service token. Nothing delivers these rows yet (the relay is a later step).
 */
@Entity
@Table(
        name = "offer_notification_outbox",
        indexes = {
                @Index(name = "ix_offer_notification_outbox_status_next_attempt", columnList = "status,next_attempt_at"),
                @Index(name = "ix_offer_notification_outbox_tenant_offer", columnList = "tenant_id,offer_id")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_offer_notification_outbox_offer_type",
                        columnNames = {"offer_id", "notification_type"})
        }
)
public class OfferNotificationOutboxEvent {

    public static final String OFFER_REVIEW_LINK = "OFFER_REVIEW_LINK";
    public static final String RECIPIENT_CANDIDATE = "CANDIDATE";

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "offer_id", nullable = false, updatable = false)
    private UUID offerId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "notification_type", nullable = false, length = 50, updatable = false)
    private String notificationType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    @Column(name = "recipient_type", nullable = false, length = 20, updatable = false)
    private String recipientType;

    @Column(name = "recipient_id", nullable = false, length = 100, updatable = false)
    private String recipientId;

    @Column(name = "link_ref", nullable = false, length = 100, updatable = false)
    private String linkRef;

    /** The Notification intake body exactly as it will be sent, as JSON text. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String payload;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OfferOutboxStatus status;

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

    protected OfferNotificationOutboxEvent() {
    }

    /** A new OFFER_REVIEW_LINK event for a candidate, due for delivery immediately. */
    public static OfferNotificationOutboxEvent offerReviewLink(UUID eventId, Offer offer, int eventVersion,
                                                               String linkRef, String payload, OffsetDateTime now) {
        OfferNotificationOutboxEvent event = new OfferNotificationOutboxEvent();
        event.id = eventId;
        event.tenantId = offer.getTenantId();
        event.offerId = offer.getId();
        event.applicationId = offer.getApplicationId();
        event.candidateId = offer.getCandidateId();
        event.jobId = offer.getJobId();
        event.notificationType = OFFER_REVIEW_LINK;
        event.eventVersion = eventVersion;
        event.recipientType = RECIPIENT_CANDIDATE;
        event.recipientId = String.valueOf(offer.getCandidateId());
        event.linkRef = linkRef;
        event.payload = payload;
        event.status = OfferOutboxStatus.PENDING;
        event.attempts = 0;
        event.nextAttemptAt = now;
        event.createdAt = now;
        event.updatedAt = now;
        return event;
    }

    /** Max length kept for diagnostics; last_error only ever holds fixed, safe text. */
    static final int MAX_ERROR_LENGTH = 500;

    /** Reserves the event for one relay worker until {@code until}; if that worker dies it becomes due again. */
    public void claimUntil(OffsetDateTime until) {
        this.nextAttemptAt = until;
    }

    public void markDelivered(OffsetDateTime now) {
        this.attempts = attempts + 1;
        this.status = OfferOutboxStatus.DELIVERED;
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
        this.status = OfferOutboxStatus.FAILED;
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

    public UUID getOfferId() {
        return offerId;
    }

    public UUID getApplicationId() {
        return applicationId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getNotificationType() {
        return notificationType;
    }

    public Integer getEventVersion() {
        return eventVersion;
    }

    public String getRecipientType() {
        return recipientType;
    }

    public String getRecipientId() {
        return recipientId;
    }

    public String getLinkRef() {
        return linkRef;
    }

    public String getPayload() {
        return payload;
    }

    public OfferOutboxStatus getStatus() {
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

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public OffsetDateTime getDeliveredAt() {
        return deliveredAt;
    }

    @Override
    public String toString() {
        return "OfferNotificationOutboxEvent[id=" + id + ", offerId=" + offerId + ", type=" + notificationType
                + ", status=" + status + ", payload redacted]";
    }
}
