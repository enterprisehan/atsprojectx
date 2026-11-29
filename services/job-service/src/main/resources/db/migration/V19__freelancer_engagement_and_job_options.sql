-- ============================================================================
-- V19: data-driven freelancer requirement details
--
-- 1. One generic, tenant-scoped option store for business choices that Admin /
--    Management manage without code changes (pricing models, payment bases,
--    engagement types, availability options):
--      job_option_categories  system-defined: each binds to a job field and a rule
--      job_option_templates   the default options, copied to every tenant
--      job_options            the tenant's own options (never deleted; deactivated)
-- 2. Freelancer engagement details on jobs (null for every other employment type),
--    user-defined deliverables / acceptance criteria / milestones, and an
--    engagement snapshot on job_versions so history keeps the labels as saved.
-- Workflow types (employment type, work mode, status) stay code-defined enums.
-- ============================================================================

-- 0. Preflight (report only): freelancer jobs created before V19 have no
--    engagement details. They are not blocked here; the service requires the
--    details the next time such a job is saved.
DO $$
DECLARE
    v_freelancer_jobs INTEGER;
BEGIN
    SELECT COUNT(*) INTO v_freelancer_jobs FROM jobs WHERE employment_type = 'FREELANCER';
    RAISE NOTICE 'V19: % existing FREELANCER job(s) have no engagement details yet', v_freelancer_jobs;
END $$;

-- 1. Categories ---------------------------------------------------------------
CREATE TABLE job_option_categories (
    code             VARCHAR(40)  PRIMARY KEY,
    label            VARCHAR(100) NOT NULL,
    description      VARCHAR(500),
    selection        VARCHAR(10)  NOT NULL,
    required_for_freelancer BOOLEAN NOT NULL,
    sort_order       INTEGER      NOT NULL,
    -- Allowed attribute keys and their types; the admin UI renders editors from
    -- it and the service validates every option's attributes against it.
    attribute_schema JSONB        NOT NULL DEFAULT '{}'::jsonb,
    CONSTRAINT ck_job_option_categories_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,39}$'),
    CONSTRAINT ck_job_option_categories_selection CHECK (selection IN ('SINGLE', 'MULTIPLE'))
);

INSERT INTO job_option_categories (code, label, description, selection, required_for_freelancer, sort_order, attribute_schema)
VALUES
('PRICING_MODEL', 'Pricing models', 'How a freelancer engagement is priced.', 'SINGLE', TRUE, 1, '{
  "budgetUnit": {"type": "enum", "label": "Budget unit", "required": true, "immutableWhenReferenced": true,
                 "values": [{"code": "HOUR", "label": "per hour"}, {"code": "DAY", "label": "per day"},
                            {"code": "WEEK", "label": "per week"}, {"code": "MONTH", "label": "per month"},
                            {"code": "PROJECT", "label": "for the whole project"}]},
  "requiresHoursPerWeek": {"type": "boolean", "label": "Requires expected hours per week", "behavioural": true},
  "requiresMilestones": {"type": "boolean", "label": "Requires milestones", "behavioural": true},
  "rateCardBillingType": {"type": "externalCode", "label": "Rate-card billing type to prefill",
                          "source": "RATE_CARD_FREELANCER_BILLING_TYPES"}
}'::jsonb),
('PAYMENT_BASIS', 'Payment bases', 'When and how a freelancer is paid.', 'SINGLE', TRUE, 2, '{
  "allowedPricingModels": {"type": "optionCodes", "category": "PRICING_MODEL",
                           "label": "Allowed with pricing models (none selected = any)", "behavioural": true}
}'::jsonb),
('ENGAGEMENT_TYPE', 'Engagement types', 'The kind of freelance engagement.', 'SINGLE', FALSE, 3, '{}'::jsonb),
('AVAILABILITY', 'Availability options', 'Availability expected from the freelancer.', 'MULTIPLE', FALSE, 4, '{}'::jsonb);

-- 2. Default templates ----------------------------------------------------------
CREATE TABLE job_option_templates (
    category_code VARCHAR(40)  NOT NULL REFERENCES job_option_categories (code),
    code          VARCHAR(50)  NOT NULL,
    label         VARCHAR(100) NOT NULL,
    description   VARCHAR(500),
    sort_order    INTEGER      NOT NULL,
    attributes    JSONB        NOT NULL DEFAULT '{}'::jsonb,
    PRIMARY KEY (category_code, code)
);

INSERT INTO job_option_templates (category_code, code, label, description, sort_order, attributes) VALUES
('PRICING_MODEL', 'HOURLY', 'Hourly', 'Paid for hours worked.', 1,
 '{"budgetUnit": "HOUR", "requiresHoursPerWeek": true, "requiresMilestones": false, "rateCardBillingType": "HOURLY"}'),
