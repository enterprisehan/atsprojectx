package com.handigital.talenthiring.documentservice.scanner;

/**
 * Malware scan of one uploaded file, run BEFORE any database transaction,
 * lock or storage write (see ApplicationResumeIntake). Fails closed: if the
 * scanner cannot give a definite answer — unreachable, timed out, malformed
 * reply, its own error — implementations throw ScanUnavailableException and
 * the upload is refused (HTTP 503 SCAN_UNAVAILABLE), never let through.
 */
public interface ResumeScanner {

    /** A definite answer. {@code signature} is set only when infected, and is a sanitized scanner name. */
    record Verdict(boolean infected, String signature) {

        public static Verdict clean() {
            return new Verdict(false, null);
        }

        public static Verdict infected(String signature) {
            return new Verdict(true, signature);
        }
    }

    Verdict scan(byte[] content);
}
