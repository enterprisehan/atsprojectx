-- P1 step 3: one feedback record per panelist, not one per interview.
--
-- creator_user_id has always held the user who first submitted the row, so it
-- is the author: no new column, no backfill, and no existing row is changed.
-- Rows that already exist cannot violate the new constraint, because the old
-- one allowed at most one row per (tenant_id, interview_id).
--
-- ix_interview_feedback_tenant_interview stays: the interview-wide lookups use it.
--
-- Rollback: the old constraint cannot be restored once any interview has a
-- second row, and the previous image fails on such rows. See
-- docs/deployment/P1_PANELIST_FEEDBACK_RUNBOOK.md.
ALTER TABLE interview_feedback
    DROP CONSTRAINT uq_interview_feedback_tenant_interview;

ALTER TABLE interview_feedback
    ADD CONSTRAINT uq_interview_feedback_tenant_interview_author
        UNIQUE (tenant_id, interview_id, creator_user_id);
