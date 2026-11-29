package com.handigital.talenthiring.candidateservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class ResumeNotFoundException extends RuntimeException {

    public ResumeNotFoundException(Integer candidateId) {
        super("Resume not found for candidate: " + candidateId);
    }

    public ResumeNotFoundException(String message) {
        super(message);
    }
}
