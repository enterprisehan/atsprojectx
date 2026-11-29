package com.handigital.talenthiring.jobservice.exception;

import java.util.UUID;

public class JobRecruiterNotFoundException extends RuntimeException {

    public JobRecruiterNotFoundException(UUID jobId, Integer recruiterUserId) {
        super("Recruiter " + recruiterUserId + " is not assigned to job " + jobId);
    }
}
