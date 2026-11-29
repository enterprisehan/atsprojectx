package com.handigital.talenthiring.candidateservice.dto.export;

import java.time.LocalDate;

/**
 * Lightweight projection for candidate CSV export.
 * Contains only the scalar columns required for CSV generation.
 * Specifically excludes resume binary data and other bulky profile attributes.
 */
public record CandidateExportProjection(
        Integer id,
        String name,
        String email,
        String mobile,
        String experience,
        String client,
        String position,
        String recruiter,
        String management,
        LocalDate dateCreated
) {
    public Integer getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getEmail() {
        return email;
    }

    public String getMobile() {
        return mobile;
    }

    public String getExperience() {
        return experience;
    }

    public String getClient() {
        return client;
    }

    public String getPosition() {
        return position;
    }

    public String getRecruiter() {
        return recruiter;
    }

    public String getManagement() {
        return management;
    }

    public LocalDate getDateCreated() {
        return dateCreated;
    }

    public String getEffectiveRecruiter() {
        if (recruiter != null && !recruiter.isBlank()) {
            return recruiter;
        }
        if (management != null && !management.isBlank()) {
            return management;
        }
        return "";
    }
}
