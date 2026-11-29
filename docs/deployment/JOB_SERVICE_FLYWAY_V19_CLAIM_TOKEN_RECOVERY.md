# Job Service — Flyway V19 Collision: Developer Database Recovery

| | |
|---|---|
| Change | The audit-outbox claim-token migration moves from a duplicate `V19` to **`V21__add_audit_outbox_claim_token.sql`**. The SQL is byte-identical. `V19__freelancer_engagement_and_job_options.sql` and `V20__requirement_reference_options_and_milestone_rules.sql` are unchanged. |
| Why | `fix/platform-hardening` (`d71d9f4`) and the freelancer line (`13d37c2`) each added a `V19`; merge `dc990b4` combined them. Flyway refuses two migrations with one version, so job-service could not start. |
| Service / database | job-service / `job_db` |
| Guard | `FlywayMigrationVersionUniquenessTest` (job-service unit test, runs in `./mvnw test` and in CI) fails the build on any duplicate version, including equivalent spellings such as `V19`, `V19.0`, `V19_0`, `V019`. |
| Automatic recovery | **None.** Every step below is manual and is run by the database owner. |

## 1. Which databases need action

Check the job database's history first (read-only):

```sql
SELECT installed_rank, version, description, script, checksum, success, installed_on
FROM flyway_schema_history
WHERE version IN ('18', '19', '20', '21') OR success = FALSE
ORDER BY installed_rank;
```

| What the query shows | Action |
|---|---|
| Highest version ≤ 18, no failed rows | **None.** The next job-service start applies V19 (freelancer), V20 and V21. |
| `19` = `freelancer engagement and job options`, `20` present | **None.** The next start applies V21 only. (The local Docker Compose `job_db` was in this state on 2026-11-11.) |
| `19` = `add audit outbox claim token` (script `V19__add_audit_outbox_claim_token.sql`), and **no** version 20 or 21 | **Recover with section 2.** This happens to a database that ran job-service from `fix/platform-hardening`, `c6dd784` or `d71d9f4`. |
| `19` = `add audit outbox claim token` **and** a version 20 row | Stop. This combination should not be possible with Flyway. Investigate before changing anything. |
| Any row with `success = FALSE` | Stop. Investigate that migration first. |

The local Kubernetes `job_db` was at version 15 on 2026-11-11, which needs no action.

## 2. Recovery: claim-token recorded as version 19

On such a database, the new build fails validation at version 19 (description and checksum mismatch). The freelancer tables do not exist yet. The claim-token columns already exist.

> **Do not run `flyway repair`.** Repair would rewrite the version-19 row to the freelancer migration **without running it**. The next migrate would then run V20 against tables that were never created, and fail. This behaviour is covered by `AuditOutboxClaimTokenV21MigrationTest.flywayRepair_isNotARecovery_forClaimTokenRecordedAsV19`.
>
> **Do not run `flyway clean`** on any database you want to keep.

1. **Stop job-service** so nothing writes to `job_db` during the change.
2. **Back up** the database, e.g. `pg_dump --format=custom --file job_db_before_v21.dump job_db`. Keep the file until section 3 passes.
3. **Confirm the state** (all read-only):
   ```sql
   -- must return claim_token and claim_expires_at
   SELECT column_name FROM information_schema.columns
   WHERE table_schema = 'public' AND table_name = 'audit_outbox'
     AND column_name IN ('claim_token', 'claim_expires_at');

   -- must return 0 (the freelancer V19 never ran here)
   SELECT COUNT(*) FROM information_schema.tables
   WHERE table_schema = 'public' AND table_name = 'job_option_categories';
   ```
   If either result differs, stop and investigate.
4. **Remove only the claim-token's version-19 history row**, in one transaction:
   ```sql
   BEGIN;
   DELETE FROM flyway_schema_history
   WHERE version = '19' AND script = 'V19__add_audit_outbox_claim_token.sql';
   -- expect: DELETE 1
   COMMIT;   -- ROLLBACK instead if the count is not 1
   ```
5. **Start the new job-service build.** Flyway applies:
   - `V19__freelancer_engagement_and_job_options.sql`
   - `V20__requirement_reference_options_and_milestone_rules.sql`
   - `V21__add_audit_outbox_claim_token.sql` — safe to run again: every statement is `IF NOT EXISTS` / `DROP … IF EXISTS` and re-creates the same constraint.

   The full sequence (delete the row, then migrate) is exercised on a disposable database by `AuditOutboxClaimTokenV21MigrationTest.claimTokenRecordedAsV19_failsValidation_untilOnlyThatRowIsDeleted_thenMigratesCleanly`.

## 3. Verify

```sql
SELECT version, description, success FROM flyway_schema_history
WHERE version IN ('19', '20', '21') ORDER BY installed_rank;
-- 19 freelancer engagement and job options  t
-- 20 requirement reference options and milestone rules  t
-- 21 add audit outbox claim token  t

SELECT pg_get_constraintdef(oid) FROM pg_constraint WHERE conname = 'ck_job_audit_outbox_status';
-- contains PENDING, PROCESSING, DELIVERED, FAILED
```

Also check that job-service starts, and that the audit outbox relay delivers (job create or update, then the audit log entry appears).

## 4. Roll back

- If step 4 or 5 fails: stop job-service and restore the step-2 dump (`pg_restore --clean --if-exists --dbname job_db job_db_before_v21.dump`). Then investigate before retrying.
- A disposable local database can instead be dropped and recreated. The new build then migrates it from V1.

## 5. Branches

Any branch that still carries `V19__add_audit_outbox_claim_token.sql` (for example `fix/platform-hardening`) will collide again when merged with the freelancer line. It must adopt the V21 name before it is merged. `FlywayMigrationVersionUniquenessTest` fails such a merge in CI.
