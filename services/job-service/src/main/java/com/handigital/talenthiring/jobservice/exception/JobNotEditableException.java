package com.handigital.talenthiring.jobservice.exception;

import com.handigital.talenthiring.jobservice.entity.JobStatus;

import java.util.UUID;

public class JobNotEditableException extends RuntimeException {

    public JobNotEditableException(UUID jobId, JobStatus status) {
        super("Job " + jobId + " cannot be modified while in terminal status " + status);
    }
}
