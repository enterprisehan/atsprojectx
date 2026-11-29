ALTER TABLE applications
    ALTER COLUMN source SET NOT NULL;

ALTER TABLE applications
    ALTER COLUMN status SET DEFAULT 'SCREENING';

ALTER TABLE applications
    ALTER COLUMN status SET NOT NULL;

ALTER TABLE applications
ALTER COLUMN resume TYPE BYTEA
    USING CASE
        WHEN resume IS NULL THEN NULL
        ELSE convert_to(resume, 'UTF8')
END;