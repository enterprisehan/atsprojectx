package com.handigital.talenthiring.documentservice.exception;

/** The document exceeds its size limit. HTTP 413. */
public class DocumentTooLargeException extends RuntimeException {

    public DocumentTooLargeException(String message) {
        super(message);
    }
}
