-- Migration V8: deliverable candidate activation links (Candidate Lifecycle Step 3).
--
-- 1. Activation tokens become reproducible by Auth alone, so Notification
--    Service can obtain the link at delivery time without anything sensitive
--    ever leaving Auth or being stored elsewhere:
--      raw token  = base64url(HMAC-SHA256(activation-link secret, token_seed))
--      token_hash = base64url(SHA-256(raw token))      -- unchanged
--    token_seed is random and useless without the secret, which lives only in
--    Auth's environment. Rows from before V8 have no seed and can never be
--    resolved into a link (they still activate with the original token).
--
--    link_ref is the opaque reference Notification Service stores
--    ("cact-" + 32 hex digits): no token, seed, hash, tenant or user data.
--
--    revoked_at marks a token superseded by a newer one for the same account,
--    so an older activation email can neither resolve nor activate.

ALTER TABLE candidate_activation_tokens
    ADD COLUMN token_seed VARCHAR(64),
    ADD COLUMN link_ref VARCHAR(100),
    ADD COLUMN revoked_at TIMESTAMPTZ;

ALTER TABLE candidate_activation_tokens
    ADD CONSTRAINT ck_candidate_activation_tokens_link_ref
        CHECK (link_ref IS NULL OR link_ref ~ '^cact-[0-9a-f]{32}$'),
    -- A token that can be resolved into a link always has both halves.
    ADD CONSTRAINT ck_candidate_activation_tokens_seed_and_ref
        CHECK ((token_seed IS NULL) = (link_ref IS NULL)),
    ADD CONSTRAINT uq_candidate_activation_tokens_link_ref UNIQUE (link_ref);

-- Resolver lookups are tenant scoped: (tenant_id, link_ref).
CREATE INDEX ix_candidate_activation_tokens_tenant_link_ref
    ON candidate_activation_tokens (tenant_id, link_ref);

-- 2. Transactional outbox for CANDIDATE_ACTIVATION notifications. A row is
--    written in the SAME transaction that issues the activation token, so the
--    account, the token and its notification commit (or roll back) together.
--    The relay delivers rows to Notification Service's
--    POST /internal/v1/notifications with an Auth service token.
--
--    id is the event ID (Notification's idempotency key). payload is the
--    intake request body exactly as sent: candidate recipient, display
--    variables and the opaque secure-link reference — never a URL, token,
--    seed or hash.

CREATE TABLE candidate_activation_outbox (
    id UUID PRIMARY KEY,
    tenant_id VARCHAR(100) NOT NULL,

    user_id INTEGER NOT NULL,
    candidate_id INTEGER NOT NULL,
    activation_token_id UUID NOT NULL,

    notification_type VARCHAR(50) NOT NULL,
    event_version INTEGER NOT NULL,
    link_ref VARCHAR(100) NOT NULL,
    payload JSONB NOT NULL,

    status VARCHAR(20) NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL,
    last_error TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    delivered_at TIMESTAMPTZ,

    CONSTRAINT ck_candidate_activation_outbox_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_candidate_activation_outbox_type CHECK (notification_type IN ('CANDIDATE_ACTIVATION')),
    CONSTRAINT ck_candidate_activation_outbox_event_version CHECK (event_version > 0),
    CONSTRAINT ck_candidate_activation_outbox_candidate_id CHECK (candidate_id > 0),
    CONSTRAINT ck_candidate_activation_outbox_link_ref CHECK (link_ref ~ '^cact-[0-9a-f]{32}$'),
    CONSTRAINT ck_candidate_activation_outbox_status CHECK (status IN ('PENDING', 'DELIVERED', 'FAILED')),
    CONSTRAINT ck_candidate_activation_outbox_attempts CHECK (attempts >= 0),
    -- Defence in depth: no URL, compact JWT, token parameter or bearer value can be stored.
    CONSTRAINT ck_candidate_activation_outbox_payload_no_link_material CHECK (
        payload::text !~ '://'
        AND payload::text !~ 'eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.'
        AND payload::text !~* '[?&]token='
        AND payload::text !~* 'bearer '
    ),

    -- Same-service FKs only.
    CONSTRAINT fk_candidate_activation_outbox_user
        FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_candidate_activation_outbox_token
        FOREIGN KEY (activation_token_id) REFERENCES candidate_activation_tokens (id) ON DELETE CASCADE,
    CONSTRAINT fk_candidate_activation_outbox_link_ref
        FOREIGN KEY (link_ref) REFERENCES candidate_activation_tokens (link_ref) ON DELETE CASCADE,

    -- Exactly one activation notification per activation token.
    CONSTRAINT uq_candidate_activation_outbox_token UNIQUE (activation_token_id)
);

CREATE INDEX ix_candidate_activation_outbox_status_next_attempt
    ON candidate_activation_outbox (status, next_attempt_at);

CREATE INDEX ix_candidate_activation_outbox_tenant_user
    ON candidate_activation_outbox (tenant_id, user_id);
