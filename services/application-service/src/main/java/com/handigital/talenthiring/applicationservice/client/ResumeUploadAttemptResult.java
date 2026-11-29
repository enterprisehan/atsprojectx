package com.handigital.talenthiring.applicationservice.client;

import java.util.UUID;

/**
 * What one resume upload attempt achieved. {@code errorCode} is fixed text
 * chosen by the client — an HTTP status, document-service's well-formed error
 * code, an exception type — never a token, body, filename or resume content.
 */
public record ResumeUploadAttemptResult(Kind kind, UUID documentId, String errorCode) {

    public enum Kind {
        /** Stored (201) or recovered (200, replayed). documentId is set. Never send again. */
        DELIVERED,
        /** Worth trying again later: in progress elsewhere, scanner down, unreachable, timeout, 5xx, auth rollout. */
        RETRY,
        /** Will never succeed as is: different resume exists, too large, unsupported, malware, bad request. */
        PERMANENT
    }

    public static ResumeUploadAttemptResult delivered(UUID documentId) {
        return new ResumeUploadAttemptResult(Kind.DELIVERED, documentId, null);
    }

    public static ResumeUploadAttemptResult retry(String errorCode) {
        return new ResumeUploadAttemptResult(Kind.RETRY, null, errorCode);
    }

    public static ResumeUploadAttemptResult permanent(String errorCode) {
        return new ResumeUploadAttemptResult(Kind.PERMANENT, null, errorCode);
    }
}
