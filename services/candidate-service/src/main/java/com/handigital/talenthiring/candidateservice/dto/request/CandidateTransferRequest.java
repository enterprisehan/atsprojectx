package com.handigital.talenthiring.candidateservice.dto.request;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

public class CandidateTransferRequest {

    @NotBlank
    private String fromRecruiter;

    @NotBlank
    private String toRecruiter;

    private List<Integer> ids;

    public CandidateTransferRequest() {
    }

    public String getFromRecruiter() {
        return fromRecruiter;
    }

    public void setFromRecruiter(String fromRecruiter) {
        this.fromRecruiter = fromRecruiter;
    }

    public String getToRecruiter() {
        return toRecruiter;
    }

    public void setToRecruiter(String toRecruiter) {
        this.toRecruiter = toRecruiter;
    }

    public List<Integer> getIds() {
        return ids;
    }

    public void setIds(List<Integer> ids) {
        this.ids = ids;
    }
}