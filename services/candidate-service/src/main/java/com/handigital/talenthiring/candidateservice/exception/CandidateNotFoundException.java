package com.handigital.talenthiring.candidateservice.exception;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;

@ResponseStatus(HttpStatus.NOT_FOUND)
public class CandidateNotFoundException extends IllegalArgumentException {

    public CandidateNotFoundException(Integer candidateId) {
        super("Candidate not found: " + candidateId);
    }

    public CandidateNotFoundException(String message) {
        super(message);
    }
}
