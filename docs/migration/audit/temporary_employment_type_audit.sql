-- Read-only audit of TEMPORARY requisitions (P0, decisions D1/D2).
--
-- Before P0 the requisition form saved "Freelancer" as TEMPORARY. P0 does not
-- convert any row: this script lists every TEMPORARY job with the evidence HR
-- needs to decide, job by job, whether it is really a Freelancer requisition.
-- HR then reclassifies through the normal job edit, which records a new job
-- version (the audit trail).
--
-- It writes nothing to either database. Every session is forced read-only
-- before the first query, and the only statements are SELECT and
-- COPY (...) TO STDOUT. Output goes to two CSV files in the current directory.
--
-- Run with psql (see README.md in this folder):
--   psql -X -v offer_db="host=... port=5432 dbname=offer_db user=... sslmode=require" \
--           -v job_db="host=... port=5432 dbname=job_db user=... sslmode=require" \
--           -f temporary_employment_type_audit.sql
--
-- Evidence used: a FREELANCER offer raised against the job. Before P0 that
-- was the only way a freelance hire could reach the Freelancer Portal, so it
-- is the strongest signal that the requisition was meant as Freelancer. A
-- TEMPORARY job with no such offer is not evidence of anything either way.

\set ON_ERROR_STOP on
\pset footer off

-- ---------------------------------------------------------------- offer_db
\connect :offer_db
SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY;
SET default_transaction_read_only = on;
SET statement_timeout = '60s';

BEGIN READ ONLY;

-- FREELANCER offers per job, carried to job_db as JSON (no table is created).
SELECT COALESCE(json_agg(json_build_object(
           'tenant_id', tenant_id,
           'job_id', job_id,
           'freelancer_offers', freelancer_offers,
           'accepted_freelancer_offers', accepted_freelancer_offers,
           'latest_freelancer_offer_at', latest_freelancer_offer_at)), '[]'::json)::text AS freelancer_evidence
FROM (
    SELECT tenant_id,
           job_id,
           count(*) AS freelancer_offers,
           count(*) FILTER (WHERE status = 'ACCEPTED') AS accepted_freelancer_offers,
           max(created_at) AS latest_freelancer_offer_at
    FROM offers
    WHERE employment_type = 'FREELANCER'
    GROUP BY tenant_id, job_id
) per_job
\gset

COMMIT;

-- ------------------------------------------------------------------ job_db
\connect :job_db
SET SESSION CHARACTERISTICS AS TRANSACTION READ ONLY;
SET default_transaction_read_only = on;
SET statement_timeout = '60s';

BEGIN READ ONLY;

-- 1. Every TEMPORARY requisition, with its FREELANCER-offer evidence.
\o temporary_jobs_audit.csv
COPY (
    SELECT j.tenant_id,
           j.id AS job_id,
           j.title,
           j.client,
           j.department,
           j.status,
           j.created_at,
           j.created_by_user_id,
           COALESCE(e.freelancer_offers, 0) AS freelancer_offers,
           COALESCE(e.accepted_freelancer_offers, 0) AS accepted_freelancer_offers,
           e.latest_freelancer_offer_at,
           CASE WHEN e.job_id IS NULL
                THEN 'REVIEW - no Freelancer offer; confirm with the requisition owner'
                ELSE 'REVIEW - has Freelancer offers; likely a Freelancer requisition'
           END AS suggested_review
    FROM jobs j
    LEFT JOIN json_to_recordset(:'freelancer_evidence'::json) AS e(
              tenant_id text, job_id uuid, freelancer_offers int,
              accepted_freelancer_offers int, latest_freelancer_offer_at timestamptz)
           ON e.job_id = j.id AND e.tenant_id = j.tenant_id
    WHERE j.employment_type = 'TEMPORARY'
    ORDER BY (e.job_id IS NULL), j.tenant_id, j.created_at
) TO STDOUT WITH (FORMAT csv, HEADER true);
\o

-- 2. FREELANCER offers on jobs that are not TEMPORARY, for awareness only
--    (the Batch 2 rules allowed FREELANCER on any job's offer).
\o freelancer_offers_on_other_job_types.csv
COPY (
    SELECT e.tenant_id,
           e.job_id,
           COALESCE(j.employment_type, 'JOB NOT FOUND IN THIS TENANT') AS job_employment_type,
           j.title,
           j.status,
           e.freelancer_offers,
           e.accepted_freelancer_offers,
           e.latest_freelancer_offer_at
    FROM json_to_recordset(:'freelancer_evidence'::json) AS e(
              tenant_id text, job_id uuid, freelancer_offers int,
              accepted_freelancer_offers int, latest_freelancer_offer_at timestamptz)
    LEFT JOIN jobs j ON j.id = e.job_id AND j.tenant_id = e.tenant_id
    WHERE j.employment_type IS DISTINCT FROM 'TEMPORARY'
    ORDER BY e.tenant_id, e.latest_freelancer_offer_at DESC
) TO STDOUT WITH (FORMAT csv, HEADER true);
\o

-- Summary on the terminal.
SELECT count(*) FILTER (WHERE e.job_id IS NOT NULL) AS temporary_jobs_with_freelancer_offers,
       count(*) FILTER (WHERE e.job_id IS NULL) AS temporary_jobs_without_freelancer_offers,
       count(*) AS temporary_jobs_total
FROM jobs j
LEFT JOIN json_to_recordset(:'freelancer_evidence'::json) AS e(tenant_id text, job_id uuid)
       ON e.job_id = j.id AND e.tenant_id = j.tenant_id
WHERE j.employment_type = 'TEMPORARY';

ROLLBACK;