('PRICING_MODEL', 'FIXED_PRICE', 'Fixed price', 'One agreed price for the whole project.', 2,
 '{"budgetUnit": "PROJECT", "requiresHoursPerWeek": false, "requiresMilestones": false, "rateCardBillingType": "FIXED"}'),
('PRICING_MODEL', 'MILESTONE', 'Milestone-based', 'Paid as agreed milestones are completed.', 3,
 '{"budgetUnit": "PROJECT", "requiresHoursPerWeek": false, "requiresMilestones": true, "rateCardBillingType": "FIXED"}'),
('PRICING_MODEL', 'RETAINER', 'Retainer', 'A recurring monthly fee for reserved capacity.', 4,
 '{"budgetUnit": "MONTH", "requiresHoursPerWeek": true, "requiresMilestones": false}'),
('PAYMENT_BASIS', 'TIMESHEET', 'Approved timesheets', 'Paid against approved timesheets.', 1,
 '{"allowedPricingModels": ["HOURLY", "RETAINER"]}'),
('PAYMENT_BASIS', 'ON_MILESTONE', 'On milestone completion', 'Paid as each milestone is accepted.', 2,
 '{"allowedPricingModels": ["MILESTONE"]}'),
('PAYMENT_BASIS', 'MONTHLY_INVOICE', 'Monthly invoice', 'Invoiced once a month.', 3,
 '{"allowedPricingModels": ["HOURLY", "RETAINER"]}'),
('PAYMENT_BASIS', 'ON_COMPLETION', 'On completion', 'Paid when the project is accepted.', 4,
 '{"allowedPricingModels": ["FIXED_PRICE", "MILESTONE"]}'),
('ENGAGEMENT_TYPE', 'PROJECT_BASED', 'Project-based', NULL, 1, '{}'),
('ENGAGEMENT_TYPE', 'ONGOING_SUPPORT', 'Ongoing support', NULL, 2, '{}'),
('ENGAGEMENT_TYPE', 'STAFF_AUGMENTATION', 'Staff augmentation', NULL, 3, '{}'),
('AVAILABILITY', 'FULL_TIME_AVAILABILITY', 'Full-time (about 40 h/week)', NULL, 1, '{}'),
('AVAILABILITY', 'PART_TIME_AVAILABILITY', 'Part-time', NULL, 2, '{}'),
('AVAILABILITY', 'WEEKENDS', 'Weekends', NULL, 3, '{}'),
('AVAILABILITY', 'ON_CALL', 'On call', NULL, 4, '{}');

-- 3. Tenant options -------------------------------------------------------------
CREATE TABLE job_options (
    id                 UUID         PRIMARY KEY,
    tenant_id          VARCHAR(100) NOT NULL,
    category_code      VARCHAR(40)  NOT NULL REFERENCES job_option_categories (code),
    code               VARCHAR(50)  NOT NULL,
    label              VARCHAR(100) NOT NULL,
    description        VARCHAR(500),
    sort_order         INTEGER      NOT NULL DEFAULT 0,
    active             BOOLEAN      NOT NULL DEFAULT TRUE,
    system_default     BOOLEAN      NOT NULL DEFAULT FALSE,
    attributes         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    version            INTEGER      NOT NULL DEFAULT 0,
    created_by_user_id INTEGER,
    updated_by_user_id INTEGER,
    created_at         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at         TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT ck_job_options_tenant_not_blank CHECK (TRIM(tenant_id) <> ''),
    CONSTRAINT ck_job_options_code CHECK (code ~ '^[A-Z][A-Z0-9_]{1,49}$'),
    CONSTRAINT ck_job_options_label_not_blank CHECK (TRIM(label) <> ''),
    CONSTRAINT ck_job_options_attributes_object CHECK (jsonb_typeof(attributes) = 'object'),
    CONSTRAINT uq_job_options_tenant_category_code UNIQUE (tenant_id, category_code, code),
    CONSTRAINT uq_job_options_id_tenant UNIQUE (id, tenant_id)
);

CREATE INDEX ix_job_options_tenant_category ON job_options (tenant_id, category_code, active, sort_order);

-- Options are referenced by jobs and job history: never deleted, and their
-- identity (id, tenant, category, code) never changes. Labels may change;
-- job_versions keeps the label as saved.
CREATE FUNCTION trg_job_options_protect() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'JOB_OPTION_DELETE_PROHIBITED: job options are deactivated, never deleted';
    END IF;
    IF NEW.id IS DISTINCT FROM OLD.id OR NEW.tenant_id IS DISTINCT FROM OLD.tenant_id
       OR NEW.category_code IS DISTINCT FROM OLD.category_code OR NEW.code IS DISTINCT FROM OLD.code THEN
        RAISE EXCEPTION 'JOB_OPTION_IDENTITY_IMMUTABLE: id, tenant, category and code cannot change';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_job_options_protect
    BEFORE UPDATE OR DELETE ON job_options
    FOR EACH ROW EXECUTE FUNCTION trg_job_options_protect();

