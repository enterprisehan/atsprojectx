-- Opaque review-link references (Phase 11B step 10B).
--
-- Notification Service is told about a candidate's review link only as an
-- opaque reference (secureLinks.review.linkRef). This Offer-owned table maps
-- that reference to the exact review-link version it stands for: the offer
-- and the public-token JTI reserved for it. The JTI, the signed token and the
-- review URL never leave Offer Service.
--
-- When the reference is created, its JTI also becomes the offer's
-- public_token_jti, so the reference names the offer's current link. If a
-- recruiter later issues a new link (PublicOfferService.issueLink), the
-- offer's JTI moves on and this row stays as it is: the reference keeps naming
-- the version that was intended, and a later resolver can see it has been
-- superseded instead of silently handing out a different link.
--
-- link_ref is random ("ofr-" + 32 hex digits) and reveals nothing: no JTI,
-- token, tenant, candidate or offer data. offer_id is a same-service FK;
-- there are no references into any other service.

CREATE TABLE offer_review_link_refs (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    offer_id UUID NOT NULL,
    link_ref VARCHAR(100) NOT NULL,
    token_jti VARCHAR(100) NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT ck_offer_review_link_refs_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    -- Exactly the generated shape, which also satisfies Notification Service's opaque-reference rule.
    CONSTRAINT ck_offer_review_link_refs_link_ref CHECK (link_ref ~ '^ofr-[0-9a-f]{32}$'),
    CONSTRAINT ck_offer_review_link_refs_token_jti_not_blank CHECK (TRIM(token_jti) <> ''),

    -- Offers are never deleted by the application; CASCADE only keeps a manual
    -- cleanup of an offer from being blocked by its references.
    CONSTRAINT fk_offer_review_link_refs_offer
        FOREIGN KEY (offer_id) REFERENCES offers (id) ON DELETE CASCADE,

    CONSTRAINT uq_offer_review_link_refs_link_ref UNIQUE (link_ref),
    CONSTRAINT uq_offer_review_link_refs_token_jti UNIQUE (token_jti)
);

-- Resolver lookups are tenant scoped: (tenant_id, link_ref).
CREATE INDEX ix_offer_review_link_refs_tenant_link_ref
    ON offer_review_link_refs (tenant_id, link_ref);

CREATE INDEX ix_offer_review_link_refs_tenant_offer
    ON offer_review_link_refs (tenant_id, offer_id);
