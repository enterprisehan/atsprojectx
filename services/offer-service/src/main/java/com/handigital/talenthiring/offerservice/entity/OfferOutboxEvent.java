package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One offer-outcome event waiting to be delivered to Application Service.
 *
 * Written in the same transaction as the offer's status change (see
 * PublicOfferService.respond). The id is the event ID — the idempotency key
 * the receiver sees, and the eventId inside the payload. tenantId comes from
 * the offer row, never from a request.
 */
@Entity
@Table(
        name = "offer_outbox",
        indexes = {
                @Index(name = "ix_offer_outbox_status_next_attempt", columnList = "status,next_attempt_at")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_offer_outbox_offer_event_type", columnNames = {"offer_id", "event_type"})
        }
)
public class OfferOutboxEvent {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    /** Set on offer events; on rate-card events only when the card was raised under an offer. */
    @Column(name = "offer_id", updatable = false)
    private UUID offerId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    /**
     * Rate-card events only (V12): with card_version, application_id and
     * tenant_id this names the exact rate_card_versions row the event is about
     * (fk_offer_outbox_rcv_composite).
     */
    @Column(name = "rate_card_id", updatable = false)
    private UUID rateCardId;

    @Column(name = "card_version", updatable = false)
    private Integer cardVersion;

    @Column(name = "event_type", nullable = false, length = 50, updatable = false)
    private String eventType;

    @Column(name = "event_version", nullable = false, updatable = false)
    private Integer eventVersion;

    /** The event body exactly as it will be sent, as JSON text. */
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

    @Column(name = "delivered_at")
    private OffsetDateTime deliveredAt;

    protected OfferOutboxEvent() {
    }

    /** A new event, due for delivery immediately. */
    public static OfferOutboxEvent pending(UUID eventId, String tenantId, UUID offerId, UUID applicationId,
                                           String eventType, int eventVersion, String payload,
                                           OffsetDateTime now) {
        OfferOutboxEvent event = new OfferOutboxEvent();
        event.id = eventId;
        event.tenantId = tenantId;
        event.offerId = offerId;
        event.applicationId = applicationId;
        event.eventType = eventType;
        event.eventVersion = eventVersion;
        event.payload = payload;
        event.status = OfferOutboxStatus.PENDING;
        event.attempts = 0;
        event.nextAttemptAt = now;
        event.createdAt = now;
        return event;
    }

    /** A new rate-card event, tied to one rate_card_versions row, due immediately. */
    public static OfferOutboxEvent pendingForRateCard(UUID eventId, String tenantId, UUID offerId, UUID applicationId,
                                                      UUID rateCardId, int cardVersion, String eventType,
                                                      int eventVersion, String payload, OffsetDateTime now) {
        OfferOutboxEvent event = pending(eventId, tenantId, offerId, applicationId, eventType, eventVersion,
                payload, now);
        event.rateCardId = rateCardId;
        event.cardVersion = cardVersion;
        return event;
    }

    public UUID getRateCardId() {
        return rateCardId;
    }

    public Integer getCardVersion() {
        return cardVersion;
    }

    /** Max length kept for diagnostics; last_error only ever holds fixed, safe text. */
    static final int MAX_ERROR_LENGTH = 500;

    /** Reserves the event for one worker until {@code until}; if that worker dies it becomes due again. */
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

    public String getEventType() {
        return eventType;
    }

    public Integer getEventVersion() {
        return eventVersion;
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

    public OffsetDateTime getDeliveredAt() {
        return deliveredAt;
    }
}