-- Defaults for every tenant that already has jobs. New tenants get the same
-- templates from the service on first use (same INSERT ... SELECT, idempotent).
INSERT INTO job_options (id, tenant_id, category_code, code, label, description, sort_order, system_default, attributes)
SELECT gen_random_uuid(), t.tenant_id, tpl.category_code, tpl.code, tpl.label, tpl.description, tpl.sort_order,
       TRUE, tpl.attributes
FROM (SELECT DISTINCT tenant_id FROM jobs) t
CROSS JOIN job_option_templates tpl
ON CONFLICT (tenant_id, category_code, code) DO NOTHING;

-- 4. Freelancer engagement details on jobs -------------------------------------
ALTER TABLE jobs
    ADD COLUMN pricing_model_option_id   UUID,
    ADD COLUMN payment_basis_option_id   UUID,
    ADD COLUMN engagement_type_option_id UUID,
    -- The pricing model's budget unit at save time, so min/max_salary keep their
    -- meaning even if the option is later reconfigured.
    ADD COLUMN budget_unit               VARCHAR(20),
    ADD COLUMN expected_hours_per_week   SMALLINT,
    ADD COLUMN project_overview          TEXT,
    ADD COLUMN project_scope             TEXT,
    ADD COLUMN expected_start_date       DATE,
    ADD COLUMN expected_end_date         DATE,
    ADD COLUMN engagement_ongoing        BOOLEAN,
    ADD COLUMN timezone_overlap          VARCHAR(200),
    ADD COLUMN availability_notes        VARCHAR(500),
    ADD CONSTRAINT fk_jobs_pricing_model_option
        FOREIGN KEY (pricing_model_option_id, tenant_id) REFERENCES job_options (id, tenant_id),
    ADD CONSTRAINT fk_jobs_payment_basis_option
        FOREIGN KEY (payment_basis_option_id, tenant_id) REFERENCES job_options (id, tenant_id),
    ADD CONSTRAINT fk_jobs_engagement_type_option
        FOREIGN KEY (engagement_type_option_id, tenant_id) REFERENCES job_options (id, tenant_id),
    -- Every other employment type keeps its workflow: none of these may be set.
    ADD CONSTRAINT ck_jobs_engagement_freelancer_only CHECK (
        employment_type = 'FREELANCER'
        OR (pricing_model_option_id IS NULL AND payment_basis_option_id IS NULL
            AND engagement_type_option_id IS NULL AND budget_unit IS NULL
            AND expected_hours_per_week IS NULL AND project_overview IS NULL AND project_scope IS NULL
            AND expected_start_date IS NULL AND expected_end_date IS NULL AND engagement_ongoing IS NULL
            AND timezone_overlap IS NULL AND availability_notes IS NULL)),
    ADD CONSTRAINT ck_jobs_expected_hours CHECK (expected_hours_per_week IS NULL OR expected_hours_per_week BETWEEN 1 AND 80),
    ADD CONSTRAINT ck_jobs_engagement_dates CHECK (
        expected_end_date IS NULL OR expected_start_date IS NULL OR expected_end_date >= expected_start_date),
    ADD CONSTRAINT ck_jobs_engagement_end_or_ongoing CHECK (
        NOT (expected_end_date IS NOT NULL AND engagement_ongoing IS TRUE)),
    ADD CONSTRAINT ck_jobs_budget_unit CHECK (budget_unit IS NULL OR budget_unit ~ '^[A-Z][A-Z0-9_]{1,19}$');

-- 5. Multi-select availability --------------------------------------------------
CREATE TABLE job_availability_selections (
    job_id    UUID NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    option_id UUID NOT NULL REFERENCES job_options (id),
    PRIMARY KEY (job_id, option_id)
);

-- 6. A referenced option must be the job's tenant's and of the right category.
CREATE FUNCTION job_option_matches(p_option_id UUID, p_tenant_id VARCHAR, p_category VARCHAR)
RETURNS BOOLEAN LANGUAGE sql STABLE AS $$
    SELECT EXISTS (SELECT 1 FROM job_options
                   WHERE id = p_option_id AND tenant_id = p_tenant_id AND category_code = p_category)
$$;

