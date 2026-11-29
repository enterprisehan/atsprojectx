package com.handigital.talenthiring.interviewservice.dto;

import java.time.OffsetDateTime;
import java.util.UUID;

/** userId is null until the attendee has been resolved to an auth-service user. */
public record InterviewAttendeeResponse(
        UUID id,
        String email,
        Integer userId,
        OffsetDateTime createdAt
) {
}
