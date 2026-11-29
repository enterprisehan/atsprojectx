package com.handigital.talenthiring.auditservice.exception;

public class AuditAccessDeniedException extends RuntimeException {
    public AuditAccessDeniedException(String message) {
        super(message);
    }
}
