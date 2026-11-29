package com.handigital.talenthiring.jobservice.exception;

import java.util.List;

/**
 * A business-option change was refused (409) because it is unsafe, stale or a
 * duplicate. {@code errorCode} is one of the constants below; {@code details}
 * carries the impact (how many jobs use the option) where relevant.
 */
public class JobOptionConflictException extends RuntimeException {

    /** The code is already used in this category. */
    public static final String DUPLICATE_CODE = "JOB_OPTION_DUPLICATE_CODE";
    /** The option changed since the caller read it (optimistic locking). */
    public static final String STALE_VERSION = "JOB_OPTION_STALE_VERSION";
    /** The change would silently alter jobs that use the option; create a new option instead. */
    public static final String UNSAFE_CHANGE = "JOB_OPTION_UNSAFE_CHANGE";
    /** A behavioural change to an option in use needs acknowledgeImpact=true. */
    public static final String IMPACT_ACKNOWLEDGEMENT_REQUIRED = "JOB_OPTION_IMPACT_ACKNOWLEDGEMENT_REQUIRED";
    /** A required category must keep at least one active option. */
    public static final String LAST_ACTIVE_OPTION = "JOB_OPTION_LAST_ACTIVE";
    /** An {@code exclusive} attribute (e.g. a notice-period default) is already set on another option. */
    public static final String EXCLUSIVE_ATTRIBUTE_TAKEN = "JOB_OPTION_EXCLUSIVE_ATTRIBUTE_TAKEN";

    private final String errorCode;
    private final List<String> details;

    public JobOptionConflictException(String errorCode, String message, List<String> details) {
        super(message);
        this.errorCode = errorCode;
        this.details = details == null ? List.of() : List.copyOf(details);
    }

    public String getErrorCode() {
        return errorCode;
    }

    public List<String> getDetails() {
        return details;
    }
}
