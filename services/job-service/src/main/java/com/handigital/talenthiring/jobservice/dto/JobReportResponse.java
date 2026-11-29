package com.handigital.talenthiring.jobservice.dto;

import java.util.List;

/**
 * Minimal requisition report: only what Job Service owns. The Python report's
 * other sections are listed in {@code unavailable} instead of being invented —
 * their data lives in services/features not migrated yet.
 */
public record JobReportResponse(
        JobResponse job,
        List<JobRecruiterResponse> recruiters,
        List<UnavailableSection> unavailable
) {

    public record UnavailableSection(String section, String reason) {
    }

    public static final List<UnavailableSection> NOT_MIGRATED = List.of(
            new UnavailableSection("totals", "Pipeline totals need Application/Candidate Service aggregation"),
            new UnavailableSection("funnel", "Pipeline totals need Application/Candidate Service aggregation"),
            new UnavailableSection("by_status", "Pipeline totals need Application/Candidate Service aggregation"),
            new UnavailableSection("by_recruiter", "Pipeline totals need Application/Candidate Service aggregation"),
            new UnavailableSection("candidates", "Pipeline totals need Application/Candidate Service aggregation"),
            new UnavailableSection("offers", "No Offer service yet"),
            new UnavailableSection("activity", "No Audit service yet")
    );
}
