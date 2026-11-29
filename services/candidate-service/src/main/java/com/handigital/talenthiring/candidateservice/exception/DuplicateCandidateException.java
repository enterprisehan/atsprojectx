package com.handigital.talenthiring.candidateservice.exception;

public class DuplicateCandidateException extends IllegalArgumentException {

    public DuplicateCandidateException(String email) {
        super("Candidate already exists with email: " + email);
    }

    public DuplicateCandidateException(String email, Throwable cause) {
        super("Candidate already exists with email: " + email, cause);
    }
}
