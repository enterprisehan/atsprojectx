package com.handigital.talenthiring.offerservice.exception;

/**
 * The requested employmentType differs from the job's. job-service owns the
 * job's employment type; only FREELANCER may be chosen on the offer itself (400).
 */
public class EmploymentTypeMismatchException extends RuntimeException {

    public EmploymentTypeMismatchException(String message) {
        super(message);
    }
}
