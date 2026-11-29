-- Freelancer hiring flow (Spec v1.0): a FREELANCER job's hire is engaged through
-- a rate card raised directly on the application, with no offer (offer_id NULL,
-- allowed since V12). uq_rate_cards_tenant_offer_live cannot cover such cards
-- (NULLs never conflict), so this is their equivalent: one live card per
-- application. uq_rate_cards_tenant_candidate_negotiating (V9) already applies
-- to every card, with or without an offer.

-- Refuse to run, before changing anything, if existing rows would break it.
DO $$
DECLARE
    conflicts INTEGER;
BEGIN
    SELECT COUNT(*) INTO conflicts FROM (
        SELECT 1 FROM rate_cards
        WHERE offer_id IS NULL AND status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED')
        GROUP BY tenant_id, application_id
        HAVING COUNT(*) > 1
    ) duplicates;

    IF conflicts > 0 THEN
        RAISE EXCEPTION 'V13: % application(s) with more than one live offer-less rate card. Resolve them before migrating.',
            conflicts;
    END IF;
END
$$;

CREATE UNIQUE INDEX uq_rate_cards_tenant_application_live
    ON rate_cards (tenant_id, application_id)
    WHERE offer_id IS NULL AND status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED');
