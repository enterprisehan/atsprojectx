-- Migration V7: durable candidate <-> auth account identity link.
--
-- candidate_id is a scalar reference to candidate-service's candidates.id
-- (no cross-service foreign key). It is written only by candidate
-- provisioning and becomes the candidateId claim of a CANDIDATE access token.
--
-- Existing rows are left NULL: no mapping is inferred from email. An
-- unmapped CANDIDATE account can still log in but cannot use the candidate
-- portal until provisioning binds it (see CandidateActivationService).

ALTER TABLE users
    ADD COLUMN candidate_id INTEGER;

-- Only a CANDIDATE account may ever carry a candidate mapping.
ALTER TABLE users
    ADD CONSTRAINT ck_users_candidate_id_candidate_only
        CHECK (candidate_id IS NULL OR user_type = 'CANDIDATE');

ALTER TABLE users
    ADD CONSTRAINT ck_users_candidate_id_positive
        CHECK (candidate_id IS NULL OR candidate_id > 0);

-- One candidate <-> one candidate account per tenant.
CREATE UNIQUE INDEX uq_users_tenant_candidate_id
    ON users (tenant_id, candidate_id)
    WHERE candidate_id IS NOT NULL;
