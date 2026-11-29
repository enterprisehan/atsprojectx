package com.handigital.talenthiring.jobservice.entity;

/**
 * Internal job status. The business lifecycle is ACTIVE, HOLD and CLOSED; a
 * job is ACTIVE as soon as it is created (there is no approval step).
 * ARCHIVED is not a business status: it is the soft-delete marker set only by
 * DELETE /jobs/{id}.
 *
 * Internal status is independent of external publication: an ACTIVE job is
 * not thereby published on LinkedIn or the HAN Careers page
 * ({@link JobDistribution} tracks each channel).
 */
public enum JobStatus {
    ACTIVE,
    HOLD,
    CLOSED,
    ARCHIVED
}
