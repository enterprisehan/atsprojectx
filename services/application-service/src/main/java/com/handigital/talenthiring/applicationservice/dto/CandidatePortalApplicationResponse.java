package com.handigital.talenthiring.applicationservice.dto;

import com.handigital.talenthiring.applicationservice.entity.Application;
import com.handigital.talenthiring.applicationservice.service.CandidateApplicationStatus;
import com.handigital.talenthiring.applicationservice.service.CandidateStatusMapper;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Safe, candidate-facing application projection. Excludes internal recruiter
 * evaluations, interviewer notes, AI screening raw data, and staff-only metadata.
 *
 * Internal status is projected to a candidate-friendly status and human-readable label.
 */
public record CandidatePortalApplicationResponse(
        UUID id,
        Integer candidateId,
        String candidateName,
        UUID jobId,
        String jobTitle,
        String status,
        String statusLabel,
        String location,
        String experience,
        String budget,
        String shift,
        String skills,
        String description,
        boolean awaitingConfirmation,
        boolean pendingOffer,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        /** Job Service V19: the freelancer job's candidate-safe engagement; null otherwise. */
        java.util.Map<String, Object> engagement
) {

    /**
     * Compact constructor: enforces that any incoming status (whether internal or
     * already projected) is safely mapped to the candidate-facing projection.
     */
    public CandidatePortalApplicationResponse {
        CandidateApplicationStatus projected = CandidateStatusMapper.toCandidateStatus(status);
        status = projected.name();
        if (statusLabel == null || statusLabel.isBlank()) {
            statusLabel = projected.getLabel();
        }
    }

    /**
     * Backward-compatible constructor when statusLabel and JD details are not explicitly passed.
     */
    public CandidatePortalApplicationResponse(
            UUID id,
            Integer candidateId,
            String candidateName,
            UUID jobId,
            String jobTitle,
            String status,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt
    ) {
        this(
                id,
                candidateId,
                candidateName,
                jobId,
                jobTitle,
                status,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                "JD_SHARED".equalsIgnoreCase(status) || "JD SHARED".equalsIgnoreCase(status),
                "SELECTED".equalsIgnoreCase(status) || "NEGOTIATION".equalsIgnoreCase(status),
                createdAt,
                updatedAt,
                null
        );
    }

    public static CandidatePortalApplicationResponse from(Application application) {
        return from(application, null, null, null, null, null, application.getJobDescription());
    }

    public static CandidatePortalApplicationResponse from(
            Application application,
            String location,
            String experience,
            String budget,
            String shift,
            String skills,
            String description
    ) {
        return from(application, location, experience, budget, shift, skills, description, null);
    }

    public static CandidatePortalApplicationResponse from(
            Application application,
            String location,
            String experience,
            String budget,
            String shift,
            String skills,
            String description,
            java.util.Map<String, Object> engagement
    ) {
        boolean awaitingConfirmation = "JD_SHARED".equalsIgnoreCase(application.getStatus())
                || "JD SHARED".equalsIgnoreCase(application.getStatus());
        boolean pendingOffer = "SELECTED".equalsIgnoreCase(application.getStatus())
                || "NEGOTIATION".equalsIgnoreCase(application.getStatus());
        CandidateApplicationStatus projected = CandidateStatusMapper.toCandidateStatus(application.getStatus());
        return new CandidatePortalApplicationResponse(
                application.getId(),
                application.getCandidateId(),
                application.getCandidateName(),
                application.getJobId(),
                application.getJobTitle(),
                projected.name(),
                projected.getLabel(),
                location,
                experience,
                budget,
                shift,
                skills,
                description != null && !description.isBlank() ? description : application.getJobDescription(),
                awaitingConfirmation,
                pendingOffer,
                application.getCreatedAt(),
                application.getUpdatedAt(),
                CandidateEngagementAllowList.filter(engagement)
        );
    }
}
