package com.handigital.talenthiring.documentservice.exception;

/**
 * The malware scanner gave no definite answer (unreachable, timed out,
 * malformed reply, its own error). The upload is refused — fail closed — with
 * HTTP 503, code SCAN_UNAVAILABLE; nothing is stored and the caller may retry.
 * Messages are fixed text only.
 */
public class ScanUnavailableException extends RuntimeException {

    public static final String CODE = "SCAN_UNAVAILABLE";

    public ScanUnavailableException(String message) {
        super(message);
    }
}
