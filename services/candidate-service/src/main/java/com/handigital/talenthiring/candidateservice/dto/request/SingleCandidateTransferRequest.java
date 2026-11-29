package com.handigital.talenthiring.candidateservice.dto.request;

import com.fasterxml.jackson.annotation.JsonProperty;

public class SingleCandidateTransferRequest {

    private String recruiter;

    @JsonProperty("to_recruiter")
    private String toRecruiterSnake;

    private String toRecruiter;

    public SingleCandidateTransferRequest() {
    }

    public SingleCandidateTransferRequest(String recruiter) {
        this.recruiter = recruiter;
    }

    public String getTargetRecruiter() {
        if (recruiter != null && !recruiter.isBlank()) {
            return recruiter;
        }
        if (toRecruiter != null && !toRecruiter.isBlank()) {
            return toRecruiter;
        }
        if (toRecruiterSnake != null && !toRecruiterSnake.isBlank()) {
            return toRecruiterSnake;
        }
        return null;
    }

    public String getRecruiter() {
        return recruiter;
    }

    public void setRecruiter(String recruiter) {
        this.recruiter = recruiter;
    }

    public String getToRecruiter() {
        return toRecruiter;
    }

    public void setToRecruiter(String toRecruiter) {
        this.toRecruiter = toRecruiter;
    }

    public String getToRecruiterSnake() {
        return toRecruiterSnake;
    }

    public void setToRecruiterSnake(String toRecruiterSnake) {
        this.toRecruiterSnake = toRecruiterSnake;
    }
}
