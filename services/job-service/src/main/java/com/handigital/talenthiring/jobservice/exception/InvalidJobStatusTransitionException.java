package com.handigital.talenthiring.jobservice.exception;

import com.handigital.talenthiring.jobservice.entity.JobStatus;

public class InvalidJobStatusTransitionException extends RuntimeException {

    public InvalidJobStatusTransitionException(JobStatus from, JobStatus to) {
        super("Cannot transition job status from " + from + " to " + to);
    }

    public InvalidJobStatusTransitionException(String message) {
        super(message);
    }
}
