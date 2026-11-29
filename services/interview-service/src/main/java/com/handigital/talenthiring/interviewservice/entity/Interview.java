package com.handigital.talenthiring.interviewservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * A scheduled interview for one application.
 *
 * applicationId, candidateId, jobId and creatorUserId are scalar references to
 * data owned by other services — never JPA relationships. Application pipeline
 * status is not stored here.
 */
@Entity
@Table(
        name = "interviews",
        indexes = {
                @Index(name = "ix_interviews_tenant_scheduled_at", columnList = "tenant_id,scheduled_at"),
                @Index(name = "ix_interviews_tenant_application", columnList = "tenant_id,application_id"),
                @Index(name = "ix_interviews_tenant_candidate", columnList = "tenant_id,candidate_id"),
                @Index(name = "ix_interviews_tenant_job", columnList = "tenant_id,job_id"),
                @Index(name = "ix_interviews_tenant_creator", columnList = "tenant_id,creator_user_id"),
                @Index(name = "ix_interviews_tenant_status_scheduled_at", columnList = "tenant_id,status,scheduled_at")
        }
)
public class Interview {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "creator_user_id", nullable = false, updatable = false)
    private Integer creatorUserId;

    @Column(name = "subject", nullable = false, length = 255)
    private String subject;

    /**
     * Round name as configured on the job (job-service stores rounds as free
     * text per job), e.g. "L1 Interview" or "Technical".
     */
    @Column(name = "round", nullable = false, length = 100)
    private String round;

    @Enumerated(EnumType.STRING)
    @Column(name = "mode", nullable = false, length = 20)
    private InterviewMode mode;

    @Column(name = "scheduled_at", nullable = false)
    private OffsetDateTime scheduledAt;

    @Column(name = "end_at", nullable = false)
    private OffsetDateTime endAt;

    @Column(name = "location", length = 500)
    private String location;

    @Column(name = "join_url", length = 2048)
    private String joinUrl;

    @Column(name = "instructions", columnDefinition = "TEXT")
    private String instructions;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InterviewStatus status;

    @Column(name = "cancelled_at")
    private OffsetDateTime cancelledAt;

    @Column(name = "cancellation_reason", columnDefinition = "TEXT")
    private String cancellationReason;

    /**
     * Set once, when this interview's panel produces its application-status event
     * (InterviewRepository.closePanelIfOpen). Read-only here, so saving an entity
     * loaded before the panel closed can never write it back to null.
     */
    @Column(name = "panel_closed_at", insertable = false, updatable = false)
    private OffsetDateTime panelClosedAt;

    @OneToMany(mappedBy = "interview", cascade = CascadeType.ALL, orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("createdAt ASC")
    private List<InterviewAttendee> attendees = new ArrayList<>();

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Interview() {
    }

    public Interview(String tenantId, UUID applicationId, Integer candidateId, UUID jobId, Integer creatorUserId,
                     String subject, String round, InterviewMode mode,
                     OffsetDateTime scheduledAt, OffsetDateTime endAt) {
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.candidateId = candidateId;
        this.jobId = jobId;
        this.creatorUserId = creatorUserId;
        this.subject = subject;
        this.round = round;
        this.mode = mode;
        this.scheduledAt = scheduledAt;
        this.endAt = endAt;
        this.status = InterviewStatus.SCHEDULED;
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

    /**
     * Adds a panel attendee in this interview's tenant. The email is stored
     * trimmed and lower-cased so the per-interview uniqueness is case-insensitive.
     */
    public InterviewAttendee addAttendee(String email, Integer userId) {
        InterviewAttendee attendee = new InterviewAttendee(this, email, userId);
        attendees.add(attendee);
        return attendee;
    }

    public void removeAttendee(InterviewAttendee attendee) {
        attendees.remove(attendee);
    }

    public void clearAttendees() {
        attendees.clear();
    }

    /**
     * Synchronizes attendee emails in-place to avoid deleting and re-inserting
     * existing attendees, preventing unique constraint conflicts.
     */
    public void syncAttendees(Set<String> newEmails, Function<String, Integer> userIdLookup) {
        if (newEmails == null) {
            return;
        }
        attendees.removeIf(a -> !newEmails.contains(a.getEmail()));
        Set<String> existingEmails = attendees.stream()
                .map(InterviewAttendee::getEmail)
                .collect(Collectors.toSet());
        for (String email : newEmails) {
            if (!existingEmails.contains(email)) {
                Integer userId = userIdLookup != null ? userIdLookup.apply(email) : null;
                attendees.add(new InterviewAttendee(this, email, userId));
            }
        }
    }

    /** Soft cancel — the row stays, with when and why. */
    public void cancel(String reason, OffsetDateTime at) {
        this.status = InterviewStatus.CANCELLED;
        this.cancelledAt = at;
        this.cancellationReason = reason;
    }

    public UUID getId() {
        return id;
    }

    public String getTenantId() {
        return tenantId;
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

    public Integer getCreatorUserId() {
        return creatorUserId;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getRound() {
        return round;
    }

    public void setRound(String round) {
        this.round = round;
    }

    public InterviewMode getMode() {
        return mode;
    }

    public void setMode(InterviewMode mode) {
        this.mode = mode;
    }

    public OffsetDateTime getScheduledAt() {
        return scheduledAt;
    }

    public OffsetDateTime getEndAt() {
        return endAt;
    }

    public void reschedule(OffsetDateTime scheduledAt, OffsetDateTime endAt) {
        this.scheduledAt = scheduledAt;
        this.endAt = endAt;
    }

    public String getLocation() {
        return location;
    }

    public void setLocation(String location) {
        this.location = location;
    }

    public String getJoinUrl() {
        return joinUrl;
    }

    public void setJoinUrl(String joinUrl) {
        this.joinUrl = joinUrl;
    }

    public String getInstructions() {
        return instructions;
    }

    public void setInstructions(String instructions) {
        this.instructions = instructions;
    }

    public InterviewStatus getStatus() {
        return status;
    }

    public OffsetDateTime getCancelledAt() {
        return cancelledAt;
    }

    public String getCancellationReason() {
        return cancellationReason;
    }

    public OffsetDateTime getPanelClosedAt() {
        return panelClosedAt;
    }

    public List<InterviewAttendee> getAttendees() {
        return Collections.unmodifiableList(attendees);
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
