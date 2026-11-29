package com.handigital.talenthiring.jobservice.entity;

/**
 * What produced a {@link JobStatusHistory} row. MIGRATED rows come only from
 * the V15 migration and keep the job's legacy status as previous_status.
 */
public enum JobStatusAction {
    CREATED,
    HOLD,
    RESUME,
    CLOSE,
    REOPEN,
    ARCHIVE,
    MIGRATED
}
