package com.handigital.talenthiring.candidateservice.exception;

public class ExportLimitExceededException extends IllegalArgumentException {

    public ExportLimitExceededException(long total, int limit) {
        super(String.format("%,d candidates match — too many to export at once (limit %,d). Narrow the filters and try again.", total, limit));
    }

    public ExportLimitExceededException(String message) {
        super(message);
    }
}
