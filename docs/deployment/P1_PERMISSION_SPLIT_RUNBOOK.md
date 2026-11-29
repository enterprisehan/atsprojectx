# P1 Step 1 — Permission Split: Release Runbook

| | |
|---|---|
| Change | `candidate.move` moves from the **Candidates** module to a new **pipeline_moves** group; `interview.feedback` moves from **Calendar** to a new **interview_feedback** group. The built-in Interview Panelist loses scheduling and hold / drop / duplicate; the built-in Recruiter loses hiring-manager decisions. |
| Services | auth-service (migration **V10**; Kubernetes strategy **Recreate**), frontend (sidebar and interview actions) |
| Data | `role_defs.modules` in auth_db, every tenant. Changed rows are backed up to `role_defs_v10_backup`. |
| Approved decisions | Q4: custom roles keep their effective permissions. Auth-service deploys with `Recreate`. Old access tokens are handled by the 5-minute access-token procedure (§2); no cross-service token cut-off. |
| Namespace / deployment | `talent-hiring` / `deployment/auth-service` (port 8081) |

> **STATUS: PLAN ONLY. NOT PRODUCTION READY.** Nothing here has been performed on Kubernetes or in a shared or production environment. §7 lists what was tested and what was not.
>
> **WARNING: the previous auth-service image and migrated role data must never serve together, and neither must the new image and restored role data.** Both pairings give users the wrong permissions, and the first shows no startup error. See §7 before any rollback or reversal.

## 1. What changes for users
| Role | Before | After |
|---|---|---|
| Built-in **Interview Panelist** | view candidates, give feedback, **schedule interviews**, **hold / drop / duplicate / resume** | view candidates, give feedback. The Calendar entry disappears; **My Interviews** stays (without Reschedule or Cancel). |
| Built-in **Recruiter** | …, **hiring-manager decisions** | everything else unchanged; no `candidate.hm_review` |
| Built-in **Hiring Manager** | unchanged | unchanged (gains the two groups that keep its permissions) |
| Admin roles (System Admin, Management, HR Manager) | every permission | unchanged |
| **Custom roles** | — | same effective permissions; V10 adds `pipeline_moves` / `interview_feedback` wherever they had Candidates / Calendar |
| Custom roles **created after V10** | — | an administrator must tick **Pipeline Moves** / **Interview Feedback** explicitly; Candidates and Calendar no longer imply them |

Any other module an administrator added to a built-in role is kept. Built-in rows that V5 left under their legacy names (`interviewer`, `recruiter`) are changed in the same way as `INTERVIEW_PANELIST` and `RECRUITER`.

## 2. Old access tokens: the 5-minute procedure
**Why.** Downstream services trust the permissions inside each access token until it expires. Access tokens normally live **60 minutes**. A refresh always re-reads the role, so a token issued before V10 keeps old grants only for its remaining lifetime.

Verified in code and tests:
- the lifetime comes from `AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES` (`auth.jwt.access-token-expiration-minutes`, default 60) and applies to login and refresh tokens alike;
- a refresh issues a token with the role's current permissions while the session stays signed in. See `TokenLifetimeAndPermissionRefreshTest`.

| Step | When | Action | Verify |
|---|---|---|---|
| T1 | **≥ 60 minutes before the release** | `kubectl -n talent-hiring set env deployment/auth-service AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES=5`. This restarts auth-service (a short sign-in outage, §3). | §2.1 on **every** auth-service pod |
| T2 | wait ≥ 60 minutes | Every 60-minute token issued before T1 has now expired. Users stay signed in through refresh. | — |
| T3 | release | §4 (V10 + new auth-service code + frontend). The new image keeps the 5-minute setting (it is on the Deployment, not in the image). | §2.1 again, then §5 |
| T4 | release + ≥ 5 minutes | Every 5-minute token issued before the release has now expired. Check that a refreshed token carries the **new** permissions (§2.2). | §2.2 |
| T5 | after T4 passes | `kubectl -n talent-hiring set env deployment/auth-service AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES-` restores the 60-minute default. This is another short restart. | §2.1 shows 60 minutes |

Exposure: from the cut-over, no token carrying the old grants lives longer than **5 minutes**.

If T2 cannot be waited out, the exposure is the remaining lifetime of tokens issued just before the release: at most 60 minutes, limited to schedule / hold / drop / duplicate for panelists and HM decisions for recruiters. Every such action is still recorded in the application status history.

### 2.1 Verify the lifetime on every instance
1. Configured value:
   ```
   kubectl -n talent-hiring get deployment auth-service \
     -o jsonpath='{.spec.template.spec.containers[0].env[?(@.name=="AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES")].value}'
   ```
   Prints `5` during the procedure, nothing after T5.
2. Every running pod uses the new template:
   ```
   kubectl -n talent-hiring get pods -l app.kubernetes.io/name=auth-service \
     -o custom-columns=POD:.metadata.name,PHASE:.status.phase,READY:.status.containerStatuses[0].ready,START:.status.startTime
   kubectl -n talent-hiring rollout status deployment/auth-service
   ```
   Exactly the expected number of pods, all `Running` and ready, all started after the change.
3. Effective value: sign in as any test user. Decode the `auth_access` cookie's payload (base64url, the middle segment) and check that `exp − iat` = **300** (5 minutes) or **3600** (60 minutes). Repeat the sign-in a few times so each replica is hit if there is more than one.

### 2.2 Verify a refreshed token carries current permissions
As a built-in Interview Panelist test user who signed in **before** the release:
1. Call `POST /api/v1/auth/refresh` with the refresh cookie, or simply use the app after T4.
2. Decode the new `auth_access` cookie. Its `permissions` claim contains `interview.feedback` and `candidate.view`, and **not** `interview.schedule` or `candidate.move`.
3. Repeat as a built-in Recruiter: no `candidate.hm_review`.

## 3. Recreate strategy: expected outage, health and recovery
`k8s/base/auth-service/deployment.yaml` uses `strategy: type: Recreate`. Kubernetes stops **every** old pod before starting a new one. Without this, a pre-V10 pod serving next to a migrated database would compute the wrong permissions: it ignores the new groups, so a panelist would lose feedback and keep hold / drop.

**Expected outage**, on every auth-service restart (T1, T3, T5 and any future deploy):
- **Length:** from old-pod termination (up to `terminationGracePeriodSeconds: 45`, graceful shutdown 30s) until the new pod is **Ready**. The startup probe allows up to 2 minutes, and a normal start takes tens of seconds; V10 itself is a small data update.
- **During it:** sign-in, sign-out, token refresh, `/users/me`, user and role administration, and candidate activation all fail (the gateway answers with its JSON 502 or 504 upstream error).
- **Not affected:** requests carrying an access token that is still valid keep working in every other service, because tokens are verified locally.
- **Sessions:** when an access token expires during the outage, the next request gets a 401, the refresh fails, and the frontend sends the user to the sign-in page. Sign-in also fails until auth-service is back. With the 5-minute setting, every active user reaches this point within 5 minutes.
- **Scheduling:** announce it, and schedule outside peak hours.

**Health checks:** `/actuator/health` (startup), `/actuator/health/readiness`, `/actuator/health/liveness` on port 8081. A pod receives traffic only once readiness passes.

