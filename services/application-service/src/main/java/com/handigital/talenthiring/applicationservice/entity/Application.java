package com.handigital.talenthiring.applicationservice.entity;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Uniqueness for (tenant_id, candidate_id, job_id) is enforced by a partial
 * unique index (see {@code V7__partial_unique_duplicate_constraint.sql}),
 * not a JPA {@code @UniqueConstraint} — a plain constraint cannot express
 * "unique among non-duplicate rows only", which is the actual rule (a
 * duplicate-flagged historical row is allowed to coexist with the live one).
 */
@Entity
@Table(name = "applications")
public class Application {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "candidate_id", nullable = false)
    private Integer candidateId;

    @Column(name = "tenant_id", nullable = false, length = 100)
    private String tenantId;

    @Column(name = "job_id", nullable = false)
    private UUID jobId;

    @Column(name = "source", nullable = false, length = 50)
    private String source;

    /**
     * Display-only snapshot captured at creation time (see
     * V9__add_candidate_and_job_display_snapshot.sql) — used only by the
     * public logistics/JD-confirmation pages, which have no staff JWT to
     * look these up live. Never authoritative; candidate-service/job-service
     * remain the source of truth for the real name/title.
     */
    @Column(name = "candidate_name", length = 200)
    private String candidateName;

    @Column(name = "job_title", length = 200)
    private String jobTitle;

    @Column(name = "job_description", columnDefinition = "TEXT")
    private String jobDescription;

    @Column(name = "jd_document_id")
    private UUID jdDocumentId;

    @Column(name = "recruiter", length = 100)
    private String recruiter;

    @Column(name = "recruiter_user_id")
    private Integer recruiterUserId;

    @Column(name = "status", nullable = false, length = 50)
    private String status = "SCREENING";

    @Column(name = "resume_document_id")
    private UUID resumeDocumentId;

    @Column(name = "resume_present", nullable = false)
    private Boolean resumePresent = false;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "answers", columnDefinition = "jsonb")
    private String answers;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "ai_screening_result", columnDefinition = "jsonb")
    private String aiScreeningResult;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "logistics", columnDefinition = "jsonb")
    private String logistics;

    @Column(name = "logistics_submitted_at")
    private OffsetDateTime logisticsSubmittedAt;

    @Column(name = "jd_confirmed_at")
    private OffsetDateTime jdConfirmedAt;

    @Column(name = "is_duplicate", nullable = false)
    private Boolean duplicate = false;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @PrePersist
    protected void onCreate() {
        OffsetDateTime now = OffsetDateTime.now();
        createdAt = now;
        updatedAt = now;
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = OffsetDateTime.now();
    }

    public UUID getId() {
        return id;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public UUID getJobId() {
        return jobId;
    }

    public void setJobId(UUID jobId) {
        this.jobId = jobId;
    }

    public String getSource() {
        return source;
    }

    public void setSource(String source) {
        this.source = source;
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

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public UUID getResumeDocumentId() {
        return resumeDocumentId;
    }

    public void setResumeDocumentId(UUID resumeDocumentId) {
        this.resumeDocumentId = resumeDocumentId;
        this.resumePresent = (resumeDocumentId != null);
    }

    public Boolean getResumePresent() {
        return resumePresent != null && resumePresent;
    }

    public void setResumePresent(Boolean resumePresent) {
        this.resumePresent = resumePresent;
    }

    public String getAnswers() {
        return answers;
    }

    public void setAnswers(String answers) {
        this.answers = answers;
    }

    public String getAiScreeningResult() {
        return aiScreeningResult;
    }

    public void setAiScreeningResult(String aiScreeningResult) {
        this.aiScreeningResult = aiScreeningResult;
    }

    public String getLogistics() {
        return logistics;
    }

    public void setLogistics(String logistics) {
        this.logistics = logistics;
    }

    public OffsetDateTime getLogisticsSubmittedAt() {
        return logisticsSubmittedAt;
    }

    public void setLogisticsSubmittedAt(OffsetDateTime logisticsSubmittedAt) {
        this.logisticsSubmittedAt = logisticsSubmittedAt;
    }

    public OffsetDateTime getJdConfirmedAt() {
        return jdConfirmedAt;
    }

    public void setJdConfirmedAt(OffsetDateTime jdConfirmedAt) {
        this.jdConfirmedAt = jdConfirmedAt;
    }

    public Boolean getDuplicate() {
        return duplicate;
    }

    public void setDuplicate(Boolean duplicate) {
        this.duplicate = duplicate;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public String getJobDescription() {
        return jobDescription;
    }

    public void setJobDescription(String jobDescription) {
        this.jobDescription = jobDescription;
    }

    public UUID getJdDocumentId() {
        return jdDocumentId;
    }

    public void setJdDocumentId(UUID jdDocumentId) {
        this.jdDocumentId = jdDocumentId;
    }

    public String getRecruiter() {
        return recruiter;
    }

    public void setRecruiter(String recruiter) {
        this.recruiter = recruiter;
    }

    public Integer getRecruiterUserId() {
        return recruiterUserId;
    }

    public void setRecruiterUserId(Integer recruiterUserId) {
        this.recruiterUserId = recruiterUserId;
    }
}