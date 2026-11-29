-- Decision A of the Python migration plan (Batch 2): CONSULTANT joins the
-- employment-type vocabulary. Widening a CHECK is backward compatible: every
-- existing row already satisfies the narrower set.
ALTER TABLE offers DROP CONSTRAINT ck_offers_employment_type;

ALTER TABLE offers ADD CONSTRAINT ck_offers_employment_type
    CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'CONTRACT', 'CONSULTANT',
                               'INTERNSHIP', 'TEMPORARY', 'FREELANCER'));
