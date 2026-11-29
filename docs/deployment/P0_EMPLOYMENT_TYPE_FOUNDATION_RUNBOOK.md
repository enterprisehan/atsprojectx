# P0 Employment-Type Foundation — Release Runbook

| | |
|---|---|
| Change | `FREELANCER` job employment type; `TEMPORARY` kept distinct; one frontend employment-type map; offer guard (off) |
| Commits | `7d3693e` (P0) on `feature/employment-type-foundation`, baseline `d276406` |
| Services | job-service (migration **V17**), offer-service (config + API fields), frontend |
| Not affected | application-service, interview-service, auth-service, candidate-service, document-service, notification-service, api-gateway; Batch 2 Rate Card and Batch 3 outbox processing |
| Feature flag | `offer.offers.freelancer-requires-rate-card` / `OFFER_FREELANCER_REQUIRES_RATE_CARD` — **must stay `false`** (see §2) |

---

## 1. Mandatory deployment order

Deploy **one service at a time, in this order**, and finish each step's checks before starting the next.

| Step | Deploy | Why it must come here | Check before continuing |
|---|---|---|---|
| 1 | **job-service** (applies V17) | The new frontend sends `employmentType: "FREELANCER"`. The old job-service rejects it with 400, so Freelancer requisitions could not be posted. | Flyway reports V17 applied: `SELECT version, success FROM flyway_schema_history WHERE version = '17'`. `GET /api/v1/jobs?employmentType=FREELANCER` returns 200 (an empty list is fine). Existing jobs still list. |
| 2 | **offer-service** | Adds `commercialTrack` and `offerAvailable` to `GET /api/v1/offers/employment-types` and the (disabled) guard. Works with old and new job-service. | `GET /api/v1/offers/employment-types` returns 7 types, every one with `"offerAvailable": true` (proves the guard is off). Offer creation still succeeds for an existing application. |
| 3 | **frontend** | Needs both services above. | Requirements form shows 7 employment types. Opening an existing Consultant / Part-time requisition and saving it keeps its type. A new Freelancer requisition saves as `FREELANCER`. Selecting Temporary shows the HRMS-onboarding warning, and saving still works. |

Do not deploy the frontend first, and do not deploy all three at once.

After step 3, run the read-only TEMPORARY audit (`docs/migration/audit/README.md`) and hand the CSV to HR.

## 2. Feature guard: keep it off

`offer.offers.freelancer-requires-rate-card` defaults to `false` in `application.yaml`. No Kubernetes or Compose file sets it.

**Do not set it to `true` before direct Rate Cards (plan batch P5a) are live.** Until then a Rate Card can only be raised under an **accepted** offer. With the guard on:
- a FREELANCER requisition would have no commercial path at all;
- requisitions still stored as `TEMPORARY` would lose their Freelancer offer path until HR reclassifies them.

Existing Freelancer offers and their Rate Cards keep working with the guard on (verified by `FreelancerGuardLegacyOffersIntegrationTest`), but new freelancer hires would be stuck.

Verify after any configuration change: `GET /api/v1/offers/employment-types`. With the guard off, FREELANCER shows `"offerAvailable": true`.

## 3. No-rollback restriction

### The point of no return
The **first saved FREELANCER requisition**. Check it with (job_db, read-only):

```sql
SELECT (SELECT count(*) FROM jobs         WHERE employment_type = 'FREELANCER') AS freelancer_jobs,
       (SELECT count(*) FROM job_versions WHERE employment_type = 'FREELANCER') AS freelancer_job_versions;
```

### Before that point (both counts 0)
A normal rollback is allowed, in **reverse** order: frontend → offer-service → job-service. V17 can stay applied, and the widened CHECK constraint accepts every old value.

An old job-service is expected to start against it: job-service uses Flyway defaults, which ignore newer applied migrations. This has **not** been tested yet (see §6), so rehearse it in staging before relying on it.

### After that point (either count > 0)
| Component | Rollback to the pre-P0 image | Reason |
|---|---|---|
| **frontend** | **Forbidden** | The old form maps any unknown type to Full-time. Opening a FREELANCER requisition and saving it **silently rewrites it to `FULL_TIME`**, with no error. |
| **job-service** | **Forbidden** | The old `EmploymentType` enum has no `FREELANCER`. Any read or list that includes such a job (or its versions) fails with HTTP 500. |
| **V17 schema** | **Forbidden** | Narrowing the CHECK constraint fails while FREELANCER rows exist, and must not be forced. |
| offer-service | Allowed | It compares job types as plain text. The old image loses only the two new response fields, which no current client reads. |

From this point the only supported recovery is a **forward fix** (§4).

## 4. Forward-fix recovery procedure