CREATE FUNCTION trg_jobs_option_categories() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.pricing_model_option_id IS NOT NULL
       AND NOT job_option_matches(NEW.pricing_model_option_id, NEW.tenant_id, 'PRICING_MODEL') THEN
        RAISE EXCEPTION 'JOB_OPTION_CATEGORY_MISMATCH: pricing_model_option_id is not a PRICING_MODEL of this tenant';
    END IF;
    IF NEW.payment_basis_option_id IS NOT NULL
       AND NOT job_option_matches(NEW.payment_basis_option_id, NEW.tenant_id, 'PAYMENT_BASIS') THEN
        RAISE EXCEPTION 'JOB_OPTION_CATEGORY_MISMATCH: payment_basis_option_id is not a PAYMENT_BASIS of this tenant';
    END IF;
    IF NEW.engagement_type_option_id IS NOT NULL
       AND NOT job_option_matches(NEW.engagement_type_option_id, NEW.tenant_id, 'ENGAGEMENT_TYPE') THEN
        RAISE EXCEPTION 'JOB_OPTION_CATEGORY_MISMATCH: engagement_type_option_id is not an ENGAGEMENT_TYPE of this tenant';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_jobs_option_categories
    BEFORE INSERT OR UPDATE OF pricing_model_option_id, payment_basis_option_id, engagement_type_option_id, tenant_id
    ON jobs FOR EACH ROW EXECUTE FUNCTION trg_jobs_option_categories();

CREATE FUNCTION trg_job_availability_option() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT job_option_matches(NEW.option_id, (SELECT tenant_id FROM jobs WHERE id = NEW.job_id), 'AVAILABILITY') THEN
        RAISE EXCEPTION 'JOB_OPTION_CATEGORY_MISMATCH: availability option is not an AVAILABILITY option of the job''s tenant';
    END IF;
    IF (SELECT employment_type FROM jobs WHERE id = NEW.job_id) <> 'FREELANCER' THEN
        RAISE EXCEPTION 'JOB_ENGAGEMENT_FREELANCER_ONLY: availability options apply to FREELANCER jobs only';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_job_availability_option
    BEFORE INSERT OR UPDATE ON job_availability_selections
    FOR EACH ROW EXECUTE FUNCTION trg_job_availability_option();

-- 7. User-defined deliverables and acceptance criteria ---------------------------
CREATE TABLE job_engagement_items (
    id          BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    job_id      UUID NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    item_type   VARCHAR(30) NOT NULL,
    sequence_no INTEGER NOT NULL,
    text        VARCHAR(2000) NOT NULL,
    CONSTRAINT ck_job_engagement_items_type CHECK (item_type IN ('DELIVERABLE', 'ACCEPTANCE_CRITERION')),
    CONSTRAINT ck_job_engagement_items_sequence CHECK (sequence_no >= 1),
    CONSTRAINT ck_job_engagement_items_text CHECK (TRIM(text) <> ''),
    CONSTRAINT uq_job_engagement_items_sequence UNIQUE (job_id, item_type, sequence_no)
);

-- 8. User-defined milestones -----------------------------------------------------
CREATE TABLE job_milestones (
    id                 BIGINT GENERATED BY DEFAULT AS IDENTITY PRIMARY KEY,
    job_id             UUID NOT NULL REFERENCES jobs (id) ON DELETE CASCADE,
    sequence_no        INTEGER NOT NULL,
    description        VARCHAR(1000) NOT NULL,
    target_date        DATE,
    amount             NUMERIC(12, 2),
    percentage         NUMERIC(5, 2),
    payment_conditions VARCHAR(1000),
    CONSTRAINT ck_job_milestones_sequence CHECK (sequence_no >= 1),
    CONSTRAINT ck_job_milestones_description CHECK (TRIM(description) <> ''),
    CONSTRAINT ck_job_milestones_amount CHECK (amount IS NULL OR amount > 0),
    CONSTRAINT ck_job_milestones_percentage CHECK (percentage IS NULL OR (percentage > 0 AND percentage <= 100)),
    CONSTRAINT ck_job_milestones_one_value CHECK (num_nonnulls(amount, percentage) = 1),
    CONSTRAINT uq_job_milestones_sequence UNIQUE (job_id, sequence_no)
);

CREATE FUNCTION trg_job_engagement_children_freelancer_only() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (SELECT employment_type FROM jobs WHERE id = NEW.job_id) <> 'FREELANCER' THEN
        RAISE EXCEPTION 'JOB_ENGAGEMENT_FREELANCER_ONLY: % rows apply to FREELANCER jobs only', TG_TABLE_NAME;
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER trg_job_engagement_items_freelancer_only
    BEFORE INSERT OR UPDATE ON job_engagement_items
    FOR EACH ROW EXECUTE FUNCTION trg_job_engagement_children_freelancer_only();

CREATE TRIGGER trg_job_milestones_freelancer_only
    BEFORE INSERT OR UPDATE ON job_milestones
    FOR EACH ROW EXECUTE FUNCTION trg_job_engagement_children_freelancer_only();

-- 9. History: the engagement as saved, with codes AND labels at that moment ------
ALTER TABLE job_versions ADD COLUMN engagement_snapshot JSONB;
