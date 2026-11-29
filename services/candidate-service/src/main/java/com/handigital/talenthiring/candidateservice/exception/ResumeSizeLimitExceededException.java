package com.handigital.talenthiring.candidateservice.exception;

public class ResumeSizeLimitExceededException extends IllegalArgumentException {

    public ResumeSizeLimitExceededException(String message) {
        super(message);
    }
}
