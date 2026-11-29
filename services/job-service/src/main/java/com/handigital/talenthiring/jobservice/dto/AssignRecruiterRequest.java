package com.handigital.talenthiring.jobservice.dto;

import jakarta.validation.constraints.NotNull;

public class AssignRecruiterRequest {

    @NotNull
    private Integer recruiterUserId;

    public Integer getRecruiterUserId() {
        return recruiterUserId;
    }

    public void setRecruiterUserId(Integer recruiterUserId) {
        this.recruiterUserId = recruiterUserId;
    }
}
