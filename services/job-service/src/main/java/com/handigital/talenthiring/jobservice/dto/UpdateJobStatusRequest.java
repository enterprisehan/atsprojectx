package com.handigital.talenthiring.jobservice.dto;

import com.handigital.talenthiring.jobservice.entity.JobStatus;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public class UpdateJobStatusRequest {

    @NotNull
    private JobStatus status;

    /** Optional, recorded in the job's status history (e.g. why it was put on hold or closed). */
    @Size(max = 1000)
    private String reason;

    public JobStatus getStatus() {
        return status;
    }

    public void setStatus(JobStatus status) {
        this.status = status;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }
}
