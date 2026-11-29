package com.handigital.talenthiring.jobservice.dto;

import com.handigital.talenthiring.jobservice.entity.EmploymentType;
import com.handigital.talenthiring.jobservice.entity.WorkMode;

import java.util.List;
import java.util.UUID;

/**
 * What a candidate-portal account (an applicant) may see of a job: the job
 * description and the role details shown on the portal's application page.
 * Served only to application-service, by GET /internal/v1/jobs/{id}/candidate-view
 * (never to a candidate token directly). Field names match {@link JobResponse},
 * so a caller that reads either body parses this one unchanged.
 *
 * Deliberately absent: the salary budget and currency (internal, as in the
 * Python reference), the internal status and lifecycle timestamps, client,
 * department, headcount, notice period, contract terms, hiring-manager and
 * recruiter assignments, creator/updater ids, approval notes, interview rounds
 * and the tenant id.
 *
 * V19: {@code engagement} carries the candidate-safe part of a freelancer job's
 * engagement ({@link CandidateEngagementView}); null for every other type.
 */
public record CandidateJobView(
        UUID id,
        String title,
        String description,
        String responsibilities,
        String mustHave,
        String niceToHave,
        EmploymentType employmentType,
        WorkMode workMode,
        String location,
        Short minExperienceYears,
        Short maxExperienceYears,
        String shiftTimings,
        List<String> requiredSkills,
        List<String> preferredSkills,
        UUID jdDocumentId,
        com.handigital.talenthiring.jobservice.dto.engagement.CandidateEngagementView engagement
) {

    public static CandidateJobView from(JobResponse job) {
        return new CandidateJobView(
                job.getId(),
                job.getTitle(),
                job.getDescription(),
                job.getResponsibilities(),
                job.getMustHave(),
                job.getNiceToHave(),
                job.getEmploymentType(),
                job.getWorkMode(),
                job.getLocation(),
                job.getMinExperienceYears(),
                job.getMaxExperienceYears(),
                job.getShiftTimings(),
                job.getRequiredSkills(),
                job.getPreferredSkills(),
                job.getJdDocumentId(),
                com.handigital.talenthiring.jobservice.dto.engagement.CandidateEngagementView.from(job.getEngagement()));
    }
}