**Verify the old pod is gone** before calling the release done:
```
kubectl -n talent-hiring get pods -l app.kubernetes.io/name=auth-service -o wide
kubectl -n talent-hiring get replicasets -l app.kubernetes.io/name=auth-service
```
- Only pods of the newest ReplicaSet exist; older ReplicaSets show `DESIRED 0 / CURRENT 0`.
- No pod is `Terminating`.
- The running pod's image is the new tag:
  ```
  kubectl -n talent-hiring get pods -l app.kubernetes.io/name=auth-service \
    -o jsonpath='{.items[*].spec.containers[0].image}'
  ```
- The V10 log line appears in the new pod's startup log: `kubectl -n talent-hiring logs deployment/auth-service | grep -i "V10\|Migrating schema"`.

**Recovery: the new pod does not become Ready**

Rollback needs the image, image ID and replica count recorded in §4 step 2. **[NOT TESTED ON KUBERNETES: the scale, wait, `set image` and rollout commands in this recovery path and §7.]**
1. Find the reason: `kubectl -n talent-hiring describe pod <pod>` (probe failures, image pull, crash loop) and `kubectl -n talent-hiring logs <pod> --previous`.
2. **Stop auth-service, then check whether V10 ran (§7.1).** A restarting pod can apply V10 at any moment, so a check made while it is restarting can be out of date by the time you act on it.
3. Act on the result:

   | V10 state | Cause | Action |
   |---|---|---|
   | Did not run | V10 refused (log: "not a JSON array") | Nothing was changed. Fix the listed rows (§6) and scale back up on the new image, or roll back (§7.2). |
   | Did not run | Anything else | Fix the cause and scale back up on the new image, or roll back (§7.2). |
   | **Ran** | Anything (for example configuration) | **Preferred:** fix the cause and scale back up on the new image, which is the correct code for the migrated data. If it cannot be fixed, reverse V10 (§7.3). **Never** start the previous image on its own. |
   | Unclear | §7.1 results disagree | Stay scaled to zero and escalate. |
4. A pod stuck in `Terminating` past the grace period: `kubectl -n talent-hiring delete pod <pod> --grace-period=0 --force`, only after confirming it no longer serves traffic.

## 4. Release procedure (T3)
1. **Preview (read-only, auth_db).** Lists exactly the roles V10 will change:
   ```sql
   SELECT tenant_id, name, is_builtin, modules
   FROM role_defs
   WHERE NOT is_admin
     AND (modules::jsonb @> '["candidates"]' OR modules::jsonb @> '["calendar"]'
          OR (is_builtin AND name IN ('RECRUITER', 'recruiter') AND modules::jsonb @> '["hm_review"]'))
   ORDER BY tenant_id, name;
   ```
   If this query fails, a `modules` value is not valid JSON. V10 would refuse to run for the same reason (§6).
2. **Record the rollback target.** Do this before T3, and do not deploy without it. Keep the output in the change record:
   ```
   kubectl -n talent-hiring get deployment auth-service \
     -o jsonpath='{.spec.template.spec.containers[0].image}{"\n"}{.spec.replicas}{"\n"}'
   kubectl -n talent-hiring get pods -l app.kubernetes.io/name=auth-service \
     -o jsonpath='{range .items[*]}{.status.containerStatuses[0].imageID}{"\n"}{end}'
   ```
   This gives the exact image, the replica count, and the image ID that proves which build the tag pointed to. T1 does not change the image or the count, so a record made at pre-flight stays valid if these commands still print the same values. §7's permission results apply to `f69fb59`. If the recorded image is a different build, compare its `Modules` and migrations before relying on them.
