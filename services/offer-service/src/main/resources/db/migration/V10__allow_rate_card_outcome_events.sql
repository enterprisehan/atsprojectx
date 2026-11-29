-- Batch 3 of the Python migration plan: rate-card milestones travel to
-- Application Service through the same offer_outbox as offer outcomes, and
-- each application's events are delivered in commit order.

-- 1. Event types.
-- Widening a CHECK is backward compatible: every existing row already
-- satisfies the narrower set (as in V7). uq_offer_outbox_offer_event_type stays:
-- RateCardSent is written only for the first send under an offer
-- (insert-if-absent), RateCardAccepted at most once because an offer holds at
-- most one live card (V9).
ALTER TABLE offer_outbox DROP CONSTRAINT ck_offer_outbox_event_type;

ALTER TABLE offer_outbox ADD CONSTRAINT ck_offer_outbox_event_type
    CHECK (event_type IN ('OfferAccepted', 'OfferDeclined', 'RateCardSent', 'RateCardAccepted'));

-- 2. Per-application commit order.
-- The relay holds back a row while an older PENDING row of the same
-- application exists, so a RateCardAccepted never overtakes its RateCardSent.
-- "Older" cannot be created_at: it is stamped from the Offer Service JVM clock,
-- and two instances with skewed clocks could order the acceptance first. A
-- plain sequence is not enough either: nextval is drawn at insert, so a
-- transaction that drew 10 can commit after one that drew 11, and a relay
-- reading in between would see 11 first.
--
-- The trigger takes a transaction-scoped advisory lock keyed on application_id
-- before drawing the next value. The lock is held until commit or rollback, so
-- a second insert for the same application draws its value only after the
-- first transaction has finished: for one application, seq order is commit
-- order. Different applications do not wait on each other (a hash collision
-- only adds a short wait, never a wrong order).
--
-- CACHE 1 is essential: with a per-session cache, two sessions would hand out
-- interleaved ranges and a later commit could get a lower number.
CREATE SEQUENCE offer_outbox_seq AS BIGINT START WITH 1 INCREMENT BY 1 CACHE 1;

ALTER TABLE offer_outbox ADD COLUMN seq BIGINT;

-- Existing rows keep their previous delivery order (created_at, id).
UPDATE offer_outbox o
SET seq = ordered.rn
FROM (SELECT id, row_number() OVER (ORDER BY created_at, id) AS rn FROM offer_outbox) ordered
WHERE o.id = ordered.id;

SELECT setval('offer_outbox_seq', COALESCE((SELECT max(seq) FROM offer_outbox), 0) + 1, false);

ALTER TABLE offer_outbox ALTER COLUMN seq SET NOT NULL;
ALTER TABLE offer_outbox ADD CONSTRAINT uq_offer_outbox_seq UNIQUE (seq);

-- Every insert path (JPA, the native insert-if-absent, manual SQL) gets its
-- seq here; a value supplied by the caller is ignored. An insert with triggers
-- disabled would leave seq NULL and fail on NOT NULL rather than be misordered.
CREATE FUNCTION offer_outbox_assign_seq() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    PERFORM pg_advisory_xact_lock(hashtextextended('offer_outbox:' || NEW.application_id::text, 0));
    NEW.seq := nextval('offer_outbox_seq');
    RETURN NEW;
END
$$;

CREATE TRIGGER trg_offer_outbox_assign_seq
    BEFORE INSERT ON offer_outbox
    FOR EACH ROW EXECUTE FUNCTION offer_outbox_assign_seq();

-- Serves the relay's "older PENDING row of the same application" check.
CREATE INDEX ix_offer_outbox_application_pending_seq
    ON offer_outbox (application_id, seq)
    WHERE status = 'PENDING';
