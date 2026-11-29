package com.handigital.talenthiring.documentservice.exception;

/**
 * Another request is storing the same single-instance document (an
 * application's resume) right now. Nothing was stored by this request. HTTP
 * 409 with code UPLOAD_IN_PROGRESS: the caller may retry shortly, and the
 * retry gets either the upload slot (if the other request failed) or
 * DOCUMENT_ALREADY_EXISTS (if it succeeded).
 */
public class DocumentUploadInProgressException extends RuntimeException {

    public static final String CODE = "UPLOAD_IN_PROGRESS";

    public DocumentUploadInProgressException(String message) {
        super(message);
    }
}
