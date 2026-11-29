package com.handigital.talenthiring.interviewservice.dto;

import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;

import java.time.OffsetDateTime;
import java.util.UUID;

public record FeedbackResponse(
        UUID id,
        String tenantId,
        UUID interviewId,
        UUID applicationId,
        Integer candidateId,
        Integer creatorUserId,
        Integer updatedByUserId,
        Integer technicalRating,
        Integer domainRating,
        Integer communicationRating,
        String strengths,
        String weaknesses,
        String comments,
        HiringRecommendation recommendation,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Boolean statusSynchronized,
        String syncStatus
) {
}
