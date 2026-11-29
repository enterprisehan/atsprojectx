-- Set default column value to PUBLISHED and update any existing non-closed/archived draft jobs to PUBLISHED
ALTER TABLE jobs ALTER COLUMN status SET DEFAULT 'PUBLISHED';

UPDATE jobs
SET status = 'PUBLISHED',
    published_at = COALESCE(published_at, NOW())
WHERE status IN ('DRAFT', 'PENDING_APPROVAL', 'APPROVED');
