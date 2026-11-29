package com.handigital.talenthiring.applicationservice.exception;

/**
 * The candidateId or jobId supplied to POST /applications does not exist in
 * candidate-service/job-service, or does not belong to the caller's tenant.
 * A 400 (the caller supplied a bad reference), not a 404 on this resource.
 */
public class InvalidApplicationReferenceException extends RuntimeException {

    public InvalidApplicationReferenceException(String message) {
        super(message);
    }
}
