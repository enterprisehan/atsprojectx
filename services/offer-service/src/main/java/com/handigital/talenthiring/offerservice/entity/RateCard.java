package com.handigital.talenthiring.offerservice.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * The commercial terms negotiated with one candidate under an ACCEPTED offer.
 *
 * offerId is a real foreign key (same database); applicationId, candidateId
 * and jobId are copied from that offer when the card is raised. Lifecycle and
 * field rules are enforced by RateCardRules and RateCardService, not here.
 */
@Entity
@Table(name = "rate_cards")
public class RateCard {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "tenant_id", nullable = false, length = 100, updatable = false)
    private String tenantId;

    /** The ACCEPTED offer a legacy card was raised under; null for a freelancer card raised on the application. */
    @Column(name = "offer_id", updatable = false)
    private UUID offerId;

    @Column(name = "application_id", nullable = false, updatable = false)
    private UUID applicationId;

    @Column(name = "candidate_id", nullable = false, updatable = false)
    private Integer candidateId;

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "role", length = 150)
    private String role;

    @Column(name = "project", length = 150)
    private String project;

    @Enumerated(EnumType.STRING)
    @Column(name = "employment_type", nullable = false, length = 20)
    private EmploymentType employmentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "billing_type", nullable = false, length = 10)
    private BillingType billingType;

    /** ISO 4217 alphabetic code, e.g. INR. */
    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "rate", nullable = false, precision = 12, scale = 2)
    private BigDecimal rate;

    @Column(name = "start_date")
    private LocalDate startDate;

    @Column(name = "end_date")
    private LocalDate endDate;

    @Column(name = "max_hours")
    private Integer maxHours;

    @Column(name = "notes", length = 4000)
    private String notes;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private RateCardStatus status;

    @Column(name = "version", nullable = false)
    private int version;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private Integer createdByUserId;

    @Column(name = "created_by_name", length = 255, updatable = false)
    private String createdByName;

    @Column(name = "sent_at")
    private OffsetDateTime sentAt;

    @Column(name = "accepted_at")
    private OffsetDateTime acceptedAt;

    @Column(name = "revision_notes", length = 2000)
    private String revisionNotes;

    @Column(name = "withdrawn_reason", length = 2000)
    private String withdrawnReason;

    @Column(name = "superseded_at")
    private OffsetDateTime supersededAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    /**
     * The rate_card_versions row holding this card's current terms (V12). Chosen
     * here, before the version row exists: the composite foreign key is checked
     * at commit, and the version is inserted in the same transaction.
     */
    @Column(name = "current_version_id", nullable = false)
    private UUID currentVersionId;

    protected RateCard() {
    }

    public RateCard(String tenantId, Offer offer, Integer createdByUserId, String createdByName) {
        this.tenantId = tenantId;
        this.offerId = offer.getId();
        this.applicationId = offer.getApplicationId();
        this.candidateId = offer.getCandidateId();
        this.jobId = offer.getJobId();
        this.createdByUserId = createdByUserId;
        this.createdByName = createdByName;
        this.status = RateCardStatus.DRAFT;
        this.version = 1;
        this.currentVersionId = UUID.randomUUID();
    }

    /**
     * A freelancer card raised directly on an application (no offer). The
     * application's candidate and job come from application-service.
     */
    public static RateCard forApplication(String tenantId, UUID applicationId, Integer candidateId, UUID jobId,
                                          Integer createdByUserId, String createdByName) {
        RateCard card = new RateCard();
        card.tenantId = tenantId;
        card.applicationId = applicationId;
        card.candidateId = candidateId;
        card.jobId = jobId;
        card.createdByUserId = createdByUserId;
        card.createdByName = createdByName;
        card.status = RateCardStatus.DRAFT;
        card.version = 1;
        card.currentVersionId = UUID.randomUUID();
        return card;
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

    /** Replaces the commercial terms; the caller has validated them together. */
    public void applyTerms(EmploymentType employmentType, BillingType billingType, String currency,
                           BigDecimal rate, Integer maxHours, String role, String project,
                           LocalDate startDate, LocalDate endDate, String notes) {
        this.employmentType = employmentType;
        this.billingType = billingType;
        this.currency = currency;
        this.rate = rate;
        this.maxHours = maxHours;
        this.role = role;
        this.project = project;
        this.startDate = startDate;
        this.endDate = endDate;
        this.notes = notes;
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

    public String getRole() {
        return role;
    }

    public String getProject() {
        return project;
    }

    public EmploymentType getEmploymentType() {
        return employmentType;
    }

    public BillingType getBillingType() {
        return billingType;
    }

    public String getCurrency() {
        return currency;
    }

    public BigDecimal getRate() {
        return rate;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public LocalDate getEndDate() {
        return endDate;
    }

    public Integer getMaxHours() {
        return maxHours;
    }

    public String getNotes() {
        return notes;
    }

    public RateCardStatus getStatus() {
        return status;
    }

    public void setStatus(RateCardStatus status) {
        this.status = status;
    }

    public int getVersion() {
        return version;
    }

    public void setVersion(int version) {
        this.version = version;
    }

    public Integer getCreatedByUserId() {
        return createdByUserId;
    }

    public String getCreatedByName() {
        return createdByName;
    }

    public OffsetDateTime getSentAt() {
        return sentAt;
    }

    public void setSentAt(OffsetDateTime sentAt) {
        this.sentAt = sentAt;
    }

    public OffsetDateTime getAcceptedAt() {
        return acceptedAt;
    }

    public void setAcceptedAt(OffsetDateTime acceptedAt) {
        this.acceptedAt = acceptedAt;
    }

    public String getRevisionNotes() {
        return revisionNotes;
    }

    public void setRevisionNotes(String revisionNotes) {
        this.revisionNotes = revisionNotes;
    }

    public String getWithdrawnReason() {
        return withdrawnReason;
    }

    public void setWithdrawnReason(String withdrawnReason) {
        this.withdrawnReason = withdrawnReason;
    }

    public OffsetDateTime getSupersededAt() {
        return supersededAt;
    }

    public void setSupersededAt(OffsetDateTime supersededAt) {
        this.supersededAt = supersededAt;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public UUID getCurrentVersionId() {
        return currentVersionId;
    }

    public void setCurrentVersionId(UUID currentVersionId) {
        this.currentVersionId = currentVersionId;
    }
}
