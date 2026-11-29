-- Replaces V8's candidate-wide live-card rule with two narrower ones, so a
-- candidate re-hired under a new accepted offer can be given a new card once
-- the earlier negotiation has concluded (ACCEPTED or WITHDRAWN):
--
--   uq_rate_cards_tenant_offer_live          one live card per offer
--                                            (DRAFT, SENT, REVISION_REQUESTED, ACCEPTED)
--   uq_rate_cards_tenant_candidate_negotiating
--                                            one card under negotiation per candidate
--                                            (DRAFT, SENT, REVISION_REQUESTED)
--
-- Both also close the race between concurrent creates; RateCardService maps a
-- violation of either to 409 DUPLICATE_RATE_CARD.

-- Refuse to run, before changing anything, if existing rows would break either
-- index. No row is touched; the conflicts are left for a person to resolve.
DO $$
DECLARE
    offer_conflicts INTEGER;
    candidate_conflicts INTEGER;
BEGIN
    SELECT COUNT(*) INTO offer_conflicts FROM (
        SELECT 1 FROM rate_cards
        WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED')
        GROUP BY tenant_id, offer_id
        HAVING COUNT(*) > 1
    ) duplicates;

    SELECT COUNT(*) INTO candidate_conflicts FROM (
        SELECT 1 FROM rate_cards
        WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED')
        GROUP BY tenant_id, candidate_id
        HAVING COUNT(*) > 1
    ) duplicates;

    IF offer_conflicts > 0 OR candidate_conflicts > 0 THEN
        RAISE EXCEPTION 'V9 rate-card uniqueness: % offer(s) with more than one live card and % candidate(s) '
            'with more than one card under negotiation. Resolve them before migrating.',
            offer_conflicts, candidate_conflicts;
    END IF;
END
$$;

DROP INDEX uq_rate_cards_tenant_candidate_live;

CREATE UNIQUE INDEX uq_rate_cards_tenant_offer_live
    ON rate_cards (tenant_id, offer_id)
    WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED');

CREATE UNIQUE INDEX uq_rate_cards_tenant_candidate_negotiating
    ON rate_cards (tenant_id, candidate_id)
    WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED');
