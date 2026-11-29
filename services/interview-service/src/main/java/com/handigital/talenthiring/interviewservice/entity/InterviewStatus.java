package com.handigital.talenthiring.interviewservice.entity;

/**
 * Lifecycle of the interview booking itself — not the application's pipeline
 * status, which application-service owns. Cancelling is a soft cancel; rows are
 * never hard-deleted.
 */
public enum InterviewStatus {
    SCHEDULED,
    CANCELLED
}
