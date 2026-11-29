package com.handigital.talenthiring.documentservice.exception;

/** The bytes are not an allowed, well-formed file type, or do not match the given filename. HTTP 415. */
public class UnsupportedDocumentContentException extends RuntimeException {

    public UnsupportedDocumentContentException(String message) {
        super(message);
    }
}
