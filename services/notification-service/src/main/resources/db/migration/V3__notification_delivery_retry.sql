-- Delivery retry (Candidate Lifecycle: reliable activation email).
--
-- A retryable delivery failure no longer ends FAILED: the dispatcher puts the
-- notification back to QUEUED with next_attempt_at pushed out by a bounded
-- backoff, and marks it FAILED only once its attempts are used up. Attempts
-- are still counted from delivery_attempts (one row per attempt); nothing new
-- is stored about the failure itself.
--
-- next_attempt_at: the earliest time the notification may be claimed again.
-- Existing rows become due at their creation time, so anything already
-- QUEUED stays immediately deliverable; for SENT/FAILED rows it is inert.
--
-- A PROCESSING row whose dispatcher died is recovered by claim timeout, using
-- the existing updated_at (set by every claim) as the claim time — no new
-- column for it.

ALTER TABLE notifications ADD COLUMN next_attempt_at TIMESTAMPTZ;

UPDATE notifications SET next_attempt_at = created_at;

ALTER TABLE notifications ALTER COLUMN next_attempt_at SET NOT NULL;
ALTER TABLE notifications ALTER COLUMN next_attempt_at SET DEFAULT CURRENT_TIMESTAMP;

-- Dispatcher pick-up: QUEUED notifications that are due, oldest first.
CREATE INDEX ix_notifications_queued_due
    ON notifications (next_attempt_at, created_at)
    WHERE status = 'QUEUED';

-- Stale-claim recovery: PROCESSING notifications by claim time.
CREATE INDEX ix_notifications_processing_claimed
    ON notifications (updated_at)
    WHERE status = 'PROCESSING';
