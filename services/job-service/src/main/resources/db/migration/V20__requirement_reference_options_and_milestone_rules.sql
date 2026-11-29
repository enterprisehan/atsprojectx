-- ============================================================================
-- V20: more configurable requirement options, and configurable milestone rules
--
-- Uses the V19 option store only (no new tables):
--   CURRENCY       budget currency choices (decision D1: forms offer these; the
--                  backends keep accepting any valid 3-letter code)
--   NOTICE_PERIOD  notice-period suggestions (decision D3: free text still allowed;
--                  jobs keep storing the text). Two flags say which suggestion a new
--                  requirement starts with (defaultForExperienced: 30 Days) and which
--                  one replaces it for a fresher or internship role
--                  (defaultForFreshers: Immediate), the form's behaviour before V20. Each is
--                  "exclusive": true on at most one option per tenant (checked by
--                  JobOptionService and backed by the partial unique indexes in 5).
--   SHIFT_TIMING   shift-timing suggestions (decision D3, same)
-- and a PRICING_MODEL attribute `allowsMilestones` (decision D4): milestones are
-- shown and accepted only for a model that requires or allows them.
-- Departments are deliberately NOT included (decision D2).
-- Employment types and work modes stay code-defined (decision D5).
-- Existing jobs, job history and admin-edited options are not modified.
-- Every statement is re-runnable: executing this script a second time changes nothing.
-- ============================================================================

-- 1. Categories -----------------------------------------------------------------
INSERT INTO job_option_categories (code, label, description, selection, required_for_freelancer, sort_order, attribute_schema)
VALUES
('CURRENCY', 'Currencies', 'Currencies a requirement budget, offer or rate card can be quoted in.', 'SINGLE', FALSE, 5,
 '{"symbol": {"type": "text", "label": "Symbol", "maxLength": 5}}'::jsonb),
('NOTICE_PERIOD', 'Notice periods', 'Notice-period suggestions on requirements (other values can still be typed).',
 'SINGLE', FALSE, 6,
 '{"defaultForExperienced": {"type": "boolean", "label": "Default for experienced hires", "exclusive": true},
   "defaultForFreshers": {"type": "boolean", "label": "Default for fresher and internship hires", "exclusive": true}}'::jsonb),
('SHIFT_TIMING', 'Shift timings', 'Shift-timing suggestions on requirements (other values can still be typed).',
 'SINGLE', FALSE, 7, '{}'::jsonb)
ON CONFLICT (code) DO NOTHING;

-- 2. Default templates: exactly the values the forms offered before V20 --------------
INSERT INTO job_option_templates (category_code, code, label, description, sort_order, attributes) VALUES
('CURRENCY', 'INR', 'INR', 'Indian rupee', 1, '{"symbol": "₹"}'),
('CURRENCY', 'USD', 'USD', 'US dollar', 2, '{"symbol": "$"}'),
('CURRENCY', 'GBP', 'GBP', 'Pound sterling', 3, '{"symbol": "£"}'),
('CURRENCY', 'EUR', 'EUR', 'Euro', 4, '{"symbol": "€"}'),
('NOTICE_PERIOD', 'IMMEDIATE', 'Immediate', NULL, 1, '{"defaultForFreshers": true}'),
('NOTICE_PERIOD', 'DAYS_15', '15 Days', NULL, 2, '{}'),
('NOTICE_PERIOD', 'DAYS_30', '30 Days', NULL, 3, '{"defaultForExperienced": true}'),
('NOTICE_PERIOD', 'DAYS_45', '45 Days', NULL, 4, '{}'),
('NOTICE_PERIOD', 'DAYS_60', '60 Days', NULL, 5, '{}'),
('NOTICE_PERIOD', 'DAYS_90', '90 Days', NULL, 6, '{}'),
('SHIFT_TIMING', 'GENERAL_0930', 'General Shift (9:30 AM - 6:30 PM IST)', NULL, 1, '{}'),
('SHIFT_TIMING', 'GENERAL_1000', 'General Shift (10:00 AM - 7:00 PM IST)', NULL, 2, '{}'),
('SHIFT_TIMING', 'UK_SHIFT', 'UK Shift (1:00 PM - 10:00 PM IST)', NULL, 3, '{}'),
('SHIFT_TIMING', 'US_SHIFT', 'US Shift (6:30 PM - 3:30 AM IST)', NULL, 4, '{}'),
('SHIFT_TIMING', 'ROTATIONAL', 'Rotational Shift', NULL, 5, '{}')
ON CONFLICT (category_code, code) DO NOTHING;

-- 3. allowsMilestones on pricing models ---------------------------------------------
UPDATE job_option_categories
SET attribute_schema = attribute_schema || '{"allowsMilestones": {"type": "boolean", "label": "Allows optional milestones", "behavioural": true}}'::jsonb
WHERE code = 'PRICING_MODEL';

UPDATE job_option_templates t
SET attributes = t.attributes || jsonb_build_object('allowsMilestones', v.allows)
FROM (VALUES ('HOURLY', FALSE), ('FIXED_PRICE', TRUE), ('MILESTONE', TRUE), ('RETAINER', FALSE)) AS v(code, allows)
WHERE t.category_code = 'PRICING_MODEL' AND t.code = v.code;

-- Seeded (system_default) pricing models get the template's value ONLY where the
-- key is missing: nothing an admin has set is overwritten. Admin-created models
-- without the key behave as "does not allow" unless they require milestones.
UPDATE job_options o
SET attributes = o.attributes || jsonb_build_object('allowsMilestones', t.attributes -> 'allowsMilestones'),
    version = o.version + 1,
    updated_at = CURRENT_TIMESTAMP
FROM job_option_templates t
WHERE o.category_code = 'PRICING_MODEL' AND o.system_default
  AND t.category_code = o.category_code AND t.code = o.code
  AND NOT (o.attributes ? 'allowsMilestones');

-- 4. New categories for every existing tenant (new tenants get them on first use) ----
INSERT INTO job_options (id, tenant_id, category_code, code, label, description, sort_order, system_default, attributes)
SELECT gen_random_uuid(), t.tenant_id, tpl.category_code, tpl.code, tpl.label, tpl.description, tpl.sort_order,
       TRUE, tpl.attributes
FROM (SELECT tenant_id FROM jobs UNION SELECT tenant_id FROM job_options) t
CROSS JOIN job_option_templates tpl
WHERE tpl.category_code IN ('CURRENCY', 'NOTICE_PERIOD', 'SHIFT_TIMING')
ON CONFLICT (tenant_id, category_code, code) DO NOTHING;

-- 5. At most one notice-period default of each kind per tenant ------------------------
-- Database backstop for the "exclusive" attributes above (JobOptionService gives the
-- readable 409 first). Partial indexes: only flagged rows are indexed.
CREATE UNIQUE INDEX IF NOT EXISTS uq_job_options_notice_default_experienced
    ON job_options (tenant_id)
    WHERE category_code = 'NOTICE_PERIOD' AND attributes ->> 'defaultForExperienced' = 'true';
CREATE UNIQUE INDEX IF NOT EXISTS uq_job_options_notice_default_freshers
    ON job_options (tenant_id)
    WHERE category_code = 'NOTICE_PERIOD' AND attributes ->> 'defaultForFreshers' = 'true';
