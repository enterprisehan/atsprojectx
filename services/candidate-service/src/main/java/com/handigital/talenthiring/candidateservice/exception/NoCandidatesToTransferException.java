package com.handigital.talenthiring.candidateservice.exception;

/**
 * A recruiter transfer matched nothing: the source recruiter has no candidates,
 * or none of the selected ids belong to them (404, as legacy NotFoundError).
 * Not an IllegalArgumentException, so it can never fall into the 400 handler.
 */
public class NoCandidatesToTransferException extends RuntimeException {

    public NoCandidatesToTransferException(String message) {
        super(message);
    }
}
