package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.service.ApplicationStatus;
import jakarta.validation.constraints.AssertTrue;

public class UpdateApplicationStatusRequest {

    /**
     * Existing status-based API.
     *
     * Example:
     * {
     *   "status": "L1_SELECTED"
     * }
     *
     * Kept temporarily for backward compatibility.
     */
    private ApplicationStatus status;

    /**
     * New Python-style workflow action.
     *
     * Example:
     * {
     *   "action": "l1.select"
     * }
     */
    private String action;

    /**
     * Optional reason.
     *
     * Required by ApplicationService for actions whose transition
     * rule specifies reasonRequired = true.
     *
     * Example:
     * {
     *   "action": "l1.reject",
     *   "reason": "Insufficient technical experience"
     * }
     */
    private String reason;

    public UpdateApplicationStatusRequest() {
    }

    public ApplicationStatus getStatus() {
        return status;
    }

    public void setStatus(ApplicationStatus status) {
        this.status = status;
    }

    public String getAction() {
        return action;
    }

    public void setAction(String action) {
        this.action = action;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    /**
     * The request must contain either:
     *
     * 1. status
     *
     * OR
     *
     * 2. action
     *
     * The controller will decide which workflow path to use.
     *
     * We intentionally do not require both.
     */
    @AssertTrue(message = "Either status or action must be provided")
    public boolean isStatusOrActionProvided() {
        boolean hasStatus = status != null;

        boolean hasAction =
                action != null
                        && !action.isBlank();

        return hasStatus || hasAction;
    }
}