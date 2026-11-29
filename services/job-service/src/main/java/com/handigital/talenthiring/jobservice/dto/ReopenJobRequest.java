package com.handigital.talenthiring.jobservice.dto;

import jakarta.validation.constraints.Size;

public class ReopenJobRequest {

    /** Optional, recorded in the job's status history. */
    @Size(max = 1000)
    private String reason;

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
