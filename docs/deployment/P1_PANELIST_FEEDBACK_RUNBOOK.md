# P1 Step 3 — Panelist-Specific Feedback: Release Runbook

| | |
|---|---|
| Change | Interview feedback becomes one record per tenant, interview and author. Only attendees can submit. Panelists see only their own feedback. New `GET /{id}/feedbacks` for authorized readers. |
| Services | interview-service (migration **V4**; Kubernetes strategy **Recreate**; new `JOB_SERVICE_URL`), application-service (timeline hides feedback comments) |
| Data | `interview_feedback` in interview_db: one unique constraint is replaced. No row is changed. `application_status_history` is **not** changed. |
| Namespace / deployment | `talent-hiring` / `deployment/interview-service` (port 8086), `deployment/application-service` |
| Also covers | Part A (section 7) and Part B (section 8, migration **V5**) |

**Release blocked:** security findings M1, M2 and M3 must be corrected before deployment ([combined runbook, section 12](P1_COMBINED_RELEASE_RUNBOOK.md#12-security-findings-that-block-release)).

## 1. What changes for users
| Caller | `POST`/`PUT`/`GET /{id}/feedback` | `GET /{id}/feedbacks` | Summary fields on `GET /interviews` and `GET /interviews/{id}` |
|---|---|---|---|
| Attendee | own record only | 403 | own record only |
| Interview creator, not an attendee | 403 | every record | latest record |
| `SYSTEM_ADMIN`, `MANAGEMENT`, `HR_MANAGER`, not an attendee | 403 | every record | latest record |
| Job's assigned hiring manager, not an attendee | 403 | every record | own record only (none, unless also a panelist) |
| Other hiring manager | 403 | 403 | own record only |
| Anyone else in the tenant | 404 | 404 | the interview is not visible to them |
| Another tenant | 404 | 404 | the interview is not visible to them |

A creator or assigned hiring manager who is also an attendee can read every record through that grant. Being an attendee never grants it on its own.

Until M2 is corrected (combined runbook, section 12.2), anyone who can reschedule an interview today, including any hiring manager and the interview's creator, can add themselves as an attendee through reschedule, so this table does not fully hold for them.

Other behaviour changes:
- **Pipeline:** only the first feedback that succeeds moves the application (`l1.feedback` / `l2.feedback`). Later submissions and edits do not call application-service. A later panelist's record shows `syncStatus: NOT_APPLICABLE`.
- **Timeline:** scorecard comments are no longer sent as the status reason. `GET /applications/{id}/timeline` returns `reason: null` for every `l1.feedback` / `l2.feedback` entry, including existing ones. The stored history is unchanged. Authorized readers use `/feedbacks` instead.
- **Historical records:** kept with their original author. A record whose author is not an attendee is visible only through `/feedbacks`; its author can no longer read or edit it through `/feedback`.

## 2. Required order
1. **Confirm job-service.** No job-service change is part of this release, but the running version's `GET /api/v1/jobs/{id}` must return `tenantId` and `hiringManagerUserId`.
2. **Deploy application-service** with the flag `true` (section 8.5), after the keys are placed. It changes the timeline and decision rights (section 8.1), and must deploy before interview-service.
3. **Deploy interview-service** (§3). V4 and V5 run when the new pod starts.
4. **Deploy the frontend follow-up** (§6) as soon as it is available.

## 3. Recreate strategy: expected outage
`k8s/base/interview-service/deployment.yaml` uses `strategy: type: Recreate`, so Kubernetes stops every old pod before starting a new one. Without this, an old pod running next to migrated data returns a 500 for the detail and feedback calls of any interview with more than one record, shows one panelist's recommendation to every viewer of its list, and lets any feedback holder edit a single record.

**Expected outage**, on every interview-service restart from now on:
- **Length:** from old-pod termination until the new pod is Ready, normally tens of seconds. V4 is two `ALTER TABLE` statements that take a brief exclusive lock while the new unique index builds on `interview_feedback`.
- **During it:** every `/api/v1/interviews/**` call fails (scheduling, Calendar, My Interviews, scorecards), and the gateway answers with its JSON 502 or 504 upstream error.
- **Not affected:** other services.
- **Scheduling:** announce it, and schedule outside peak hours.

**Verify the old pod is gone:**
```
kubectl -n talent-hiring rollout status deployment/interview-service
kubectl -n talent-hiring get pods -l app.kubernetes.io/name=interview-service -o wide
kubectl -n talent-hiring get replicasets -l app.kubernetes.io/name=interview-service
```
Only the newest ReplicaSet has pods, and no pod is `Terminating`.

## 4. Verification
Read-only, on interview_db:
```sql
SELECT version, success FROM flyway_schema_history WHERE version IN ('4', '5') ORDER BY installed_rank;  -- 4 | t and 5 | t
SELECT conname FROM pg_constraint
WHERE conrelid = 'interview_feedback'::regclass AND contype = 'u';       -- only uq_interview_feedback_tenant_interview_author
```
Record `SELECT count(*) FROM interview_feedback` before the release. The count must be the same immediately after.

Then, in the deployed environment:
- A panelist on the panel can submit, edit and read their own record; `GET /{id}/feedbacks` returns 403 for them.
- A second panelist's `GET /{id}/feedback` returns 404 until they submit.
- The assigned hiring manager's `GET /{id}/feedbacks` returns every record. This also proves `JOB_SERVICE_URL` works: a wrong value returns 503.
- `GET /applications/{id}/timeline` shows no comment on `l1.feedback` / `l2.feedback` entries.

## 5. Rollback restrictions
**Before any interview has a second record**, rollback is safe:
1. Check: this returns no rows.
   ```sql
   SELECT tenant_id, interview_id, count(*) FROM interview_feedback
   GROUP BY tenant_id, interview_id HAVING count(*) > 1;
   ```
2. Roll back the image: `kubectl -n talent-hiring set image deployment/interview-service interview-service=<image recorded in section 8.5 step 0>`. Do not use `rollout undo`, which can return a different revision. This command has not been tested on a cluster. The previous image runs against the V4 constraint, but it lets any feedback holder edit a single record again, so this reopens the original problem.
3. Keep V4's constraint and its Flyway record. V4 and V5 ship together and migrations are forward-only (section 8.6), so this release does not restore the old constraint.

**Once any interview has a second record, do not roll back the image.**
- The previous image returns a 500 for the detail and feedback calls of such an interview, because it expects one record. Its list endpoint still works, and shows one panelist's recommendation to every viewer.
- The old constraint cannot be restored, because the data violates it.
- Deleting records to make rollback possible would destroy panelists' feedback. Fix forward instead.

**Rolling back application-service** brings the leak back: existing feedback comments become visible on the timeline again to every `candidate.view` holder. Once the relay is running, follow section 8.6: set `INTERVIEW_OUTBOX_RELAY_ENABLED=false` first.

## 6. Required frontend follow-up
Step 3 is backend only. Until the following is released, the UI has these gaps; no data is exposed by them.

| Area | Gap | Required change |
|---|---|---|
| `Calendar.jsx` (check `MyInterviews.jsx` too) | The scorecard button appears for non-attendees, who get a 403 when it opens or on submit. | Show the button only to attendees. |
| `InterviewScorecardModal.jsx` | It treats a 404 as "no scorecard yet", but shows a 403 as an error. | Handle a 403 clearly, or don't open the modal for non-attendees. |
| New screen | Hiring managers and creators have no way to read `GET /{id}/feedbacks`. | Add a read-only "all feedback" view for authorized readers. |
| `CandidateDetailModal.jsx`, `MyInterviews.jsx`, `Calendar.jsx` | "Feedback Received" and the recommendation badge now show one record, or only the viewer's own. An assigned hiring manager sees "Pending" even when panelists have submitted. | Reword them, and show per-panelist results from `/feedbacks` to authorized readers. |
| `analyticsOverview.js` | The count of interviews with feedback uses the viewer-scoped `hasFeedback`, so it is lower for non-admin viewers. | Decide the intended metric, and source it accordingly. |
| Candidate timeline | Feedback entries no longer show a comment. | No code change needed; mention it in release notes. |

## 7. Follow-up Part A: attendee identity
Changes interview-service only. There is no migration. Two optional settings are new: `AUTH_SERVICE_CONNECT_TIMEOUT` (default 2s) and `AUTH_SERVICE_READ_TIMEOUT` (default 5s).

**What changes for users**
- A user whose email matches an attendee row holding a **different** user ID no longer sees that interview: list, detail, cancel, reschedule and feedback all return 404 instead of 200 or 403.
- A row with no user ID matches by email **only once auth-service confirms**, with the caller's token, that the email belongs to exactly one active staff account in the caller's tenant, and that account is the caller. This applies to list, detail, cancel, reschedule and feedback. Stored user IDs, interview creators and tenant-wide roles need no confirmation and no auth-service call.
- If the email is ambiguous, belongs to another account, or isn't listed, the caller doesn't count as an attendee: the row is hidden from the list, and other calls return 404.
- If auth-service fails or times out, unbound rows are hidden from the list with a warning in the logs, while rows with a stored user ID still show. Detail, cancel, reschedule and feedback calls that depend on an unbound row return 503. Nothing is saved.
- A confirmed caller's first submission (`POST` or `PUT`) binds the row to their user ID. `GET` never binds. `GET /{id}/feedbacks` never confirms, so an email-only caller who isn't an authorized reader gets 404.
- A stored user ID is never replaced, by binding or by reschedule.
- Scheduling or rescheduling with an email that matches more than one active account in the tenant returns 400, and saves nothing.
- If auth-service fails or times out while scheduling, attendees are stored with no user ID and a warning is logged. No earlier answer is reused.
- **New in practice:** before this release, the client read the wrong field of the `attendee-options` response, so scheduling never stored a user ID. New attendees now get one when their email belongs to exactly one active account in the tenant.

### 7.1 Audit of existing attendee records (read-only)
**What to expect.** Most existing rows should have no user ID, because of the defect above. Foreign-tenant rows should be rare: the old shared lookup was only filled from callers' own accounts, not from the attendee list. The audit confirms this instead of assuming it.

**Handling.** The exports contain personal data. Keep them access-controlled, load them only into a throwaway analysis database, and delete both afterwards. Nothing here writes to `interview_db` or `auth_db`.

**Step 1: export, read-only.**
```sql
-- interview_db
\copy (SELECT a.tenant_id, a.interview_id, a.id, a.user_id, lower(trim(a.email)), i.status, i.scheduled_at FROM interview_attendees a JOIN interviews i ON i.id = a.interview_id) TO 'audit_attendees.csv' CSV

-- auth_db
\copy (SELECT id, tenant_id, lower(trim(email)), is_active, user_type FROM users) TO 'audit_users.csv' CSV
\copy (SELECT tenant_id, name FROM role_defs) TO 'audit_roles.csv' CSV
```

**Step 2: load into a throwaway analysis database, never into `interview_db` or `auth_db`.**
```sql
CREATE TABLE audit_attendees (tenant_id TEXT, interview_id UUID, attendee_id UUID, user_id INTEGER, email TEXT,
                              interview_status TEXT, scheduled_at TIMESTAMPTZ);
CREATE TABLE audit_users (user_id INTEGER, tenant_id TEXT, email TEXT, is_active BOOLEAN, user_type TEXT);
CREATE TABLE audit_roles (tenant_id TEXT, name TEXT);
\copy audit_attendees FROM 'audit_attendees.csv' CSV
\copy audit_users FROM 'audit_users.csv' CSV
\copy audit_roles FROM 'audit_roles.csv' CSV
```

**Step 3: classify.** Every attendee row appears exactly once: both joins are `LEFT JOIN`s, so rows with no user ID or a missing user stay in the result, and the `CASE` stops at the first match. Account counts are per tenant and mirror the code: "staff" means `user_type <> 'CANDIDATE'`, and only `is_active = TRUE` counts as active.
```sql
CREATE VIEW audit_classified AS
WITH accounts AS (
    SELECT u.tenant_id, u.email,
           count(*) FILTER (WHERE u.user_type <> 'CANDIDATE' AND u.is_active IS TRUE)  AS active_staff,
           count(*) FILTER (WHERE u.user_type <> 'CANDIDATE' AND u.is_active IS FALSE) AS inactive_staff,
           count(*) FILTER (WHERE u.user_type <> 'CANDIDATE' AND u.is_active IS NULL)  AS unknown_active_staff,
           count(*) FILTER (WHERE u.user_type = 'CANDIDATE')                           AS candidates,
           count(*) FILTER (WHERE u.user_type <> 'CANDIDATE' AND r.name IS NULL)       AS invalid_type_staff
    FROM audit_users u
    LEFT JOIN audit_roles r ON r.tenant_id = u.tenant_id AND r.name = u.user_type
    GROUP BY u.tenant_id, u.email
)
SELECT a.*, CASE
    -- Rows with a stored user ID: the account decides.
    WHEN a.user_id IS NOT NULL AND u.user_id IS NULL                 THEN '01_BOUND_NO_SUCH_USER'
    WHEN a.user_id IS NOT NULL AND u.tenant_id <> a.tenant_id        THEN '02_BOUND_FOREIGN_TENANT'
    WHEN a.user_id IS NOT NULL AND upper(u.user_type) = 'CANDIDATE'  THEN '03_BOUND_CANDIDATE_ACCOUNT'
    WHEN a.user_id IS NOT NULL AND ur.name IS NULL                   THEN '04_BOUND_UNKNOWN_USER_TYPE'
    WHEN a.user_id IS NOT NULL AND u.email <> a.email                THEN '05_BOUND_EMAIL_MISMATCH'
    WHEN a.user_id IS NOT NULL AND u.is_active IS FALSE              THEN '06_BOUND_INACTIVE'
    WHEN a.user_id IS NOT NULL AND u.is_active IS NULL               THEN '07_BOUND_ACTIVE_UNKNOWN'
    WHEN a.user_id IS NOT NULL AND s.active_staff > 1                THEN '08_BOUND_ACTIVE_DUPLICATE'
    WHEN a.user_id IS NOT NULL AND s.inactive_staff + s.unknown_active_staff > 0 THEN '09_BOUND_INACTIVE_DUPLICATE'
    WHEN a.user_id IS NOT NULL                                       THEN '10_BOUND_CONSISTENT'
    -- Rows with no user ID: only accounts in the row's own tenant count.
    WHEN s.active_staff > 1                                          THEN '11_NULL_NOT_BINDABLE_AMBIGUOUS'
    WHEN s.active_staff = 1 AND s.invalid_type_staff > 0             THEN '12_NULL_REVIEW_UNKNOWN_USER_TYPE'
    WHEN s.active_staff = 1 AND s.inactive_staff + s.unknown_active_staff > 0 THEN '13_NULL_BINDABLE_INACTIVE_DUPLICATE'
    WHEN s.active_staff = 1                                          THEN '14_NULL_BINDABLE'
    WHEN s.inactive_staff > 0                                        THEN '15_NULL_NOT_BINDABLE_INACTIVE'
    WHEN s.unknown_active_staff > 0                                  THEN '16_NULL_NOT_BINDABLE_ACTIVE_UNKNOWN'
    WHEN s.candidates > 0                                            THEN '17_NULL_NOT_BINDABLE_CANDIDATE'
    WHEN EXISTS (SELECT 1 FROM audit_users o WHERE o.email = a.email) THEN '18_NULL_NOT_BINDABLE_OTHER_TENANT'
    ELSE '19_NULL_NOT_BINDABLE_NO_ACCOUNT'
END AS category
FROM audit_attendees a
LEFT JOIN audit_users u ON u.user_id = a.user_id
LEFT JOIN audit_roles ur ON ur.tenant_id = u.tenant_id AND ur.name = u.user_type
LEFT JOIN accounts s ON s.tenant_id = a.tenant_id AND s.email = a.email;

-- Per-tenant summary, then the rows to act on, soonest interviews first.
SELECT tenant_id, category, count(*) AS attendee_rows,
       count(*) FILTER (WHERE interview_status = 'SCHEDULED') AS on_scheduled_interviews
FROM audit_classified GROUP BY tenant_id, category ORDER BY tenant_id, category;

SELECT * FROM audit_classified
WHERE category NOT IN ('10_BOUND_CONSISTENT', '14_NULL_BINDABLE')
ORDER BY category, (interview_status = 'SCHEDULED') DESC, scheduled_at;

-- Duplicate emails per tenant, whether or not an attendee row uses them yet.
SELECT u.tenant_id, u.email,
       count(*) FILTER (WHERE u.is_active IS TRUE)  AS active,
       count(*) FILTER (WHERE u.is_active IS FALSE) AS inactive,
       count(*) FILTER (WHERE u.is_active IS NULL)  AS active_unknown,
       string_agg(u.user_id || ':' || u.user_type, ', ' ORDER BY u.user_id) AS accounts
FROM audit_users u
WHERE u.user_type <> 'CANDIDATE'
GROUP BY u.tenant_id, u.email
HAVING count(*) > 1
ORDER BY u.tenant_id, u.email;
```

**Step 4: act on the result.**

| Category | Meaning | Effect today | Action |
|---|---|---|---|
| `01_BOUND_NO_SUCH_USER` | The account no longer exists | Seat can't be used | Repair |
| `02_BOUND_FOREIGN_TENANT` | ID belongs to another tenant | Real panelist refused; the ID is shown in `attendees[].userId` | Repair first |
| `03_BOUND_CANDIDATE_ACCOUNT` | ID is a candidate account, in any letter case | Seat can't be used by staff | Repair |
| `04_BOUND_UNKNOWN_USER_TYPE` | Account's `user_type` isn't a role in its tenant | Account may have no permissions | Fix the account |
| `05_BOUND_EMAIL_MISMATCH` | ID and email name different people, or the email changed | The ID decides, so check it's the right person | Review by hand |
| `06_BOUND_INACTIVE` | Account is deactivated | Panelist can't sign in | Review |
| `07_BOUND_ACTIVE_UNKNOWN` | `is_active` is null | Treated as inactive; login refuses it | Fix the account |
| `08_BOUND_ACTIVE_DUPLICATE` | Bound, but several active accounts share the email | Works; only the bound account matches | Fix the accounts |
| `09_BOUND_INACTIVE_DUPLICATE` | Bound; an inactive account shares the email | Works; becomes `08` if that account is reactivated | Note |
| `10_BOUND_CONSISTENT` | Same tenant, same email, active | Correct | None |
| `11_NULL_NOT_BINDABLE_AMBIGUOUS` | Several active staff accounts share the email | Neither can see the interview or submit | Fix the accounts |
| `12_NULL_REVIEW_UNKNOWN_USER_TYPE` | One active account, but an account with this email has an unknown `user_type` | May bind to an account with no permissions | Review |
| `13_NULL_BINDABLE_INACTIVE_DUPLICATE` | One active account; an inactive one shares the email | Visible and binds; becomes `11` if the other is reactivated before then | Note |
| `14_NULL_BINDABLE` | Exactly one active staff account | Visible, and binds on first submission if the account holds `interview.feedback` | None |
| `15_NULL_NOT_BINDABLE_INACTIVE` | Only inactive accounts | Not visible; can't bind | Review |
| `16_NULL_NOT_BINDABLE_ACTIVE_UNKNOWN` | Only accounts with null `is_active` | Not visible; can't bind | Fix the account |
| `17_NULL_NOT_BINDABLE_CANDIDATE` | Only a candidate account has this email | Not visible; can't bind | Review |
| `18_NULL_NOT_BINDABLE_OTHER_TENANT` | The email only exists in another tenant | Not visible; can't bind | Review |
| `19_NULL_NOT_BINDABLE_NO_ACCOUNT` | No account anywhere | Not visible; can't bind until one exists | Review |

**Repairs.** `user_id` can't be updated through the application, so any repair is a separately approved, reviewed data change. Start with interviews still `SCHEDULED`.

### 7.2 Execution checklist for the database owner
For the database owner's review. The people who wrote this change don't run it. Use the queries in section 7.1.

**Before starting**
- [ ] Written approval and a named owner, with the date and environment recorded.
- [ ] Use a read replica if one exists, otherwise an off-peak window.
- [ ] Connect with a dedicated **read-only** role, with `SELECT` on only `interview_attendees`, `interviews`, `users` and `role_defs`.
- [ ] Prepare a throwaway analysis database, separate from `interview_db` and `auth_db`, in an approved, access-controlled location.
- [ ] Agree where the export files go and when they're deleted. They contain emails.

**Each export session**
- [ ] Run `SELECT current_database(), current_user, pg_is_in_recovery();` and confirm you're on the intended database.
- [ ] Run `SET default_transaction_read_only = on;` and `SET statement_timeout = '5min';`.
- [ ] Run only the section 7.1 Step 1 `\copy` commands. They run from the client and write files only on your machine.

**Check the exports**
- [ ] Compare `count(*)` from each source table with the CSV line counts.
- [ ] Record the row counts and file hashes, not the contents.

**Analysis**
- [ ] Confirm `current_database()` is the throwaway database before Step 2. **Stop if it's `interview_db` or `auth_db`:** Step 2 creates tables.
- [ ] Run Steps 2 and 3, and confirm `audit_classified` has exactly as many rows as `audit_attendees`.
- [ ] Save the per-tenant summary. Limit the detail output to reviewers who need it.

**Finish**
- [ ] Hand the summary to the data owner. Repairs are a separate approved change, and nothing is fixed during the audit.
- [ ] Delete the exports and drop the analysis database, then record both.
- [ ] Sign off with who ran it, when, the row counts, and confirmation that nothing was written to either source database.

**Stop and escalate if:** the role can write, the row counts don't match, the target database is wrong, or the queries noticeably affect production load.

### 7.3 Rollback
No schema change, so the image can be reverted. That reopens the attendee identity problems this section fixes and the unbound-row visibility gap, and stops new attendees getting a user ID. Rows already bound stay bound, which the older code handles correctly. Step 3's multi-record restriction in section 5 still applies.

## 8. Follow-up Part B: panel outcomes through a durable outbox

| | |
|---|---|
| Change | Feedback no longer calls application-service with the panelist's token. The first feedback on an L1 or L2 interview closes its panel and writes one event, which a relay delivers with a service token. Users can no longer move an application into a feedback status. `l1/l2.select`, `l1/l2.reject` and both no-show actions now follow the hiring-manager rule. |
| Services | interview-service (migration **V5**, new private key), application-service (new internal endpoint, new public key, rollout flag) |
| Data | interview_db only: `interviews.panel_closed_at`, the `interview_outbox` table and its trigger, which keeps identity, payload and finished rows from changing. V5 updates only `panel_closed_at`. application_db has no migration. |
| Unchanged | The first feedback is still the trigger. Moving that to panel completion is Part C. |

### 8.1 What changes for users
- **Decision rights take effect when application-service deploys, whatever the flag says.** These decisions follow the same rule as `hm.*`: a `job.manage` holder may decide on any requisition, including their own candidate and with another hiring manager assigned. Otherwise only the assigned hiring manager may decide, and not on a candidate they recruit. Everyone also needs `interview.feedback`. Panelists, interview creators and recruiters lose these actions, so announce this first. The "Feedback to Finalise" queue will still list candidates some panelists can no longer act on, which is a frontend follow-up.
- `STATUS_SYNC_FAILED` no longer occurs. New feedback rows report `NOT_APPLICABLE`, and a row already `SYNCHRONIZED` keeps its value.
- Applications advance a few seconds after the first feedback, not during the request.

### 8.2 Keys
Generate one RSA pair per environment, in PKCS#8 and X.509 PEM. Put the private half only in `interview-service-secrets` as `interview_service_private_key.pem`, and the public half only in `application-service-secrets` as `interview_service_public_key.pem`. No key is bundled on either side.

- Without the private key, interview-service refuses to start under a production profile. Elsewhere the relay claims nothing and events wait as `PENDING`.
- Without the public key, application-service rejects Interview Service's tokens (401), and events retry. Offer Service's tokens are unaffected.

### 8.3 `INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED`
This answers one question: may a logged-in user move an application with `l1.feedback` or `l2.feedback`?

| Value | Means |
|---|---|
| `true` | Legacy behaviour: a user holding `interview.feedback` may still call them. Exists only so a pre-Part-B interview-service keeps working during rollout. |
| `false` (default in code) | Users get 403 on every route, and the actions are not offered. Only Interview Service's signed event can make the transition. |

It does not affect the service-token path, the decision rules or the work queues. Remove it in a later release.

### 8.4 Before the release (read-only)
Run against interview_db. The first query lists interviews that will stay open, and the second should return 0, since the code has always set both fields together:
```sql
-- Interviews with feedback whose only sync results never confirmed delivery.
SELECT i.tenant_id, i.id, i.application_id, i.round
FROM interviews i
WHERE EXISTS (SELECT 1 FROM interview_feedback f WHERE f.interview_id = i.id AND f.tenant_id = i.tenant_id)
  AND NOT EXISTS (SELECT 1 FROM interview_feedback f
                  WHERE f.interview_id = i.id AND f.tenant_id = i.tenant_id AND f.sync_status = 'SYNCHRONIZED');

-- Marked synchronized without the status that V5 reads. Such a row would stay open.
SELECT count(*) FROM interview_feedback
WHERE status_synchronized IS TRUE AND sync_status IS DISTINCT FROM 'SYNCHRONIZED';
```
An interview in the first list gets its event on the next feedback submission or edit, or through the retry endpoint. The receiver answers safely if the application has already moved on.

### 8.5 Rollout
| Step | Action | Flag | Interview image | Verify |
|---|---|---|---|---|
| 0 | Before release | n/a | Old | Section 8.4; baseline. Record the running image: `kubectl -n talent-hiring get deployment interview-service -o jsonpath='{.spec.template.spec.containers[0].image}'` |
| 1 | Place the keys | n/a | Old | Each secret holds only its own half |
| 2 | Deploy application-service | `true` | Old | Feedback still advances the application. Offer outcomes still work. `POST /internal/v1/applications/{id}/interview-panel-outcome` without a token gets 401. A panelist's `l1.select` gets 403. |
| 3 | Deploy interview-service (V5, `Recreate`, relay on) | `true` | New | A test event reaches `DELIVERED` through `GET /api/v1/interviews/{id}/panel-outcome`, with one history row |
| 4 | Set the flag to `false` and restart application-service | `false` | New | A user's `l1.feedback` gets 403, and the relay still advances applications |
| 5 | Later release | Removed | New | Tests pass |

At step 3 a user could still move an application directly before the event arrives. The event then comes back as already satisfied, so nothing advances twice. Such a row ends `ALREADY_SATISFIED`, not `DELIVERED`.

### 8.6 Rollback
| From | Do this, in order | If you skip it |
|---|---|---|
| Step 4 | Set the flag to `true` and restart application-service | Nothing else changes |
| Step 3 | Set the flag to `true`, stop the relay only after `PENDING` reaches 0 (section 8.7), then revert interview-service. Keep V5: the old image ignores it. | With the flag `false`, the old image's calls get 403, so feedback saves but returns 503 and the application does not advance |
| Step 2 | Set `INTERVIEW_OUTBOX_RELAY_ENABLED=false` first, then revert application-service. This reopens the decision gap. | Events get 404 and go `FAILED`. They can be requeued afterwards. |

Migrations are forward-only. After any rollback, requeue `FAILED` rows through the retry endpoint. Section 5's multi-record restriction still applies.

### 8.7 Operating the outbox (read-only checks)
```sql
SELECT status, count(*), min(next_attempt_at) FROM interview_outbox GROUP BY status;

-- PENDING rows: in flight (claimed, lease running) or backing off.
SELECT id, interview_id, attempts, abandoned_claims, next_attempt_at, claimed_at IS NOT NULL AS claimed, last_error
FROM interview_outbox WHERE status = 'PENDING' ORDER BY next_attempt_at;

-- Oldest waiting event: how far behind delivery is.
SELECT now() - min(created_at) AS oldest_pending_age FROM interview_outbox WHERE status = 'PENDING';

-- Suspects: their last claim ended with no recorded result. Delivered one at a time.
SELECT id, interview_id, application_id, abandoned_claims, claimed_at, next_attempt_at
FROM interview_outbox WHERE abandoned_claims > 0 AND status = 'PENDING' ORDER BY abandoned_claims DESC;

-- Stopped because they kept taking workers down. Look for the cause in the logs before retrying.
SELECT id, tenant_id, interview_id, application_id, abandoned_claims, last_error
FROM interview_outbox WHERE status = 'FAILED' AND abandoned_claims > 0 ORDER BY created_at;

-- Applied by another route, not this event. A row with delivered_at as well got a late confirmation.
SELECT id, interview_id, application_id, satisfied_at, delivered_at
FROM interview_outbox WHERE satisfied_at IS NOT NULL ORDER BY satisfied_at DESC;

-- Needs a person.
SELECT id, tenant_id, interview_id, application_id, attempts, last_error
FROM interview_outbox WHERE status = 'FAILED' ORDER BY created_at;
```

| Situation | What happens | What to do |
|---|---|---|
| Relay crashes after claiming | The row becomes due again at `next_attempt_at`, two minutes later by default. The crash does not count as an attempt, but `abandoned_claims` goes up and a warning is logged on reclaim. The row is then delivered alone, so it cannot affect others. Any recorded result resets the count. | Nothing, unless it repeats |
| An event keeps killing its worker | After 5 claims in a row with no result (`INTERVIEW_OUTBOX_RELAY_MAX_ABANDONED_CLAIMS`), about 10 minutes by default, it goes `FAILED` and is not sent again. Nothing is lost. | Fix the cause, then retry |
| An unexpected error during one delivery | That event is rescheduled as a normal retry, and the rest of the batch continues. | Check the log if it repeats |
| A worker overruns its lease | A later claim wins. The earlier worker can mark `DELIVERED` only if application-service confirmed this exact event ID on this application; any other result from it is ignored. If that confirmation reaches an `ALREADY_SATISFIED` row, the row becomes `DELIVERED`, keeps its `satisfied_at`, and a warning is logged. | Nothing |
| `ALREADY_SATISFIED` row | The application reached this step another way, such as a user move during rollout or another interview's event. Final, and never sent again. | Nothing |
| Application-service down, or a key problem | Retries on schedule for about a day, then `FAILED`. | Fix the cause, then retry |
| `FAILED` row | Nothing is lost, and the payload is unchanged. | `POST /api/v1/interviews/{id}/panel-outcome/retry` |
| Application on hold | 409 `APPLICATION_NOT_IN_INTERVIEW_STAGE` retries on schedule, then `FAILED`. | Resume the application, then retry |
| `l2.feedback` from a reschedule status | Refused today and still refused, so it retries and then goes `FAILED`. | Reschedule back to L2, then retry. Changing this is a workflow decision. |

`POST .../retry` answers 409 with a code when there is nothing to do: `ALREADY_PENDING`, `ALREADY_DELIVERED`, `ALREADY_SATISFIED`, `ALREADY_ADVANCED` (closed by the V5 backfill, no event needed), `NOT_APPLICABLE` (the round has no pipeline action) or `NO_FEEDBACK`.

Each retry request is logged with the user who asked and the result. Do not edit `interview_outbox` by hand. A trigger refuses any change to an event's identity or payload, or to a finished row's status, and a retry must send what was first stored.

### 8.8 End-to-end check (disposable only)
`local-dev/e2e/run-panel-outcome-e2e.sh` runs the real relay against a real application-service: it builds the jar, starts throwaway Postgres containers and a local process on a loopback port, runs every scenario and removes them. It never connects to a shared database. Skipped in the normal test run.
