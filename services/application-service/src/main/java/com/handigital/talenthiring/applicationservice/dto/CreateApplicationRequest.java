package com.handigital.talenthiring.applicationservice.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public class CreateApplicationRequest {

    @NotNull
    private Integer candidateId;

    @NotNull
    private UUID jobId;

    @NotBlank
    @Size(max = 50)
    private String source;

    private UUID resumeDocumentId;

    private String resume;

    private String answers;

    private String logistics;

    private String recruiter;

    private Integer recruiterUserId;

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

    public UUID getResumeDocumentId() {
        return resumeDocumentId;
    }

    public void setResumeDocumentId(UUID resumeDocumentId) {
        this.resumeDocumentId = resumeDocumentId;
    }

    public String getResume() {
        return resume;
    }

    public void setResume(String resume) {
        this.resume = resume;
    }

    public String getAnswers() {
        return answers;
    }

    public void setAnswers(String answers) {
        this.answers = answers;
    }

    public String getLogistics() {
        return logistics;
    }

    public void setLogistics(String logistics) {
        this.logistics = logistics;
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