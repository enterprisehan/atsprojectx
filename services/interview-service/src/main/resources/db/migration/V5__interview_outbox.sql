-- P1 Part B: closed panels reach application-service through a durable outbox.
--
-- panel_closed_at marks an interview whose panel has produced its one
-- application-status event. It replaces the old "any feedback row is
-- SYNCHRONIZED" check as the gate on enqueueing.
ALTER TABLE interviews
    ADD COLUMN panel_closed_at TIMESTAMPTZ;

-- Backfill: SYNCHRONIZED was only ever written straight after application-service
-- accepted the transition, so these interviews have already delivered and must
-- not deliver again. Every other interview stays open, including one whose only
-- result is FAILED: its event was never confirmed and must still be possible.
-- The join includes the tenant, and the grouping gives one value per interview.
-- The value is approximate (a later edit moves updated_at); only null versus
-- not-null is ever read. A plain UPDATE leaves interviews.updated_at alone, and no
-- feedback row or outbox row is written.
UPDATE interviews i
SET panel_closed_at = synchronized.at
FROM (
    SELECT tenant_id, interview_id, min(updated_at) AS at
    FROM interview_feedback
    WHERE sync_status = 'SYNCHRONIZED'
    GROUP BY tenant_id, interview_id
) synchronized
WHERE i.id = synchronized.interview_id
  AND i.tenant_id = synchronized.tenant_id;

-- id is the event ID. next_attempt_at is the single due time and claim lease: a
-- PENDING row is due when next_attempt_at <= now, and claiming it pushes that out
-- by the claim timeout, so a worker that dies needs no cleanup. claimed_at never
-- decides whether a row is due: it is the fencing token that stops a worker whose
-- lease expired from overwriting a later claim, and it tells operators in flight
-- from backing off. abandoned_claims counts the claims in a row that ended with no
-- recorded result, so an event that keeps killing its worker is stopped.
--
-- DELIVERED means Application Service applied this exact event ID. ALREADY_SATISFIED
-- means the application reached the target some other way, not through this event.
-- Each has its own timestamp. A row with both was satisfied first, and then a worker
-- that had overrun its lease brought back confirmation of this exact event.
CREATE TABLE interview_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,
    interview_id UUID NOT NULL,
    application_id UUID NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    event_version INTEGER NOT NULL,
    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    claimed_at TIMESTAMPTZ,
    abandoned_claims INTEGER NOT NULL DEFAULT 0,
    last_error TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,
    satisfied_at TIMESTAMPTZ,

    CONSTRAINT fk_interview_outbox_interview
        FOREIGN KEY (interview_id)
        REFERENCES interviews (id),

    CONSTRAINT uq_interview_outbox_interview_event
        UNIQUE (interview_id, event_type),

    CONSTRAINT ck_interview_outbox_status
        CHECK (status IN ('PENDING', 'DELIVERED', 'ALREADY_SATISFIED', 'FAILED')),

    CONSTRAINT ck_interview_outbox_event_type
        CHECK (event_type = 'InterviewPanelCompleted')
);

CREATE INDEX ix_interview_outbox_status_next_attempt
    ON interview_outbox (status, next_attempt_at);

-- An event is what it was when written: a retry may never send other data under
-- the same event ID. Only the delivery bookkeeping columns may change, and a finished
-- row stays finished. The one exception is ALREADY_SATISFIED to DELIVERED, for late
-- confirmation of this exact event.
CREATE FUNCTION interview_outbox_refuse_identity_change() RETURNS trigger AS $$
BEGIN
    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
        OR NEW.interview_id IS DISTINCT FROM OLD.interview_id
        OR NEW.application_id IS DISTINCT FROM OLD.application_id
        OR NEW.event_type IS DISTINCT FROM OLD.event_type
        OR NEW.event_version IS DISTINCT FROM OLD.event_version
        OR NEW.payload IS DISTINCT FROM OLD.payload
        OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'interview_outbox event % is immutable', OLD.id
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    IF (OLD.status = 'DELIVERED' AND NEW.status <> 'DELIVERED')
        OR (OLD.status = 'ALREADY_SATISFIED' AND NEW.status NOT IN ('ALREADY_SATISFIED', 'DELIVERED')) THEN
        RAISE EXCEPTION 'interview_outbox event % is finished as %', OLD.id, OLD.status
            USING ERRCODE = 'integrity_constraint_violation';
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_interview_outbox_immutable
    BEFORE UPDATE ON interview_outbox
    FOR EACH ROW
    EXECUTE FUNCTION interview_outbox_refuse_identity_change();