3. **Deploy auth-service** (new image; the manifest's `Recreate` replaces it in one step). V10 runs when the new pod starts. Check §3: old pod gone, new pod Ready.
4. **Deploy the frontend.** Panelists need it for My Interviews and the hidden Reschedule / Cancel buttons.
5. **Verify** (§5), then continue with T4 and T5 (§2).

## 5. Verification
- `SELECT version, success FROM flyway_schema_history WHERE version = '10'` → `10 | t`.
- `SELECT count(*) FROM role_defs_v10_backup` equals the preview row count.
- Built-in Interview Panelist: `GET /api/v1/users/me` and the token show `interview.feedback` and `candidate.view`, and no `interview.schedule` or `candidate.move`. The sidebar shows My Interviews, without Calendar, and no Reschedule / Cancel.
- Built-in Recruiter: no `candidate.hm_review`; `candidate.move`, `interview.schedule` and `interview.feedback` still present.
- A custom role's permissions are identical to before (compare with the preview).

## 6. If V10 refuses to run
V10 checks every `modules` value first and aborts, changing nothing, if one is not a JSON array. Fix the listed rows through the Roles & Permissions page, or with a reviewed, ticketed `UPDATE` setting a valid array, then restart auth-service.

## 7. Rollback and reversal
There are two different procedures. Which one applies depends only on whether V10 ran:
- **V10 did not run (§7.2):** an image rollback. No role data changed.
- **V10 ran (§7.3):** a reversal. The image and the role data must change together, during one continuous auth-service outage.

> **WARNING: do not start the previous image while role data is migrated, and do not start the new image on restored role data.** Stopping every pod comes first in both procedures.

**Why the image and data must change together.** The image and the role data each define what a module grants, and only two pairings are correct. Under the previous image on migrated data, the only sign of a problem is a Flyway warning that the schema is newer than its latest migration.

| Role | Previous image + pre-V10 data (correct) | New image + migrated data (correct) | **Previous image + migrated data (never)** | **New image + restored data (never; UNVERIFIED, see below)** |
|---|---|---|---|---|
| Built-in Interview Panelist | view, move, schedule, feedback | view, feedback | view, **move**; no feedback | view, schedule; no feedback |
| Built-in Recruiter | view, move, schedule, feedback, HM | view, move, schedule, feedback | view, move, schedule, feedback | view, schedule, HM; no move, no feedback |
| Built-in Hiring Manager | view, move, schedule, feedback, HM | same | same | view, schedule, HM; no move, no feedback |
| Custom role with Candidates and Calendar | view, move, schedule, feedback | same | same | view, schedule; no move, no feedback |

View, move, schedule, feedback and HM are `candidate.view`, `candidate.move`, `interview.schedule`, `interview.feedback` and `candidate.hm_review`. The panelist's `candidate.move` under the previous image on migrated data is a live grant: it allows hold, drop and duplicate, while feedback returns 403.

Auth-service must therefore be fully stopped while the data changes. Scaling to zero also clears the role cache: each pod caches roles in memory, so a pod left running keeps issuing tokens from the old values after the restore commits.

**What has and has not been tested.** None of this shows production readiness.

| Item | Status |
|---|---|
| Previous image (`f69fb59`) boots on V10-migrated data and after the §7.3 restore; real panelist and recruiter tokens from each state; refused restore while it is connected | Tested on a disposable PostgreSQL 16.15, the version pinned in `k8s/base/postgres/statefulset.yaml` |
| Stale role cache under a running pod | Tested once, on a disposable PostgreSQL 17 with an earlier form of the restore SQL |
| §7.3 plan, every refusal, restore, verification, seal, changes report and second-run failure, extracted from this runbook | Tested on a disposable PostgreSQL 16.15, connected as a non-superuser database owner, with generated roles. Not tested on real tenant data |
| Roles created, edited and deleted through the real previous image after the seal | Tested on the same disposable database |
| Refused V10 leaves no history row and no backup table; Flyway does not re-run V10 after a reversal | Tested with Flyway on a disposable PostgreSQL |
| **`kubectl` record, scale, wait, `set image` and rollout steps; the `rollout undo` revision behaviour in §7.1** | **NOT TESTED on any Kubernetes cluster** |
| **New image on restored data** | **UNVERIFIED: that column comes from the `Modules` class and Flyway alone. The image has never been booted on restored data, so do not assume how it starts or behaves** |
| Whether an `approved_by` or `ticket` value reflects a real approval | **Cannot be checked by SQL.** It depends on the ticket review in §7.3 |
| Whether the evidence tables were deliberately altered | **Not proven by the fingerprint**, which is a procedural integrity check and not tamper-proof (§7.4) |
| Compose, shared or production environments; frontend behaviour during a reversal | Not tested. Frontend statements come from reading the code |

### 7.1 Stop, then check which case applies
1. Find the image, image ID and replica count recorded in §4 step 2. If they are missing, stop and get them from the change record; do not guess. Roll back with this exact image using `set image`, not `rollout undo`. T1, T3 and T5 each create a revision, so after T5 the previous revision is the **new** image with the 5-minute setting.
2. Stop every pod **[NOT TESTED ON KUBERNETES]**. The auth outage (§3) starts here:
   ```
   kubectl -n talent-hiring scale deployment/auth-service --replicas=0
   kubectl -n talent-hiring wait --for=delete pod -l app.kubernetes.io/name=auth-service --timeout=120s
   kubectl -n talent-hiring get pods -l app.kubernetes.io/name=auth-service
   ```
   The last command must list no pods. Force-delete a stuck pod only as in §3.
3. Check V10 (auth_db):
   ```sql
   SELECT version, success FROM flyway_schema_history WHERE version = '10';
   SELECT to_regclass('role_defs_v10_backup') AS backup, to_regclass('role_defs_v10_reversal_snapshot') AS reversal;
   ```

| History row | Backup table | Reversal snapshot | Meaning | Next |
|---|---|---|---|---|
| none | `NULL` | `NULL` | V10 did not run, or it refused and left nothing behind | Image rollback, §7.2 |
| `10 \| t` | present | `NULL` | V10 ran, and role data is still migrated | §3 (fix forward), otherwise data reversal, §7.3 |
| `10 \| t` | present | present | **The reversal has already committed. Never run it again** | §7.3 step 3, then step 4 if it is not sealed |
| anything else | any | any | Unexpected state | Stay scaled to zero and escalate |

### 7.2 V10 did not run: roll back the image
1. With every pod stopped (§7.1), set the recorded image and scale up **[NOT TESTED ON KUBERNETES]**:
   ```
   kubectl -n talent-hiring set image deployment/auth-service auth-service=<recorded image>
   kubectl -n talent-hiring get deployment auth-service -o jsonpath='{.spec.template.spec.containers[0].image}{"\n"}'
   kubectl -n talent-hiring scale deployment/auth-service --replicas=<recorded count>
   kubectl -n talent-hiring rollout status deployment/auth-service
   ```
   The second command must print the recorded image. If it does not, do not scale up.
2. Check that the running pod uses the recorded image and image ID (§4 step 2).

**Permission effects:** none. Roles were never migrated and the previous image reads them correctly. Tokens already issued are unaffected, and the V10 preview (§4) still applies to the next attempt.

**Outage:** from the scale-down until the pod is Ready. The frontend should not have been deployed yet (§4). If it was, it still works with these permissions.

### 7.3 V10 ran: reverse it **[PENDING APPROVAL]**
This restores the access P1 removed: panelists can again schedule, hold, drop and mark duplicate, and recruiters can again make hiring-manager decisions. Fixing forward (§3) avoids it.

> **The reversal is a one-time transaction.** Once it commits, it must never be run again. Do not drop, rename, empty or overwrite any `role_defs_v10_reversal_*` object to make a second attempt work. See "If the transaction was refused, or committed and then failed verification" below.

**Who approves what**

| Decision | Accountable | Evidence required |
|---|---|---|
| Whether to reverse V10 at all | **Release owner** | A ticket holding the Release owner's approval, before step 1. Its reference goes on the seal in step 4 |
| Each `KEEP` or `SET` on a custom role or an edited role | **The affected role owner** reviews and approves it. If they are unavailable, their named deputy may do so | A ticket holding that approval, before step 2. Its reference goes on the decision row |

Each affected role owner has a deputy named at Stage 0, with their approval authority documented in advance. Only that deputy may approve in the role owner's place. The Release owner cannot approve a role decision in place of either. If neither approval can be obtained, the reversal does not proceed: keep auth-service stopped and escalate, or fix forward (§3).

**`approved_by` is not proof of approval.** `ticket` and `approved_by` are text typed by whoever runs the SQL. The SQL checks only that they are not blank and not a placeholder. **It cannot authenticate the approver, and it does not read the ticket.** The approval itself is the ticket, which must contain, for each decision:
- the approval itself, given by the named role owner or their documented deputy;
- the approver's name and, for a deputy, a reference to the documented authority;
- the role ID (`role_def_id`), tenant and role name;
- the reviewed `modules` value, exactly as the review query reported it;
- the approved choice, `KEEP` or `SET`, and for `SET` the exact array.

Before step 2, the database owner checks every decision row against its ticket. A row without a matching ticket has no approval, whatever its `approved_by` says.

**Restoration policy.** A role is changed automatically only if its previous value can be established safely: it still holds exactly what the release wrote, and the values involved are well formed. Everything else needs a decision. The plan below gives **every** row in `role_defs` exactly one action, so no role can be left out:

| Action | Role row | What the restore does |
|---|---|---|
| `RESTORE_BACKUP` | Backed up, with well-formed current and backup values, and the same modules V10 would have written, in any order (includes legacy built-ins and custom roles) | Restores `modules_before` |
| `RESTORE_SEED` | Built-in, no backup, and exactly the new default seed, in any order (a tenant first used after the release) | Sets the matching pre-V10 seed |
| `NO_CHANGE_ADMIN` | Well-formed admin role with no backup | Nothing: admin roles get every permission whatever their modules |
| `NO_CHANGE_UNRELATED` | Well-formed, no backup, and holds none of `candidates`, `calendar`, `pipeline_moves`, `interview_feedback`. An edit limited to other modules lands here, because it means the same under both images | Nothing |
| `DECISION_MALFORMED_CURRENT` | The current `modules` is not a JSON array of unique, known module names: invalid JSON, not an array, a non-string member, a duplicate or an unknown name | **Refuses to run without a decision** |
| `DECISION_MALFORMED_BACKUP` | The backup value has any of those problems, or already holds a new group, so the previous value cannot be trusted | **Refuses to run without a decision** |
| `DECISION_EDITED_AFTER_V10` | Backed up, but its modules changed, it became an admin role, or its name or tenant differs from the backup | **Refuses to run without a decision** |
| `DECISION_NO_BACKUP` | No backup and holds a relevant module: custom roles created after V10, pre-existing roles edited after V10, legacy built-in names, built-ins no longer matching the seed, and roles that were admin at V10 and are not now | **Refuses to run without a decision** |

**How modules are compared.** Equality never uses JSONB containment, because `["candidates","candidates"]` and `["candidates"]` contain each other. `pg_temp.v10_sorted_modules` accepts only an array of unique, known strings and returns it sorted, or returns NULL. Two values match only if both are accepted and the sorted arrays are equal, so order does not matter and a duplicate never matches. The remaining `@>` in the plan only asks whether one module is present.

Each decision is one of two choices:
- **`KEEP`:** leave the row exactly as it is, and accept the effect below.
- **`SET`:** write a specific reviewed array to the row. To undo an edit, copy `modules_before` from the review query if it is well formed.

No decision does not mean `KEEP`. The transaction also refuses a decision if:
- `reviewed_modules` is not exactly the row's current text, so a role that changed after review needs a new decision;
- the row does not need a decision, or does not exist;
- a `SET` value is not a JSON array of unique strings, all from the previous image's 14 modules (`Modules.ALL_MODULE_KEYS` at `f69fb59`). `pipeline_moves` and `interview_feedback` are rejected, because the previous image ignores them and they would grant nothing;
- `ticket` or `approved_by` is blank or still a `<placeholder>`.

It also refuses if V10 is not recorded as successful, or if a JDBC session is connected to the database. The session check is a backstop for the pod check in §7.1, not a replacement: it relies on `application_name`, which PostgreSQL hides from a user without rights to see other users' sessions. Connect as `auth_user` or the database owner.

The previous image cannot express the split, so check each decision against this table:

| Row holds | Under the previous image | To avoid that |
|---|---|---|
| `candidates` without `pipeline_moves` | also gains `candidate.move` | remove `candidates` (also loses view) |
| `calendar` without `interview_feedback` | also gains `interview.feedback` | remove `calendar` (also loses scheduling) |
| `pipeline_moves` without `candidates` | loses `candidate.move` | add `candidates` (also grants view) |
| `interview_feedback` without `calendar` | loses `interview.feedback` | add `calendar` (also grants scheduling) |
| A value that is not an array of strings | no permissions at all | `SET` a valid array |

The module list and seeds below match `f69fb59` and this release. If the image recorded in §4 step 2 is a different build, compare them with its `Modules` and `DefaultRoles` first. The SQL needs PostgreSQL 16 or later, for `pg_input_is_valid`; `k8s/base/postgres/statefulset.yaml` pins 16.15.

**Plan and review.** Use `psql -v ON_ERROR_STOP=1`. This block creates a session-only function and views, and changes no data. Run it before the outage to prepare decisions if auth-service is running, and again immediately before step 2 in the **same session** as the transaction:
```sql
CREATE OR REPLACE FUNCTION pg_temp.v10_sorted_modules(raw TEXT, allow_new_groups BOOLEAN) RETURNS JSONB
LANGUAGE plpgsql STABLE AS $fn$
DECLARE
    parsed JSONB;
    known TEXT[] := ARRAY['dashboard', 'requirements', 'candidates', 'add_candidate', 'rate_cards',
                          'profile_analysis', 'analytics', 'calendar', 'users', 'audit',
                          'candidate_portal', 'screening', 'hm_review', 'jd_approval'];
BEGIN
    IF raw IS NULL OR NOT pg_input_is_valid(raw, 'jsonb') THEN
        RETURN NULL;
    END IF;
    parsed := raw::jsonb;
    IF jsonb_typeof(parsed) <> 'array' THEN
        RETURN NULL;
    END IF;
    IF allow_new_groups THEN
        known := known || ARRAY['pipeline_moves', 'interview_feedback'];
    END IF;
    IF EXISTS (SELECT 1 FROM jsonb_array_elements(parsed) el
               WHERE jsonb_typeof(el) <> 'string' OR NOT (el #>> '{}' = ANY (known))) THEN
        RETURN NULL;
    END IF;
    IF (SELECT count(*) <> count(DISTINCT el) FROM jsonb_array_elements(parsed) el) THEN
        RETURN NULL;
    END IF;
    RETURN (SELECT coalesce(jsonb_agg(el ORDER BY el), '[]'::jsonb) FROM jsonb_array_elements(parsed) el);
END
$fn$;

CREATE OR REPLACE TEMP VIEW v10_reversal_seeds AS
SELECT * FROM (VALUES
  ('RECRUITER',
   '["dashboard","requirements","candidates","add_candidate","rate_cards","profile_analysis","analytics","calendar","candidate_portal","screening","pipeline_moves","interview_feedback"]',
   '["dashboard","requirements","candidates","add_candidate","rate_cards","profile_analysis","analytics","calendar","candidate_portal","screening","hm_review"]'),
  ('HIRING_MANAGER',
   '["dashboard","requirements","candidates","profile_analysis","analytics","calendar","candidate_portal","hm_review","jd_approval","pipeline_moves","interview_feedback"]',
   '["dashboard","requirements","candidates","profile_analysis","analytics","calendar","candidate_portal","hm_review","jd_approval"]'),
  ('INTERVIEW_PANELIST',
   '["dashboard","candidates","interview_feedback","candidate_portal"]',
   '["dashboard","candidates","calendar","candidate_portal"]')
) AS s(name, new_modules, old_modules);

CREATE OR REPLACE TEMP VIEW v10_reversal_plan AS
SELECT r.id AS role_def_id, r.tenant_id, r.name, r.is_admin, r.is_builtin, r.is_active, r.modules,
       b.modules_before, s.old_modules AS seed_modules,
       CASE
         WHEN c.now_sorted IS NULL THEN 'DECISION_MALFORMED_CURRENT'
         WHEN b.role_def_id IS NOT NULL AND c.before_sorted IS NULL THEN 'DECISION_MALFORMED_BACKUP'
         WHEN b.role_def_id IS NOT NULL AND (r.is_admin OR b.tenant_id <> r.tenant_id OR b.name <> r.name)
           THEN 'DECISION_EDITED_AFTER_V10'
         WHEN b.role_def_id IS NOT NULL AND c.now_sorted = a.after_sorted THEN 'RESTORE_BACKUP'
         WHEN b.role_def_id IS NOT NULL THEN 'DECISION_EDITED_AFTER_V10'
         WHEN r.is_admin THEN 'NO_CHANGE_ADMIN'
         WHEN c.now_sorted = c.seed_sorted THEN 'RESTORE_SEED'
         WHEN c.now_sorted ?| ARRAY['candidates', 'calendar', 'pipeline_moves', 'interview_feedback']
           THEN 'DECISION_NO_BACKUP'
         ELSE 'NO_CHANGE_UNRELATED'
       END AS action
FROM role_defs r
LEFT JOIN role_defs_v10_backup b ON b.role_def_id = r.id
LEFT JOIN v10_reversal_seeds s ON r.is_builtin AND s.name = r.name
CROSS JOIN LATERAL (
  SELECT pg_temp.v10_sorted_modules(r.modules, TRUE) AS now_sorted,
         pg_temp.v10_sorted_modules(b.modules_before, FALSE) AS before_sorted,
         pg_temp.v10_sorted_modules(s.new_modules, TRUE) AS seed_sorted
) c
CROSS JOIN LATERAL (
  SELECT c.before_sorted
    || CASE WHEN c.before_sorted @> '["candidates"]' THEN '["pipeline_moves"]'::jsonb ELSE '[]'::jsonb END
    || CASE WHEN c.before_sorted @> '["calendar"]' THEN '["interview_feedback"]'::jsonb ELSE '[]'::jsonb END AS grown
) g
CROSS JOIN LATERAL (
  SELECT pg_temp.v10_sorted_modules((CASE
    WHEN r.is_builtin AND r.name IN ('INTERVIEW_PANELIST', 'interviewer') THEN g.grown - 'calendar' - 'pipeline_moves'
    WHEN r.is_builtin AND r.name IN ('RECRUITER', 'recruiter') THEN g.grown - 'hm_review'
    ELSE g.grown END)::text, TRUE) AS after_sorted
) a;

SELECT action, count(*) FROM v10_reversal_plan GROUP BY action ORDER BY action;

SELECT role_def_id, tenant_id, name, is_builtin, action, modules, modules_before
FROM v10_reversal_plan
WHERE action LIKE 'DECISION%'
ORDER BY tenant_id, name;
```
A custom role deleted after V10 stays deleted, because its backup row is removed with it.

**Sequence**
1. **Confirm the Release owner's approval is in its ticket, and that it names the reconciler and the reconciliation period, and that the freeze is announced (§7.4). Stop every pod and confirm V10 ran and the reversal has not already committed (§7.1).** Run the plan block again. Any role changed since the review needs a new approved decision. Check every decision against its ticket.
2. **Run the one-time restore transaction** (auth_db), in the same session as the plan block. Add one row for each row the review query lists:
   ```sql
   BEGIN;
   -- Nothing else can change roles until this transaction ends.
   LOCK TABLE role_defs, role_defs_v10_backup IN SHARE ROW EXCLUSIVE MODE;

   CREATE TABLE role_defs_v10_reversal_decisions (
     role_def_id BIGINT PRIMARY KEY,
     reviewed_modules TEXT NOT NULL,
     decision VARCHAR(10) NOT NULL CHECK (decision IN ('KEEP', 'SET')),
     new_modules TEXT,
     ticket VARCHAR(100) NOT NULL CHECK (btrim(ticket) <> '' AND ticket NOT LIKE '<%>'),
     approved_by VARCHAR(100) NOT NULL CHECK (btrim(approved_by) <> '' AND approved_by NOT LIKE '<%>'),
     CHECK ((decision = 'SET') = (new_modules IS NOT NULL))
   );

   -- DECISIONS: one row per review-query row. reviewed_modules is the modules value
   -- exactly as reported. ticket must hold the role owner's actual approval; this SQL
   -- cannot check that. Format:
   -- INSERT INTO role_defs_v10_reversal_decisions VALUES
   --   (<role_def_id>, '<modules as reported>', 'KEEP', NULL, '<ticket>', '<role owner>'),
   --   (<role_def_id>, '<modules as reported>', 'SET', '<reviewed JSON array>', '<ticket>', '<role owner>');

   -- Every role, its action, its expected result and, once written, its actual result.
   -- Also the permanent evidence, and the marker that the reversal has committed.
   CREATE TABLE role_defs_v10_reversal_snapshot AS
   SELECT p.role_def_id, p.tenant_id, p.name, p.is_admin, p.is_builtin, p.is_active, p.modules,
          p.action, d.decision, p.modules_before AS backup_modules,
          CASE
            WHEN p.action = 'RESTORE_BACKUP' THEN p.modules_before
            WHEN p.action = 'RESTORE_SEED' THEN p.seed_modules
            WHEN d.decision = 'SET' THEN d.new_modules
            ELSE p.modules
          END AS expected_modules,
          NULL::text AS result_modules,
          CURRENT_TIMESTAMP AS snapshot_at
   FROM v10_reversal_plan p
   LEFT JOIN role_defs_v10_reversal_decisions d ON d.role_def_id = p.role_def_id;

   -- One row, written in step 4 while auth-service is still stopped.
   CREATE TABLE role_defs_v10_reversal_seal (
     sealed BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (sealed),
     ticket VARCHAR(100) NOT NULL CHECK (btrim(ticket) <> '' AND ticket NOT LIKE '<%>'),
     approved_by VARCHAR(100) NOT NULL CHECK (btrim(approved_by) <> '' AND approved_by NOT LIKE '<%>'),
     role_count INTEGER NOT NULL,
     evidence_md5 TEXT NOT NULL,
     sealed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
   );

   -- Fingerprint of the evidence, independent of the session time zone.
   CREATE VIEW role_defs_v10_reversal_fingerprint AS
   SELECT md5(coalesce((SELECT string_agg((to_jsonb(s) - 'snapshot_at')::text, E'\n' ORDER BY s.role_def_id)
                        FROM role_defs_v10_reversal_snapshot s), '')
              || coalesce((SELECT string_agg(to_jsonb(d)::text, E'\n' ORDER BY d.role_def_id)
                           FROM role_defs_v10_reversal_decisions d), '')) AS evidence_md5;

   -- Returns one row per problem with the reversal. It must return no rows.
   -- The checks on the evidence hold permanently. The checks on live role_defs apply
   -- only until the seal is written, because later role changes are legitimate.
   CREATE VIEW role_defs_v10_reversal_verify AS
   SELECT 'RESULT_NOT_AS_EXPECTED' AS problem, s.role_def_id, s.tenant_id::text AS tenant_id, s.name::text AS name
   FROM role_defs_v10_reversal_snapshot s
   WHERE s.result_modules IS DISTINCT FROM s.expected_modules
   UNION ALL
   SELECT 'UNCHANGED_ROLE_PLANNED_TO_CHANGE', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s
   WHERE (s.action LIKE 'NO_CHANGE%' OR s.decision = 'KEEP') AND s.expected_modules IS DISTINCT FROM s.modules
   UNION ALL
   SELECT 'BACKUP_NOT_RESTORED', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s
   WHERE s.action = 'RESTORE_BACKUP' AND s.result_modules IS DISTINCT FROM s.backup_modules
   UNION ALL
   SELECT 'DECISION_MISSING', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s
   LEFT JOIN role_defs_v10_reversal_decisions d ON d.role_def_id = s.role_def_id
   WHERE s.action LIKE 'DECISION%' AND d.role_def_id IS NULL
   UNION ALL
   SELECT 'DECISION_NOT_REQUIRED', d.role_def_id, NULL, NULL
   FROM role_defs_v10_reversal_decisions d
   LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = d.role_def_id
   WHERE s.role_def_id IS NULL OR s.action NOT LIKE 'DECISION%'
   UNION ALL
   SELECT 'DECISION_ON_STALE_VALUE', d.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_decisions d
   JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = d.role_def_id
   WHERE d.reviewed_modules IS DISTINCT FROM s.modules
   UNION ALL
   SELECT 'SET_NOT_APPLIED', d.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_decisions d
   JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = d.role_def_id
   WHERE d.decision = 'SET' AND s.result_modules IS DISTINCT FROM d.new_modules
   UNION ALL
   SELECT 'NEW_GROUP_WITHOUT_KEEP', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s
   WHERE NOT s.is_admin AND s.decision IS DISTINCT FROM 'KEEP'
     AND CASE WHEN pg_input_is_valid(s.result_modules, 'jsonb')
              THEN s.result_modules::jsonb ?| ARRAY['pipeline_moves', 'interview_feedback']
              ELSE FALSE END
   UNION ALL
   SELECT 'V10_NOT_RECORDED_AS_SUCCESSFUL', NULL, NULL, NULL
   WHERE (SELECT count(*) FROM flyway_schema_history WHERE version = '10' AND success) <> 1
   UNION ALL
   SELECT 'EVIDENCE_CHANGED_AFTER_SEAL', NULL, NULL, NULL
   FROM role_defs_v10_reversal_seal z, role_defs_v10_reversal_fingerprint f
   WHERE z.evidence_md5 <> f.evidence_md5
   UNION ALL
   SELECT 'SEAL_ROLE_COUNT_WRONG', NULL, NULL, NULL
   FROM role_defs_v10_reversal_seal z
   WHERE z.role_count <> (SELECT count(*) FROM role_defs_v10_reversal_snapshot)
   UNION ALL
   SELECT 'ROLE_NOT_IN_SNAPSHOT', r.id, r.tenant_id, r.name
   FROM role_defs r LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = r.id
   WHERE s.role_def_id IS NULL AND NOT EXISTS (SELECT 1 FROM role_defs_v10_reversal_seal)
   UNION ALL
   SELECT 'ROLE_MISSING', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s LEFT JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.id IS NULL AND NOT EXISTS (SELECT 1 FROM role_defs_v10_reversal_seal)
   UNION ALL
   SELECT 'MODULES_NOT_AS_EXPECTED', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.modules IS DISTINCT FROM s.expected_modules AND NOT EXISTS (SELECT 1 FROM role_defs_v10_reversal_seal)
   UNION ALL
   SELECT 'ROLE_ATTRIBUTES_CHANGED', s.role_def_id, s.tenant_id, s.name
   FROM role_defs_v10_reversal_snapshot s JOIN role_defs r ON r.id = s.role_def_id
   WHERE (r.tenant_id, r.name, r.is_admin, r.is_builtin, r.is_active)
         IS DISTINCT FROM (s.tenant_id, s.name, s.is_admin, s.is_builtin, s.is_active)
     AND NOT EXISTS (SELECT 1 FROM role_defs_v10_reversal_seal);

   -- What has changed in live role_defs since the reversal. Use it after the seal.
   CREATE VIEW role_defs_v10_reversal_changes AS
   SELECT 'CREATED_AFTER_REVERSAL' AS change, 'RECONCILE' AS review,
          r.id AS role_def_id, r.tenant_id::text AS tenant_id, r.name::text AS name, NULL::text AS modules_after_reversal, r.modules AS modules_now
   FROM role_defs r LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = r.id
   WHERE s.role_def_id IS NULL AND r.id > (SELECT max(role_def_id) FROM role_defs_v10_reversal_snapshot)
   UNION ALL
   SELECT 'ROLE_ID_NOT_FROM_SEQUENCE', 'ESCALATE', r.id, r.tenant_id, r.name, NULL, r.modules
   FROM role_defs r LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = r.id
   WHERE s.role_def_id IS NULL AND r.id <= (SELECT max(role_def_id) FROM role_defs_v10_reversal_snapshot)
   UNION ALL
   SELECT 'DELETED_AFTER_REVERSAL', 'RECONCILE', s.role_def_id, s.tenant_id, s.name, s.result_modules, NULL
   FROM role_defs_v10_reversal_snapshot s LEFT JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.id IS NULL AND NOT s.is_builtin
   UNION ALL
   SELECT 'BUILTIN_DELETED', 'ESCALATE', s.role_def_id, s.tenant_id, s.name, s.result_modules, NULL
   FROM role_defs_v10_reversal_snapshot s LEFT JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.id IS NULL AND s.is_builtin
   UNION ALL
   SELECT 'MODULES_CHANGED_AFTER_REVERSAL', 'RECONCILE', s.role_def_id, s.tenant_id, s.name, s.result_modules, r.modules
   FROM role_defs_v10_reversal_snapshot s JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.modules IS DISTINCT FROM s.result_modules
   UNION ALL
   SELECT 'ADMIN_FLAG_CHANGED', 'RECONCILE', s.role_def_id, s.tenant_id, s.name, s.result_modules, r.modules
   FROM role_defs_v10_reversal_snapshot s JOIN role_defs r ON r.id = s.role_def_id
   WHERE r.is_admin IS DISTINCT FROM s.is_admin
   UNION ALL
   SELECT 'IDENTITY_OR_ACTIVE_CHANGED', 'ESCALATE', s.role_def_id, s.tenant_id, s.name, s.result_modules, r.modules
   FROM role_defs_v10_reversal_snapshot s JOIN role_defs r ON r.id = s.role_def_id
   WHERE (r.tenant_id, r.name, r.is_builtin, r.is_active) IS DISTINCT FROM (s.tenant_id, s.name, s.is_builtin, s.is_active)
   UNION ALL
   SELECT 'NEW_GROUP_NOT_FROM_PREVIOUS_IMAGE', 'ESCALATE', r.id, r.tenant_id, r.name, s.result_modules, r.modules
   FROM role_defs r LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = r.id
   WHERE NOT r.is_admin AND s.decision IS DISTINCT FROM 'KEEP'
     AND CASE WHEN pg_input_is_valid(r.modules, 'jsonb')
              THEN r.modules::jsonb ?| ARRAY['pipeline_moves', 'interview_feedback']
              ELSE FALSE END;

   -- Refuse before any role is written.
   DO $$
   DECLARE
       v10_recorded INTEGER;
       jdbc_sessions INTEGER;
       undecided INTEGER;
       not_required INTEGER;
       stale INTEGER;
       invalid_set INTEGER;
   BEGIN
       SELECT count(*) INTO v10_recorded FROM flyway_schema_history WHERE version = '10' AND success;

       SELECT count(*) INTO jdbc_sessions
       FROM pg_stat_activity
       WHERE datname = current_database() AND pid <> pg_backend_pid()
         AND application_name LIKE 'PostgreSQL JDBC Driver%';

       SELECT count(*) INTO undecided
       FROM role_defs_v10_reversal_snapshot
       WHERE action LIKE 'DECISION%' AND decision IS NULL;

       SELECT count(*) INTO not_required
       FROM role_defs_v10_reversal_decisions d
       LEFT JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = d.role_def_id
       WHERE s.role_def_id IS NULL OR s.action NOT LIKE 'DECISION%';

       SELECT count(*) INTO stale
       FROM role_defs_v10_reversal_decisions d
       JOIN role_defs_v10_reversal_snapshot s ON s.role_def_id = d.role_def_id
       WHERE d.reviewed_modules <> s.modules;

       SELECT count(*) INTO invalid_set
       FROM role_defs_v10_reversal_decisions d
       WHERE d.decision = 'SET' AND pg_temp.v10_sorted_modules(d.new_modules, FALSE) IS NULL;

       IF v10_recorded <> 1 OR jdbc_sessions > 0 OR undecided > 0 OR not_required > 0 OR stale > 0 OR invalid_set > 0 THEN
           RAISE EXCEPTION 'V10 reversal refused: V10 recorded % time(s), % JDBC session(s), % undecided, % not requiring a decision, % stale, % invalid SET. Nothing was changed.',
               v10_recorded, jdbc_sessions, undecided, not_required, stale, invalid_set;
       END IF;
   END
   $$;

   UPDATE role_defs r SET modules = s.expected_modules
   FROM role_defs_v10_reversal_snapshot s
   WHERE r.id = s.role_def_id AND r.modules IS DISTINCT FROM s.expected_modules;

   UPDATE role_defs_v10_reversal_snapshot s SET result_modules = r.modules
   FROM role_defs r
   WHERE r.id = s.role_def_id;

   -- Refuse to commit a result that fails verification.
   DO $$
   DECLARE
       problems INTEGER;
   BEGIN
       SELECT count(*) INTO problems FROM role_defs_v10_reversal_verify;
       IF problems > 0 THEN
           RAISE EXCEPTION 'V10 reversal refused: % verification problem(s). Nothing was changed.', problems;
       END IF;
   END
   $$;
   COMMIT;
   ```
3. **Verify the database while auth-service is still stopped.** The first query must return **no rows**. At this point any row is a failure, including a role that is not in the snapshot, because nothing can legitimately change roles while auth-service is stopped. Record the second query in the change record. Its total must equal the role count from the third:
   ```sql
   SELECT * FROM role_defs_v10_reversal_verify ORDER BY problem, tenant_id, name;

   SELECT action, decision, count(*)
   FROM role_defs_v10_reversal_snapshot
   GROUP BY action, decision
   ORDER BY action, decision;

   SELECT count(*) AS roles FROM role_defs;
   ```
   Anything else: do not continue. Follow "committed and then failed verification" below.
4. **Seal the reversal, still with auth-service stopped.** This one-time step records that the live-data check passed. It refuses if the check fails or a JDBC session is connected. Use the Release owner's approval ticket and name; as with decisions, the SQL does not verify them:
   ```sql
   BEGIN;
   LOCK TABLE role_defs IN SHARE ROW EXCLUSIVE MODE;
   DO $$
   DECLARE
       problems INTEGER;
       jdbc_sessions INTEGER;
   BEGIN
       SELECT count(*) INTO problems FROM role_defs_v10_reversal_verify;
       SELECT count(*) INTO jdbc_sessions
       FROM pg_stat_activity
       WHERE datname = current_database() AND pid <> pg_backend_pid()
         AND application_name LIKE 'PostgreSQL JDBC Driver%';
       IF problems > 0 OR jdbc_sessions > 0 THEN
           RAISE EXCEPTION 'V10 reversal seal refused: % verification problem(s), % JDBC session(s).', problems, jdbc_sessions;
       END IF;
   END
   $$;
   INSERT INTO role_defs_v10_reversal_seal (ticket, approved_by, role_count, evidence_md5)
   SELECT '<release ticket>', '<Release owner>', (SELECT count(*) FROM role_defs), evidence_md5
   FROM role_defs_v10_reversal_fingerprint;
   COMMIT;
   ```
5. **Set the recorded image, confirm it, then scale up**, using the commands in §7.2 step 1 **[NOT TESTED ON KUBERNETES]**. No pod runs until the data is verified and sealed, the image is confirmed, and the reconciler has prepared the tenant-first-use record template (§7.4).
6. **Verify the running service.**
   - The running pod uses the recorded image and image ID (§4 step 2).
   - The log shows `has a version (10) that is newer than the latest available migration (9)`. This warning is expected.
   - `SELECT * FROM role_defs_v10_reversal_verify` returns no rows. After the seal this checks the evidence, so new roles do not affect it.
   - `SELECT * FROM role_defs_v10_reversal_changes` has no `ESCALATE` row, and every `RECONCILE` row has a matching approved change record (§7.4).
   - A freshly signed-in built-in Interview Panelist has all of `candidate.view`, `candidate.move`, `interview.schedule` and `interview.feedback`.
   - A freshly signed-in built-in Recruiter also has `candidate.hm_review`.
   - If T5 had not run yet, the 5-minute setting is still on the Deployment. Remove it with T5 once this passes.

   If any check fails, scale back to zero at once and follow "committed and then failed verification" below.
7. **Frontend.** Keep the new frontend until step 6 passes. It works with the restored permissions, while the previous frontend hides My Interviews from anyone without Calendar, so it must not run against migrated roles. Roll it back after step 6 only if the release is being abandoned.

**If the transaction was refused, or committed and then failed verification**

Check which case applies with `SELECT to_regclass('role_defs_v10_reversal_snapshot');`. The result is authoritative, including if the session dropped during `COMMIT`.

| Result | Meaning | What to do |
|---|---|---|
| `NULL` | The transaction did not commit, so no role changed and no reversal object exists | Keep auth-service stopped. Correct the cause, get any changed decision re-approved, and run it again from the plan block. Do not remove or weaken a check |
| A table name | The reversal **has committed**. Running it again fails with `already exists`; that error means this, not that something needs clearing | Never run it again. Continue with step 3, or the steps below if verification failed |

**If verification fails after the commit:**
1. **Keep auth-service stopped**, or scale it back to zero if it was started. Do not start either image. The auth outage continues until this is resolved: the previous image is safe only on verified data, and the new image on restored data is unverified.
2. **Do not improvise.** No second run, no dropped or edited reversal objects, no forced seal, and no manual `UPDATE` of `role_defs`.
3. **Preserve the evidence.** Save the verification output, `role_defs`, `role_defs_v10_backup` and every `role_defs_v10_reversal_*` table to the incident record.
4. **Escalate** to the Release owner and the database owner. The Release owner is accountable for the recovery decision.
5. **Recover only through a written recovery procedure** specific to the problem found, reviewed and approved by the Release owner and the database owner, and approved by the role owner or named deputy of any role it changes. Test it first on a disposable copy of the saved data. This runbook does not provide one, because it depends on what went wrong.
6. Scale up only when the procedure has made `role_defs_v10_reversal_verify` return no rows, the seal is written and the recorded image is confirmed, then continue from step 5.

**Temporary permission effects**
- **During the outage:** existing access tokens keep working with the permissions they carry. No new tokens are issued, so no token with mixed permissions can appear.
- **After the outage:** tokens issued before the reversal stay narrower than the restored role until they expire (at most 5 minutes, or 60 after T5). Until then, panelists cannot schedule or use hold / drop / duplicate, and recruiters cannot make hiring-manager decisions. Signing out and back in gets a current token.
- **Exception:** a role narrowed by a `SET` decision can keep its wider grants until the token expires. Take this into account when deciding.

**Outage:** one continuous auth outage from step 1 until the pod is Ready in step 5, with the session effects in §3. It is longer than a normal restart because it includes the SQL steps, so finish the role decisions before step 1.

### 7.4 After a reversal
**What the verification objects mean over time.** After auth-service starts, role creation, edits and deletion are normal. The seal separates what can be proven about the reversal from what happened afterwards:

| Question | Where to look | Before the seal | After the seal |
|---|---|---|---|
| Was a role that existed during the reversal changed incorrectly or left out? | `role_defs_v10_reversal_verify` | Compares evidence **and** live `role_defs`. Any row is a failure | Compares the evidence only, and stays valid permanently. Every role and its actual result were recorded inside the transaction. Any row is a failure |
| Was a role created after the reversal? | `role_defs_v10_reversal_changes` | Not applicable: the check above fails instead | `CREATED_AFTER_REVERSAL`, `RECONCILE` |
| Was a role deleted after the reversal? | `role_defs_v10_reversal_changes` | Not applicable: the check above fails instead | `DELETED_AFTER_REVERSAL`, `RECONCILE`. A deleted built-in is `BUILTIN_DELETED`, `ESCALATE`, because the Roles API refuses that |
| Was a role edited after the reversal? | `role_defs_v10_reversal_changes` | Not applicable: the check above fails instead | `MODULES_CHANGED_AFTER_REVERSAL` or `ADMIN_FLAG_CHANGED`, `RECONCILE` |
| Did something other than the previous image's Roles API write roles? | `role_defs_v10_reversal_changes` | Not applicable: the check above fails instead | `ROLE_ID_NOT_FROM_SEQUENCE`, `IDENTITY_OR_ACTIVE_CHANGED` or `NEW_GROUP_NOT_FROM_PREVIOUS_IMAGE`, `ESCALATE` |

**A `RECONCILE` row is accepted only with a matching approved change record.** Roles have no change timestamp, and the Roles API writes no audit record of role changes, so the database cannot show who made a later change or why. This includes the roles seeded when a tenant is first used. Saving a role through the API rewrites its stored text, so a save with the same modules can also appear as `MODULES_CHANGED_AFTER_REVERSAL`; compare the two values shown, and it still needs a record. A later change does not alter the reversal evidence, so it is not a failure of the reversal itself.

**Reconciliation procedure.** The report is `SELECT * FROM role_defs_v10_reversal_changes`.

| Who | Responsibility |
|---|---|
| **Release owner** | When approving the reversal, names the reconciler and sets the reconciliation period. Approves tenant-first-use records. Decides on missing records after step 6. Signs off before reconciliation closes |
| **Reconciler** | Prepares the tenant-first-use record template before scale-up. Runs and saves the report, collects the records, and matches every row to a record |
| **Role owner or documented deputy** | Approves each change to a role. A new role must have a named role owner before it is created, and its record names them |

1. **Freeze role administration and tenant onboarding.** No other activity is frozen.
   - **Begins:** when the Release owner records approval of the reversal, before the plan block is first run to prepare decisions.
   - **Ends:** when step 6 of §7.3 has passed and the Release owner has recorded that. Tenant onboarding resumes only once the tenant owner or onboarding owner is identified for each tenant being onboarded.
   - The freeze is procedural: the Roles API and tenant first use are not blocked while auth-service runs. A change to a role made before the transaction makes its decision stale, and the transaction refuses it. Anything between scale-up and step 6 appears in the report.
2. **At step 6**, run the report, save the full output to the change record, and match every row to a record.
3. **Until close-out**, record each role change and tenant first use as it happens. An accepted row whose `modules_now` later differs from its record needs a new record.
4. **At the end of the reconciliation period**, run the report again, save the full output, and match every row again.
5. **Close-out.** The Release owner signs off before reconciliation closes (combined runbook, section 11). Sign-off requires every `RECONCILE` row to have a matching approved record or a documented Release owner decision, and no `ESCALATE` row to be open.

**Each change record must contain:**
- `change`, `role_def_id`, `tenant_id` and `name`, as the report shows them;
- `modules_after_reversal` and `modules_now`, as the report shows them;
- the reason for the change;
- the ticket reference, which holds the approval;
- the named approver and the date of approval, and for a deputy, a reference to the documented authority.

**Tenant first use.** Before auth-service is scaled up, the reconciler prepares a record template listing the seven seeded roles (`SYSTEM_ADMIN`, `MANAGEMENT`, `HR_MANAGER`, `RECRUITER`, `HIRING_MANAGER`, `INTERVIEW_PANELIST`, `CANDIDATE`) and their modules, taken from `DefaultRoles` of the image recorded in §4 step 2. That class is the reference for all seven, because the SQL in §7.3 holds only three of them.

One record may cover all the rows seeded for a tenant. It must name the tenant owner or onboarding owner, list the tenant and every `role_def_id` it covers, and confirm that each row's `modules_now` holds the same modules as that role in the template. A row that differs is not covered: it needs its own record, approved by its role owner or documented deputy. A first use with no matching approved record before step 6 passes is an unexplained `RECONCILE` row, and the scale-down rule below applies.

**What each result means**

| Report result | Before step 6 passes | After step 6 passes |
|---|---|---|
| `RECONCILE` with a matching approved record | Accepted | Accepted |
| `RECONCILE` with a missing record, or unexplained | **Auth-service stays stopped, or is scaled to zero**, and the row is escalated as in §7.3 | **Escalate to the Release owner for a documented decision.** The row is not accepted until then |
| Any `ESCALATE` row | **Scale to zero at once and escalate** as in §7.3 | **Scale to zero at once and escalate** as in §7.3 |

**After close-out,** unrecorded role changes are still not permitted, and reconciliation records stay with the change record. **No documented role-change process has been verified, and this runbook does not define one.** Establishing and approving one is an outstanding production-release prerequisite, owned by the Release owner with the relevant role owners and the Security owner (combined runbook, section 2.1). Changes after close-out must follow that process once it is approved, and keep their records.

A role changed before the seal is always caught, because auth-service is stopped until then and the seal refuses to be written if live data differs.

**Lifecycle**
- Keep `role_defs_v10_backup`, the `flyway_schema_history` row for V10, and the `role_defs_v10_reversal_decisions`, `role_defs_v10_reversal_snapshot` and `role_defs_v10_reversal_seal` tables. They are the permanent evidence. **The fingerprint is a procedural integrity check, not tamper-proof protection.** It is an unkeyed MD5 stored beside the evidence: changing the evidence makes the verification view report `EVIDENCE_CHANGED_AFTER_SEAL`, but anyone able to change the seal as well can hide that. The tables are protected by procedure and not by the database.
- `role_defs_v10_reversal_verify`, `role_defs_v10_reversal_changes` and `role_defs_v10_reversal_fingerprint` stay until the evidence is retired. Those that read `role_defs` block any later migration that alters the columns they use.
- Retiring anything is a separate, reviewed and ticketed change, approved by the Release owner and the database owner, normally as part of the forward migration: first export every object's contents and definition to the change record, then drop the views, and keep the tables unless the approval says otherwise. Never drop any of them to make a second reversal work.

**Going forward again**
- **Do not re-deploy the new image on its own.** V10 will not re-run, so the new image would read restored data with the wrong permissions (see the table above; **this pairing is unverified, and must not be tried to find out**).
- The forward path is a fresh, reviewed migration shipped with the new image, using the same stop-first sequence.
- While the previous image runs, saving a role through the Roles API removes `pipeline_moves` and `interview_feedback` from that role, including `KEEP` rows. Check this against the decisions before any later forward migration.
