# TEMPORARY employment-type audit (P0)

## Why
Before P0 the requisition form stored **Freelancer** requisitions as `TEMPORARY`.

P0 adds a real `FREELANCER` type (job-service `V17`) and keeps `TEMPORARY` as a separate type (decisions D1/D2). **No existing row is converted.** Until HR reclassifies them, mislabelled requisitions show as **Temporary**.

## What the script does
`temporary_employment_type_audit.sql` is read-only:
- It forces every session read-only before the first query.
- It runs only `SELECT` and `COPY … TO STDOUT`.
- It creates no tables.

It reads `offer_db` first, to find jobs that already have `FREELANCER` offers (the strongest sign a requisition was meant as Freelancer). It then reads `job_db`. The script writes two CSV files to the current directory:

| File | Content |
|---|---|
| `temporary_jobs_audit.csv` | every `TEMPORARY` job, with its Freelancer-offer evidence and a suggested review note; jobs with evidence listed first |
| `freelancer_offers_on_other_job_types.csv` | Freelancer offers on jobs that are not `TEMPORARY` (allowed under the Batch 2 rules), for awareness only |

A terminal summary shows the counts.

## How to run
Requirements: `psql` 13 or later, and a read-only database account for each database (recommended; the script is read-only either way).

Run it from a working directory **outside the repository**. The CSVs are written to the current directory and are not covered by `.gitignore`.

```
cd <approved-HR-output-folder>
psql -X \
  -v offer_db="host=<offer-db-host> port=5432 dbname=offer_db user=<readonly-user> sslmode=require" \
  -v job_db="host=<job-db-host> port=5432 dbname=job_db user=<readonly-user> sslmode=require" \
  -f <repo>/docs/migration/audit/temporary_employment_type_audit.sql
```

Passwords come from `~/.pgpass` or `PGPASSWORD`. Never put them on the command line.

## What HR does with the result
1. Review each row of `temporary_jobs_audit.csv` with the requisition owner.
2. For a requisition that is really Freelancer: open it in **Requirements → Edit**, choose **Freelancer**, and save. Job Service records the change as a new job version, which is the audit trail.
3. Leave genuine Temporary requisitions unchanged.

Reclassifying a job does not change offers that already exist.

Do **not** bulk-update `jobs.employment_type` in SQL. A direct update bypasses the job version history.

## Handling the output
The CSVs contain requisition titles, clients and user ids. Store them only in the approved HR location, and never commit them.
