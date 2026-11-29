-- Standardizes the six built-in RBAC role names to their canonical form.
-- Only rows with is_builtin = TRUE and one of the six known legacy names are
-- touched — custom, tenant-created roles (is_builtin = FALSE) are untouched
-- regardless of their name.
--
-- Idempotent and duplicate-safe: a rename is skipped for any tenant that
-- already has a row with the canonical name (the uq_role_defs_tenant_name
-- constraint would otherwise be violated, and PermissionService.ensureLoaded
-- never re-seeds a tenant that already has rows), leaving that tenant's old
-- row in place rather than failing the migration or creating a duplicate.

UPDATE role_defs
SET name = 'SYSTEM_ADMIN'
WHERE name = 'admin'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'SYSTEM_ADMIN'
  );

UPDATE role_defs
SET name = 'MANAGEMENT'
WHERE name = 'management'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'MANAGEMENT'
  );

UPDATE role_defs
SET name = 'HR_MANAGER'
WHERE name = 'hr_admin'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'HR_MANAGER'
  );

UPDATE role_defs
SET name = 'RECRUITER'
WHERE name = 'recruiter'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'RECRUITER'
  );

UPDATE role_defs
SET name = 'HIRING_MANAGER'
WHERE name = 'hiring_manager'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'HIRING_MANAGER'
  );

UPDATE role_defs
SET name = 'INTERVIEW_PANELIST'
WHERE name = 'interviewer'
  AND is_builtin = TRUE
  AND NOT EXISTS (
      SELECT 1 FROM role_defs existing
      WHERE existing.tenant_id = role_defs.tenant_id
        AND existing.name = 'INTERVIEW_PANELIST'
  );
