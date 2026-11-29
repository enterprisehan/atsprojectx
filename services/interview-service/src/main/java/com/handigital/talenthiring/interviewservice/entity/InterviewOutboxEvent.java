package com.handigital.talenthiring.interviewservice.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One closed panel waiting to be delivered to Application Service.
 *
 * Written in the same transaction as the feedback that closed the panel. The id
 * is the event ID, the idempotency key the receiver sees and the eventId inside
 * the payload. Everything that identifies the event is {@code updatable = false}
 * here and refused by a trigger in the database (V5), so a retry can only ever
 * send what was first stored.
 */
@Entity
@Table(
        name = "interview_outbox",
        indexes = {
                @Index(name = "ix_interview_outbox_status_next_attempt", columnList = "status,next_attempt_at")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_interview_outbox_interview_event", columnNames = {"interview_id", "event_type"})
        }
)
public class InterviewOutboxEvent {

    /** Max length kept for diagnostics; last_error only ever holds fixed, safe text. */
    static final int MAX_ERROR_LENGTH = 500;

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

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
    private InterviewOutboxStatus status;

    @Column(name = "attempts", nullable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private OffsetDateTime nextAttemptAt;

    @Column(name = "claimed_at")
    private OffsetDateTime claimedAt;

    @Column(name = "abandoned_claims", nullable = false)
    private Integer abandonedClaims;

    @Column(name = "last_error", columnDefinition = "TEXT")
    private String lastError;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "delivered_at")
    private OffsetDateTime deliveredAt;

    @Column(name = "satisfied_at")
    private OffsetDateTime satisfiedAt;

    protected InterviewOutboxEvent() {
    }

    /** A new event, due for delivery immediately. */
    public static InterviewOutboxEvent pending(UUID eventId, String tenantId, UUID interviewId, UUID applicationId,
                                               String eventType, int eventVersion, String payload,
                                               OffsetDateTime now) {
        InterviewOutboxEvent event = new InterviewOutboxEvent();
        event.id = eventId;
        event.tenantId = tenantId;
        event.interviewId = interviewId;
        event.applicationId = applicationId;
        event.eventType = eventType;
        event.eventVersion = eventVersion;
        event.payload = payload;
        event.status = InterviewOutboxStatus.PENDING;
        event.attempts = 0;
        event.abandonedClaims = 0;
        event.nextAttemptAt = now;
        event.createdAt = now;
        return event;
    }

    /** Reserves the event for one worker until {@code until}; if that worker dies it becomes due again. */
    public void claim(OffsetDateTime claimedAt, OffsetDateTime until) {
        this.claimedAt = claimedAt;
        this.nextAttemptAt = until;
    }

    /** @return how many claims in a row have now ended with no recorded result */
    public int recordAbandonedClaim() {
        this.abandonedClaims = abandonedClaims + 1;
        return abandonedClaims;
    }

    /** Stops an event that keeps taking its worker down. Crashes are not delivery attempts, so attempts stays as it is. */
    public void markFailedAfterAbandonedClaims(String safeError) {
        this.status = InterviewOutboxStatus.FAILED;
        this.claimedAt = null;
        this.lastError = truncate(safeError);
    }

    /** Also the late upgrade from ALREADY_SATISFIED, which keeps satisfiedAt as the record of what came first. */
    public void markDelivered(OffsetDateTime now) {
        recordResult();
        this.status = InterviewOutboxStatus.DELIVERED;
        this.deliveredAt = now;
        this.lastError = null;
    }

    public void markAlreadySatisfied(OffsetDateTime now) {
        recordResult();
        this.status = InterviewOutboxStatus.ALREADY_SATISFIED;
        this.satisfiedAt = now;
        this.lastError = null;
    }

    public void scheduleRetry(String safeError, OffsetDateTime nextAttempt) {
        recordResult();
        this.nextAttemptAt = nextAttempt;
        this.lastError = truncate(safeError);
    }

    public void markFailed(String safeError) {
        recordResult();
        this.status = InterviewOutboxStatus.FAILED;
        this.lastError = truncate(safeError);
    }

    private void recordResult() {
        this.attempts = attempts + 1;
        this.claimedAt = null;
        this.abandonedClaims = 0;
    }

    /** Puts a FAILED event back in the queue with a fresh set of attempts. Identity and payload stay as they are. */
    public void requeue(OffsetDateTime now) {
        this.status = InterviewOutboxStatus.PENDING;
        this.attempts = 0;
        this.nextAttemptAt = now;
        this.claimedAt = null;
        this.abandonedClaims = 0;
        this.lastError = null;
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

    public UUID getInterviewId() {
        return interviewId;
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

    public InterviewOutboxStatus getStatus() {
        return status;
    }

    public Integer getAttempts() {
        return attempts;
    }

    public OffsetDateTime getNextAttemptAt() {
        return nextAttemptAt;
    }

    public OffsetDateTime getClaimedAt() {
        return claimedAt;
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

    public OffsetDateTime getSatisfiedAt() {
        return satisfiedAt;
    }

    public Integer getAbandonedClaims() {
        return abandonedClaims;
    }
}
