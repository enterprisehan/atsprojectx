package com.handigital.talenthiring.applicationservice.client;

import com.fasterxml.jackson.annotation.JsonAlias;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * The fields application-service reads from a job-service job body (the staff
 * {@code JobResponse} or the candidate-safe {@code CandidateJobView}).
 * job-service names the skills list {@code requiredSkills}; {@code skills} is
 * still accepted.
 */
public record JobSummary(
        UUID id,
        Integer hiringManagerUserId,
        String title,
        String description,
        String responsibilities,
        String mustHave,
        String niceToHave,
        String location,
        String workMode,
        String employmentType,
        Short minExperienceYears,
        Short maxExperienceYears,
        BigDecimal minSalary,
        BigDecimal maxSalary,
        String currency,
        String shiftTimings,
        String noticePeriod,
        @JsonAlias("requiredSkills") List<String> skills,
        UUID jdDocumentId,
        /*
         * Job Service V19: the candidate-safe freelancer engagement from the
         * candidate view (scope, deliverables, timeline — no commercial terms),
         * relayed to the candidate unchanged. Null for every other job type.
         */
        java.util.Map<String, Object> engagement
) {
    public JobSummary(UUID id, Integer hiringManagerUserId, String title) {
        this(id, hiringManagerUserId, title, null, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(), null, null);
    }

    public JobSummary(UUID id, String title, String description, UUID jdDocumentId) {
        this(id, null, title, description, null, null, null, null, null, null, null, null, null, null, null, null, null, List.of(), jdDocumentId, null);
    }
}
