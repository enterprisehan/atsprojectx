-- A requisition may be created before its hiring manager is known; the
-- hiring manager is assigned later (Requirements list -> "Assign recruiters
-- & hiring manager"). The column dates from V1 (owner_user_id INTEGER NOT
-- NULL, renamed in V3), so the constraint is relaxed here. Existing rows are
-- unaffected: they all already have a value.
ALTER TABLE jobs ALTER COLUMN hiring_manager_user_id DROP NOT NULL;
