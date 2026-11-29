package com.handigital.talenthiring.jobservice.entity;

/**
 * Work modes are workflow types (ck_jobs_work_mode, and the location rule), not
 * configurable options. Label and rule live here once and are served read-only
 * by GET /api/v1/jobs/reference (V20, decision D5).
 */
public enum WorkMode {
    ONSITE("WFO", true),
    REMOTE("Remote", false),
    HYBRID("Hybrid", true);

    private final String label;
    private final boolean locationRequired;

    WorkMode(String label, boolean locationRequired) {
        this.label = label;
        this.locationRequired = locationRequired;
    }

    public String label() {
        return label;
    }

    /** A location must be given unless the work is remote (ck_jobs_location_required_unless_remote). */
    public boolean isLocationRequired() {
        return locationRequired;
    }
}
