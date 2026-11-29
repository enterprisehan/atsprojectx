package com.handigital.talenthiring.candidateservice.exception;

public class CandidateExportException extends RuntimeException {

    public CandidateExportException(String message) {
        super(message);
    }

    public CandidateExportException(String message, Throwable cause) {
        super(message, cause);
    }
}
