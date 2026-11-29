package com.handigital.talenthiring.jobservice.exception;

import java.util.UUID;

public class DuplicateRecruiterAssignmentException extends RuntimeException {

    public DuplicateRecruiterAssignmentException(UUID jobId, Integer recruiterUserId) {
        super("Recruiter " + recruiterUserId + " is already assigned to job " + jobId);
    }
}
