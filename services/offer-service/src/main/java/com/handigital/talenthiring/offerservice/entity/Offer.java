package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * An offer raised against one application.
 *
 * applicationId, candidateId, jobId and creatorUserId are scalar references to
 * data owned by other services — never JPA relationships. candidateName,
 * jobTitle and createdByName are snapshots taken when the offer is raised.
 * Lifecycle rules are enforced by the service layer, not by this entity.
 */
@Entity
@Table(
        name = "offers",
        indexes = {
                @Index(name = "ix_offers_tenant_created_at", columnList = "tenant_id,created_at"),
                @Index(name = "ix_offers_tenant_application", columnList = "tenant_id,application_id"),
                @Index(name = "ix_offers_tenant_candidate", columnList = "tenant_id,candidate_id"),
                @Index(name = "ix_offers_tenant_job", columnList = "tenant_id,job_id"),
                @Index(name = "ix_offers_tenant_creator", columnList = "tenant_id,creator_user_id"),
                @Index(name = "ix_offers_tenant_status_created_at", columnList = "tenant_id,status,created_at")
        },
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_offers_public_token_jti", columnNames = "public_token_jti")
        }
)
public class Offer {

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

    @Column(name = "created_by_name", length = 255, updatable = false)
    private String createdByName;

    @Column(name = "candidate_name", nullable = false, length = 255)
    private String candidateName;

    @Column(name = "job_title", nullable = false, length = 255)
    private String jobTitle;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", nullable = false, length = 20)
    private EmploymentType employmentType;

    @Column(name = "salary", nullable = false, precision = 15, scale = 2)
    private BigDecimal salary;

    /** ISO 4217 alphabetic code, e.g. INR. */
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private OfferStatus status;

    @Column(name = "expires_at")
    private OffsetDateTime expiresAt;

    @Column(name = "accepted_at")
    private OffsetDateTime acceptedAt;

    @Column(name = "declined_at")
    private OffsetDateTime declinedAt;

    @Column(name = "decline_reason", length = 1000)
    private String declineReason;

    @Column(name = "withdrawn_at")
    private OffsetDateTime withdrawnAt;

    /** JWT ID of the current public offer link — never the token itself. */
    @Column(name = "public_token_jti", length = 100)
    private String publicTokenJti;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Offer() {
    }

    public Offer(String tenantId, UUID applicationId, Integer candidateId, UUID jobId,
                 Integer creatorUserId, String createdByName,
                 String candidateName, String jobTitle, EmploymentType employmentType,
                 BigDecimal salary, String currency) {
        this.tenantId = tenantId;
        this.applicationId = applicationId;
        this.candidateId = candidateId;
        this.jobId = jobId;
        this.creatorUserId = creatorUserId;
        this.createdByName = createdByName;
        this.candidateName = candidateName;
        this.jobTitle = jobTitle;
        this.employmentType = employmentType;
        this.salary = salary;
        this.currency = currency;
        this.status = OfferStatus.PENDING;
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

    public String getCreatedByName() {
        return createdByName;
    }

    public String getCandidateName() {
        return candidateName;
    }

    public void setCandidateName(String candidateName) {
        this.candidateName = candidateName;
    }

    public String getJobTitle() {
        return jobTitle;
    }

    public void setJobTitle(String jobTitle) {
        this.jobTitle = jobTitle;
    }

    public EmploymentType getEmploymentType() {
        return employmentType;
    }

    public void setEmploymentType(EmploymentType employmentType) {
        this.employmentType = employmentType;
    }

    public BigDecimal getSalary() {
        return salary;
    }

    public void setSalary(BigDecimal salary) {
        this.salary = salary;
    }

    public String getCurrency() {
        return currency;
    }

    public void setCurrency(String currency) {
        this.currency = currency;
    }

    public OfferStatus getStatus() {
        return status;
    }

    public void setStatus(OfferStatus status) {
        this.status = status;
    }

    public OffsetDateTime getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(OffsetDateTime expiresAt) {
        this.expiresAt = expiresAt;
    }

    public OffsetDateTime getAcceptedAt() {
        return acceptedAt;
    }

    public void setAcceptedAt(OffsetDateTime acceptedAt) {
        this.acceptedAt = acceptedAt;
    }

    public OffsetDateTime getDeclinedAt() {
        return declinedAt;
    }

    public void setDeclinedAt(OffsetDateTime declinedAt) {
        this.declinedAt = declinedAt;
    }

    public String getDeclineReason() {
        return declineReason;
    }

    public void setDeclineReason(String declineReason) {
        this.declineReason = declineReason;
    }

    public OffsetDateTime getWithdrawnAt() {
        return withdrawnAt;
    }

    public void setWithdrawnAt(OffsetDateTime withdrawnAt) {
        this.withdrawnAt = withdrawnAt;
    }

    public String getPublicTokenJti() {
        return publicTokenJti;
    }

    public void setPublicTokenJti(String publicTokenJti) {
        this.publicTokenJti = publicTokenJti;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
