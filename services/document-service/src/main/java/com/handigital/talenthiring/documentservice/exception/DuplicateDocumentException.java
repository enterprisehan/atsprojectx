package com.handigital.talenthiring.documentservice.exception;

/** A document that may exist only once (an application's resume) already exists. HTTP 409, code DOCUMENT_ALREADY_EXISTS. */
public class DuplicateDocumentException extends RuntimeException {

    public static final String CODE = "DOCUMENT_ALREADY_EXISTS";

    public DuplicateDocumentException(String message) {
        super(message);
    }
}
