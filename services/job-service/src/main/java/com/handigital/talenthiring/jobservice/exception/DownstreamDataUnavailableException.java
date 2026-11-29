package com.handigital.talenthiring.jobservice.exception;

/**
 * A downstream service answered badly or not at all while job-service was
 * assembling a response that cannot be correct without its data (the
 * requirements report's application counts and user names). Mapped to 502 so
 * the caller sees a failed report rather than zeros or blank owners that look
 * authoritative. Other {@link ExternalServiceException}s keep their 503.
 */
public class DownstreamDataUnavailableException extends ExternalServiceException {

    public DownstreamDataUnavailableException(String message) {
        super(message);
    }

    public DownstreamDataUnavailableException(String message, Throwable cause) {
        super(message, cause);
    }
}
