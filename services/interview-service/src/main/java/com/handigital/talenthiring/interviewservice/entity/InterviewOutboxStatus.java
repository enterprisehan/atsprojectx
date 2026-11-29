package com.handigital.talenthiring.interviewservice.entity;

/** Where one interview_outbox event stands. */
public enum InterviewOutboxStatus {
    /** Waiting for delivery; due once next_attempt_at has passed. */
    PENDING,
    /** Application Service confirmed it applied this exact event ID. Never sent again. */
    DELIVERED,
    /** The application reached the target another way, not through this event. Never sent again. */
    ALREADY_SATISFIED,
    /** Will not be retried automatically; needs a person. Nothing is lost. */
    FAILED
}
