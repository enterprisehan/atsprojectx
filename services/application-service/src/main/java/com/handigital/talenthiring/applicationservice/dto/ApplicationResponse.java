package com.handigital.talenthiring.applicationservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

public class ApplicationResponse {

    private UUID id;
    private String tenantId;
    private Integer candidateId;
    private UUID jobId;
    private String source;
    private String status;
    private UUID resumeDocumentId;
    private Boolean resumePresent;
    private String answers;
    private String aiScreeningResult;
    private String logistics;
    private OffsetDateTime logisticsSubmittedAt;
    private OffsetDateTime jdConfirmedAt;
    private Boolean duplicate;
    private String recruiter;
    private Integer recruiterUserId;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getTenantId() {
        return tenantId;
    }

    public void setTenantId(String tenantId) {
        this.tenantId = tenantId;
    }

    public Integer getCandidateId() {
        return candidateId;
    }

    public void setCandidateId(Integer candidateId) {
        this.candidateId = candidateId;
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
    }

    public Boolean getResumePresent() {
        return resumePresent;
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

    public void setCreatedAt(OffsetDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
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