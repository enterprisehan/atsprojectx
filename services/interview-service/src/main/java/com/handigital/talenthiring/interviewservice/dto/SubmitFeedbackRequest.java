package com.handigital.talenthiring.interviewservice.dto;

import com.handigital.talenthiring.interviewservice.entity.HiringRecommendation;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record SubmitFeedbackRequest(
        @NotNull(message = "technicalRating is required")
        @Min(value = 1, message = "technicalRating must be between 1 and 5")
        @Max(value = 5, message = "technicalRating must be between 1 and 5")
        Integer technicalRating,

        @NotNull(message = "domainRating is required")
        @Min(value = 1, message = "domainRating must be between 1 and 5")
        @Max(value = 5, message = "domainRating must be between 1 and 5")
        Integer domainRating,

        @NotNull(message = "communicationRating is required")
        @Min(value = 1, message = "communicationRating must be between 1 and 5")
        @Max(value = 5, message = "communicationRating must be between 1 and 5")
        Integer communicationRating,

        @Size(max = 2000, message = "strengths must not exceed 2000 characters")
        String strengths,

        @Size(max = 2000, message = "weaknesses must not exceed 2000 characters")
        String weaknesses,

        @Size(max = 4000, message = "comments must not exceed 4000 characters")
        String comments,

        @NotNull(message = "recommendation is required")
        HiringRecommendation recommendation
) {
}
