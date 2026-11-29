package com.handigital.talenthiring.jobservice.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.UUID;

/**
 * One requisition in the requirements report — the Python reference's
 * {@code JobReportService.build_all} row. Field names stay snake_case because
 * the frontend's Reports page reads exactly these keys.
 *
 * Owners are display names resolved through auth-service ("User #id" when an id
 * no longer resolves); {@code no_of_positions} is Java's
 * {@code Job.numberOfPositions} (total openings — Python stored the seats still
 * open).
 */
public record RequirementReportRow(
        UUID id,
        String role,
        String client,
        String department,
        @JsonProperty("hiring_manager") String hiringManager,
        String recruiter,
        @JsonProperty("posted_by") String postedBy,
        @JsonProperty("job_status") String jobStatus,
        @JsonProperty("no_of_positions") Integer noOfPositions,
        @JsonProperty("date_created") String dateCreated,
        long candidates,
        @JsonProperty("in_pipeline") long inPipeline,
        long progressed,
        long rejected,
        long hired
) {
}
