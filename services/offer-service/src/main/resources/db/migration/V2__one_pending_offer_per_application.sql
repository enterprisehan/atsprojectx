-- At most one PENDING offer per application within a tenant. The offer
-- outcome is a single per-application state in application-service
-- (SELECTED/NEGOTIATION -> OFFER_ACCEPTED/OFFER_DECLINED), so a second live
-- offer for the same application is always a mistake — usually a repeated
-- create request. OfferService checks this first and answers 409; this index
-- is what makes the rule hold when two requests race.
--
-- Partial: withdrawn, declined and accepted offers are history and never
-- block a new offer. An expired offer is still PENDING and still blocks until
-- it is withdrawn.

CREATE UNIQUE INDEX uq_offers_tenant_application_pending
    ON offers (tenant_id, application_id)
    WHERE status = 'PENDING';
