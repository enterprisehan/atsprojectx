-- P1 step 1: split candidate.move and interview.feedback out of the Candidates
-- and Calendar modules (permissions.Modules), so an Interview Panelist can see
-- candidates and give feedback without scheduling interviews or putting a
-- candidate on hold, dropping them or marking them duplicate.
--
--   candidates          candidate.view                 (was view + move)
--   pipeline_moves      candidate.move                 (new, nav=false)
--   calendar            interview.schedule             (was schedule + feedback)
--   interview_feedback  interview.feedback             (new, nav=false)
--
-- Product decision Q4:
--   1. Every non-admin role keeps its effective permissions: a role holding
--      candidates gains pipeline_moves, a role holding calendar gains
--      interview_feedback. Custom roles end here, unchanged in effect.
--   2. The built-in INTERVIEW_PANELIST loses calendar and pipeline_moves
--      (no interview.schedule, no candidate.move); it keeps candidates and
--      interview_feedback.
--   3. The built-in RECRUITER loses hm_review (no candidate.hm_review).
-- Admin roles get every permission whatever their modules, so they are left
-- alone. Any other module an administrator added to a built-in role is kept.
-- V5 left a built-in row under its legacy name ('interviewer', 'recruiter')
-- wherever the tenant already had the canonical row, and users may still hold
-- that legacy user_type, so steps 2 and 3 cover both names.
--
-- Every row this changes is copied first to role_defs_v10_backup, so the change
-- can be reversed exactly (docs/deployment/P1_PERMISSION_SPLIT_RUNBOOK.md).

-- Refuse to run, before changing anything, if a modules value is not a JSON
-- array: the updates below would fail half-way through such a row.
DO $$
DECLARE
    row_record RECORD;
    malformed INTEGER := 0;
BEGIN
    FOR row_record IN SELECT id, modules FROM role_defs LOOP
        BEGIN
            IF jsonb_typeof(row_record.modules::jsonb) <> 'array' THEN
                malformed := malformed + 1;
            END IF;
        EXCEPTION WHEN others THEN
            malformed := malformed + 1;
        END;
    END LOOP;
    IF malformed > 0 THEN
        RAISE EXCEPTION 'V10 permission split: % role_defs row(s) have modules that are not a JSON array. '
            'Fix them before migrating; nothing was changed.', malformed;
    END IF;
END
$$;

CREATE TABLE role_defs_v10_backup (
    role_def_id BIGINT PRIMARY KEY REFERENCES role_defs (id) ON DELETE CASCADE,
    tenant_id VARCHAR(100) NOT NULL,
    name VARCHAR(50) NOT NULL,
    modules_before TEXT NOT NULL,
    backed_up_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

INSERT INTO role_defs_v10_backup (role_def_id, tenant_id, name, modules_before)
SELECT id, tenant_id, name, modules
FROM role_defs
WHERE NOT is_admin
  AND (modules::jsonb @> '["candidates"]'
       OR modules::jsonb @> '["calendar"]'
       OR (is_builtin AND name IN ('RECRUITER', 'recruiter') AND modules::jsonb @> '["hm_review"]'));

-- 1. Keep every non-admin role's effective permissions.
UPDATE role_defs
SET modules = (modules::jsonb || '["pipeline_moves"]'::jsonb)::text
WHERE NOT is_admin
  AND modules::jsonb @> '["candidates"]'
  AND NOT modules::jsonb @> '["pipeline_moves"]';

UPDATE role_defs
SET modules = (modules::jsonb || '["interview_feedback"]'::jsonb)::text
WHERE NOT is_admin
  AND modules::jsonb @> '["calendar"]'
  AND NOT modules::jsonb @> '["interview_feedback"]';

-- 2. Built-in Interview Panelist: no scheduling, no hold / drop / duplicate.
UPDATE role_defs
SET modules = (modules::jsonb - 'calendar' - 'pipeline_moves')::text
WHERE is_builtin AND NOT is_admin AND name IN ('INTERVIEW_PANELIST', 'interviewer');

-- 3. Built-in Recruiter: no hiring-manager decisions.
UPDATE role_defs
SET modules = (modules::jsonb - 'hm_review')::text
WHERE is_builtin AND NOT is_admin AND name IN ('RECRUITER', 'recruiter');
