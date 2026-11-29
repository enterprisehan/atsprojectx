package com.handigital.talenthiring.interviewservice.dto;

import com.handigital.talenthiring.interviewservice.entity.InterviewMode;
import com.handigital.talenthiring.interviewservice.entity.InterviewStatus;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record InterviewResponse(
        UUID id,
        UUID applicationId,
        Integer candidateId,
        UUID jobId,
        Integer creatorUserId,
        String subject,
        String round,
        InterviewMode mode,
        OffsetDateTime scheduledAt,
        OffsetDateTime endAt,
        String location,
        String joinUrl,
        String instructions,
        InterviewStatus status,
        OffsetDateTime cancelledAt,
        String cancellationReason,
        List<InterviewAttendeeResponse> attendees,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Boolean hasFeedback,
        String feedbackRecommendation,
        Integer feedbackSubmittedByUserId
) {
    public InterviewResponse(
            UUID id,
            UUID applicationId,
            Integer candidateId,
            UUID jobId,
            Integer creatorUserId,
            String subject,
            String round,
            InterviewMode mode,
            OffsetDateTime scheduledAt,
            OffsetDateTime endAt,
            String location,
            String joinUrl,
            String instructions,
            InterviewStatus status,
            OffsetDateTime cancelledAt,
            String cancellationReason,
            List<InterviewAttendeeResponse> attendees,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        this(
                id, applicationId, candidateId, jobId, creatorUserId, subject, round,
                mode, scheduledAt, endAt, location, joinUrl, instructions, status,
                cancelledAt, cancellationReason, attendees, createdAt, updatedAt,
                Boolean.FALSE, null, null
        );
    }
}