1. **Contain**
   - Leave the offer guard off.
   - If the frontend misbehaves, tell recruiters not to edit requisitions until the fix ships. Reading is safe.
   - If job-service misbehaves, pause requisition creation and editing for staff. Applications, interviews and offers keep working.
2. **Diagnose** using the failing component's logs and the §1 checks. Collect the affected job ids with the §3 query extended with `id, tenant_id, title`.
3. **Fix forward**
   - Branch from the deployed commit (`7d3693e` or later).
   - Fix the defect and add a regression test.
   - Run the affected suites: `./mvnw -B test` (job-service, offer-service), `npm test && npm run build` (frontend).
   - Get the fix reviewed.
4. **Redeploy** only the affected components, still in §1 order. Repeat their checks.
5. **Repair data, if a requisition was saved with the wrong type:** use **Requirements → Edit** and choose the correct type. Job Service records a new job version, so the trail is kept. **Never** bulk-update `jobs.employment_type` or `job_versions.employment_type` in SQL: it bypasses the version history.
6. **Record** the incident: cause, affected job ids, the fix commit, and the checks re-run.

### Emergency only: re-enabling a rollback
If a forward fix is impossible and a pre-P0 image **must** run, FREELANCER rows have to be converted first. This loses information (which requisitions were Freelancer), so it needs written approval from the product owner and the DBA, plus a change ticket.

The procedure:
1. Export the affected rows (§3 query with `id, tenant_id, title`, from `jobs` and `job_versions`) to a CSV kept with the ticket.
2. Convert them **in one transaction**, after HR has confirmed the right fallback type for each row. Never default them to `FULL_TIME`. This SQL conversion is the only exception to §4 step 5, and only under the approvals above.
3. Re-run the §3 query: both counts must be 0.
4. Only then roll back, in reverse §1 order.
5. After the forward fix ships, restore the original types from the CSV through the normal edit flow.

## 5. Known findings (P0 review, not blocking)

| # | Finding | Location | Planned handling |
|---|---|---|---|
| F1 | With the guard on, the API message says "Raise a Rate Card for this application", which is not possible before P5a. The frontend text was reworded; the backend message was not. | `OfferService.java` (RateCardTrackRequiredException message) | Reword when P5a adds direct Rate Cards |
| F2 | The frontend `commercialTrack()` is used only by tests and duplicates the backend rule. The frontend does not read `offerAvailable` yet. | `frontend/src/lib/employmentTypes.js` | Use the API fields when the offer UI starts depending on them, or remove |
| F3 | The `commercialTrack` Javadoc says its routing "is enforced by" the flag, which blurs track and availability. | `RateCardRules.java` | Documentation fix |
| F4 | `offerAvailable` describes the requisition's own type. With the guard on, a FREELANCER offer on another type's job is also refused, while that type still reports `true`. | `RateCardRules.offerAvailable` | Document in the API description |
| F5 | "Do not enable before P5a" exists only as a comment. Nothing warns at startup. | `application.yaml` | Consider a startup warning, or tie it to the P5a direct-Rate-Card flag |
| F6 | A browser draft saved before P0 with "Freelancer" now posts `FREELANCER` (it used to post `TEMPORARY`). This is intended, but not tested or announced. | `RequirementForm.jsx` (draft restore) | Mention in the release note |
| F7 | V17 `ADD CONSTRAINT` scans `jobs` under a full lock. That is fine at the current size and matches V16. | `V17__add_freelancer_employment_type.sql` | Use `NOT VALID` + `VALIDATE` if `jobs` grows large |
| F8 | The audit script's 60-second statement timeout may abort on very large tables. The script is not in CI (verified by hand only). | `docs/migration/audit/temporary_employment_type_audit.sql` | Raise the timeout if needed; optional CI smoke test |

## 6. Missing tests

| Scenario | Status |
|---|---|
| Guard on: existing **accepted** FREELANCER offer → Rate Card create, send, revision, reissue, accept | **Added**: `FreelancerGuardLegacyOffersIntegrationTest` |
| Guard on: existing **pending** FREELANCER offer → candidate accept / decline (portal), review link + public respond, staff withdraw | **Added**: `FreelancerGuardLegacyOffersIntegrationTest` |
| Requirements list page: filter sends `FREELANCER` / `TEMPORARY`; label display; "·" separator spacing | Open (the page has no test file) |
| `JobDetailModal` and the `CandidateForm` job picker: Temporary vs Freelancer labels; `/mo` for Contract / Internship | Open |
| `CreateOfferModal`: pre-selection for FREELANCER / TEMPORARY job applications; showing `RATE_CARD_TRACK_REQUIRED` | Open |
| Pre-P0 images against V17 with FREELANCER rows (documents the §3 failure modes) | Open |
| Contract test tying the frontend employment-type list to the Java enum (the list is hard-coded in the test) | Open |
