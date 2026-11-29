package com.handigital.talenthiring.jobservice.exception;

import java.util.UUID;

public class JobVersionNotFoundException extends RuntimeException {

    public JobVersionNotFoundException(UUID jobId, Integer versionNumber) {
        super("Version " + versionNumber + " not found for job " + jobId);
    }
}
