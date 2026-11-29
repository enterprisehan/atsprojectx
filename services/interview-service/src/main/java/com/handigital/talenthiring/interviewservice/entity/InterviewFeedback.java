package com.handigital.talenthiring.interviewservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * One panelist's structured evaluation of an interview: exactly one scorecard
 * per tenant, interview and author. creatorUserId is the author and never
 * changes, whoever edits the row later.
 */
@Entity
@Table(
        name = "interview_feedback",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_interview_feedback_tenant_interview_author",
                        columnNames = {"tenant_id", "interview_id", "creator_user_id"})
        },
        indexes = {
                @Index(name = "ix_interview_feedback_tenant_application", columnList = "tenant_id,application_id"),
                @Index(name = "ix_interview_feedback_tenant_interview", columnList = "tenant_id,interview_id")
        }
)
public class InterviewFeedback {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    @Column(name = "interview_id", nullable = false, updatable = false)
    private UUID interviewId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "creator_user_id", nullable = false, updatable = false)
    private Integer creatorUserId;

    @Column(name = "updated_by_user_id")
    private Integer updatedByUserId;

    @Column(name = "technical_rating", nullable = false)
    private Integer technicalRating;

    @Column(name = "domain_rating", nullable = false)
    private Integer domainRating;

    @Column(name = "communication_rating", nullable = false)
    private Integer communicationRating;

    @Column(name = "strengths", columnDefinition = "TEXT")
    private String strengths;

    @Column(name = "weaknesses", columnDefinition = "TEXT")
    private String weaknesses;

    @Column(name = "comments", columnDefinition = "TEXT")
    private String comments;

    @Enumerated(EnumType.STRING)
    @Column(name = "recommendation", nullable = false, length = 20)
    private HiringRecommendation recommendation;

    @Column(name = "status_synchronized")
    private Boolean statusSynchronized;

    @Column(name = "sync_status", length = 32)
    private String syncStatus;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected InterviewFeedback() {
        // JPA
    }

    public InterviewFeedback(
            String tenantId,
            UUID interviewId,
            UUID applicationId,
            Integer candidateId,
            Integer creatorUserId,
            Integer technicalRating,
            Integer domainRating,
            Integer communicationRating,
            String strengths,
            String weaknesses,
            String comments,
            HiringRecommendation recommendation,
            OffsetDateTime createdAt
    ) {
        this(
                tenantId,
                interviewId,
                applicationId,
                candidateId,
                creatorUserId,
                technicalRating,
                domainRating,
                communicationRating,
                strengths,
                weaknesses,
                comments,
                recommendation,
                null,
                null,
                createdAt
        );
    }

    public InterviewFeedback(
            String tenantId,
            UUID interviewId,
            UUID applicationId,
            Integer candidateId,
            Integer creatorUserId,
            Integer technicalRating,
            Integer domainRating,
            Integer communicationRating,
            String strengths,
            String weaknesses,
            String comments,
            HiringRecommendation recommendation,
            Boolean statusSynchronized,
            String syncStatus,
            OffsetDateTime createdAt
    ) {
        this.tenantId = tenantId;
        this.interviewId = interviewId;
        this.applicationId = applicationId;
        this.candidateId = candidateId;
        this.creatorUserId = creatorUserId;
        this.technicalRating = technicalRating;
        this.domainRating = domainRating;
        this.communicationRating = communicationRating;
        this.strengths = strengths;
        this.weaknesses = weaknesses;
        this.comments = comments;
        this.recommendation = recommendation;
        this.statusSynchronized = statusSynchronized;
        this.syncStatus = syncStatus;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    public void update(
            Integer technicalRating,
            Integer domainRating,
            Integer communicationRating,
            String strengths,
            String weaknesses,
            String comments,
            HiringRecommendation recommendation,
            Integer updatedByUserId,
            OffsetDateTime updatedAt
    ) {
        this.technicalRating = technicalRating;
        this.domainRating = domainRating;
        this.communicationRating = communicationRating;
        this.strengths = strengths;
        this.weaknesses = weaknesses;
        this.comments = comments;
        this.recommendation = recommendation;
        this.updatedByUserId = updatedByUserId;
        this.updatedAt = updatedAt;
    }

    public void markSyncStatus(Boolean statusSynchronized, String syncStatus) {
        this.statusSynchronized = statusSynchronized;
        this.syncStatus = syncStatus;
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

    public Integer getCandidateId() {
        return candidateId;
    }

    public Integer getCreatorUserId() {
        return creatorUserId;
    }

    public Integer getUpdatedByUserId() {
        return updatedByUserId;
    }

    public Boolean getStatusSynchronized() {
        return statusSynchronized;
    }

    public String getSyncStatus() {
        return syncStatus;
    }

    public Integer getTechnicalRating() {
        return technicalRating;
    }

    public Integer getDomainRating() {
        return domainRating;
    }

    public Integer getCommunicationRating() {
        return communicationRating;
    }

    public String getStrengths() {
        return strengths;
    }

    public String getWeaknesses() {
        return weaknesses;
    }

    public String getComments() {
        return comments;
    }

    public HiringRecommendation getRecommendation() {
        return recommendation;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
