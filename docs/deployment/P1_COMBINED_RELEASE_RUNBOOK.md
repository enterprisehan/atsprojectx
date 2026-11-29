# P1 Security: Combined Release Runbook

> **STATUS: PLAN ONLY. NOTHING HERE HAS BEEN PERFORMED.**
> Every step marked **[PENDING APPROVAL]** changes or reads a shared or production system and needs a named person's approval first. Passing tests is not approval, and is not evidence of production readiness. This sequence has not been rehearsed.
> **Blocked:** security findings M1, M2 and M3 must be corrected before any stage is deployed (section 12).

| | |
|---|---|
| Covers | P1 Steps 1–3, follow-up Part A and Part B |
| Not covered | Part C (panel completion and audit table) and the employment workflow, both not started |
| Services | auth-service, application-service, interview-service, frontend. job-service is checked, not changed |
| Migrations | auth_db `V10`; interview_db `V4` and `V5`. application_db has none |
| Namespace | `talent-hiring` |

This runbook gives the order and the gates. The commands, queries and detail stay in the documents below, which win if this one ever disagrees. Tell the release owner if you find a disagreement.

| Short name | Document |
|---|---|
| **Split** | [`P1_PERMISSION_SPLIT_RUNBOOK.md`](P1_PERMISSION_SPLIT_RUNBOOK.md) |
| **Panel** | [`P1_PANELIST_FEEDBACK_RUNBOOK.md`](P1_PANELIST_FEEDBACK_RUNBOOK.md) |
| **Keys** | [`../security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md`](../security/PRIVATE_KEY_REMEDIATION_AND_ROTATION.md) |

Stage 0 and Stages 2–4, section 8 and their rollback rows depend on the Panel runbook.

## 1. Release order at a glance
| Stage | What happens | Gate before the next stage |
|---|---|---|
| 0 | Approvals, images, keys, read-only checks, announcements | Section 2 fully signed |
| 1 | Permission split and token lifetime (auth-service, frontend) | Split §5 and §2.2 pass |
| 2 | application-service with the flag `true` | Section 5, Stage 2 checks |
| 3 | interview-service: Step 3, Part A and Part B together | Section 5, Stage 3 checks |
| 4 | Flag `false` | Section 6 go/no-go signed, then Stage 4 checks |
| 5 | Post-release monitoring and follow-ups | Section 7 |

**Part A has no deployment of its own.** It ships in the same interview-service image as Step 3 and Part B, so its changes take effect in Stage 3. Its own prerequisite is the attendee audit in Stage 0.

## 2. Stage 0: prerequisites
### 2.1 Approvals **[PENDING APPROVAL]**
| Approval | Owner | Named person and date |
|---|---|---|
| Release and change window | Release owner | |
| Attendee audit: written approval, named runner (Panel §7.2) | Database owner | |
| `V10` preview reviewed (Split §4 step 1) | Database owner | |
| Pre-release queries reviewed (Panel §8.4) | Database owner | |
| Key specification and secret store (Keys §11 item 1) | Security owner | |
| Dual-verification window or hard cut-over, and link invalidation for the HMAC secrets (Keys §11 item 3) | Application owner | |
| Session invalidation sign-off (Keys §11 item 4). **Owner not confirmed:** Keys §11 names none. The Security and Platform release owners must confirm who holds it before Stage 0 sign-off | To be confirmed | |
| Secret injection and `prod` profile (Keys §11, §14) | Platform/DevOps | |
| Staff announcements (section 3) | Application owner | |
| Handling of audit results, if repairs are needed. Repairs are a separate approved change | Data owner | |
| Approving a `V10` reversal, if one is ever needed, and being accountable for it. The approval is held in a ticket (Split §7.3) | Release owner | |
| Reviewing and approving each `KEEP` or `SET` decision on a custom role or edited role in a reversal. The ticket must hold the actual approval, named approver, role ID, reviewed module value and approved choice; `approved_by` in the database is not proof by itself (Split §7.3). Name the owner of each custom role before Stage 1 | Affected role owner | |
| Naming a deputy for each affected role owner, with their authority to approve those decisions documented (Split §7.3) | Affected role owner | |
| If `V10` is reversed: naming the reconciler and the reconciliation period when approving the reversal, approving tenant-first-use records, and signing off reconciliation (Split §7.4) | Release owner | |
| If `V10` is reversed: running and saving the reconciliation report and matching every row to a record (Split §7.4) | Reconciler, named by the Release owner | |
| If `V10` is reversed: approving each change to a role during reconciliation. A new role must have a named role owner before it is created (Split §7.4) | Role owner or documented deputy | |
| If `V10` is reversed: preparing the tenant-first-use record template from `DefaultRoles` of the recorded image before auth-service is scaled up, covering all seven seeded roles (Split §7.4) | Reconciler | |
| If `V10` is reversed: identifying the tenant owner or onboarding owner for each tenant before its onboarding resumes (Split §7.4) | Release owner | |
| **Production-release prerequisite, outstanding:** establish and approve a documented role-change process for use after reconciliation close-out. None has been verified (Split §7.4) | Release owner, with the relevant role owners and the Security owner | |

### 2.2 Code and images **[PENDING APPROVAL]**
- [ ] The P1 work is reviewed and merged into the branch being released.
- [ ] Images for auth-service, application-service, interview-service and the frontend are built from that commit and scanned.
- [ ] Manifests name those images. Merging does not update image tags, so check each one.
- [ ] M1, M2 and M3 are closed (section 12), and the images above contain the fixes.
- [ ] Recommended: rehearse Stages 1–4, one pre-`V10` image rollback and one post-`V10` data reversal in a non-production environment. Automated tests have not run this on Compose or Kubernetes.

### 2.3 Key rotation prerequisites **[PENDING APPROVAL]**
Keys §5 records that four exposed private keys and three HMAC development secrets have **not** been rotated.
- [ ] Security owner decides whether rotation must finish before this release. The rotation itself follows Keys §5, §11 and §14, and is not part of this runbook.
- [ ] Confirm that no target environment uses a bundled development key. Check the `prod` profile is active for every Java service (Keys §14 item 3): the Kubernetes base manifests do not set it today, and the production fail-fast depends on it.
- [ ] Do not combine a user JWT rotation with Stage 1 unless the Security owner has planned for it. Both affect sessions.

### 2.4 Secret generation for Part B **[PENDING APPROVAL]**
Part B adds one new RSA pair, generated per environment. Details are in Panel §8.2.

| Environment | How | Watch out for |
|---|---|---|
| **Production or shared** | Generate in the approved secret store (Keys §14 item 1). Put the private half only in interview-service's secrets as `interview_service_private_key.pem`, and the public half only in application-service's as `interview_service_public_key.pem` | Not chosen yet. `New-LocalSecrets.ps1` does not apply: it refuses anything but local Docker Desktop |
| **Local Kubernetes** | `k8s/scripts/New-LocalSecrets.ps1` (see `k8s/README.md`) | It refuses to run while the Secrets exist, and deleting them replaces database passwords that may be in use. Plan this deliberately |
| **Local Compose** | `local-dev/docker/dev-secrets/generate.sh` runs on `up` and adds what is missing | None |

**Place both keys before applying the new manifests.** The manifests project these keys by name, so a missing one is expected to stop the pod starting, even on the old image. This has not been tested.

### 2.5 Read-only checks **[PENDING APPROVAL]**
Run by the database owner or with their approval.
- [ ] **Attendee audit:** Panel §7.1, following the checklist in Panel §7.2. Run by the database owner, not by the authors of this change. Nothing is repaired during the audit.
- [ ] **`V10` preview:** Split §4 step 1. A failure means fix first (Split §6).
- [ ] **auth-service rollback target:** record the exact image, image ID and replica count (Split §4 step 2) in the change record. Stage 1 does not start without them. These `kubectl` reads have not been tested on a cluster.
- [ ] **interview-service rollback target:** record the exact running image in the change record (Panel §5, §8.5 step 0). This `kubectl` read has not been tested on a cluster.
- [ ] **Open interviews:** Panel §8.4. Record the results.
- [ ] **Feedback count:** record `SELECT count(*) FROM interview_feedback` (Panel §4).
- [ ] **Job-service:** the running `GET /api/v1/jobs/{id}` returns `tenantId` and `hiringManagerUserId` (Panel §2).

## 3. Required staff announcements **[PENDING APPROVAL]**
| When | Audience | Message |
|---|---|---|
| Before Stage 1 | Panelists | Calendar disappears; My Interviews stays, without Reschedule or Cancel. Scheduling and hold, drop or duplicate are removed (Split §1) |
| Before Stage 1 | Recruiters | Hiring-manager decisions are removed (Split §1) |
| Before Stage 1 | Role administrators | New custom roles must tick Pipeline Moves and Interview Feedback explicitly (Split §1) |
| Before Stages 1 and 3 | All staff | Short outages: sign-in and token refresh during auth-service restarts (Split §3), all interview screens during the interview-service restart (Panel §3) |
| Before Stage 2 | Panelists, interview creators, recruiters | They can no longer select, reject or mark no-shows. These go to the assigned hiring manager or an administrator. **This takes effect at Stage 2, whatever the flag says.** The "Feedback to Finalise" queue may still list candidates they can't act on |
| Before Stage 2 | All staff | Scorecard comments no longer appear on the candidate timeline |
| Before Stage 3 | Panelists | Only attendees can submit feedback, and each sees only their own. An email that matches another account or more than one account no longer grants access (Panel §1, §7) |
| Before Stage 3 | All staff | Applications move a few seconds after feedback, not during the request |
| Before Stage 3 | Support | How to read a panel outcome, and who can retry it (section 8) |
| Only if `V10` is reversed, before it starts | Role administrators, tenant onboarding owners | Role administration and tenant onboarding are frozen from the Release owner's recorded approval until Split §7.3 step 6 has passed and the Release owner has recorded that. Afterwards, until close-out, every role change and tenant first use needs an approved change record (Split §7.4) |
| Only if `V10` is reversed, before it starts | All staff | One continuous sign-in and token refresh outage (Split §7.3). Panelists regain scheduling and hold, drop or duplicate, and recruiters regain hiring-manager decisions (Split §7.3) |

## 4. Stage 1: permission split and token lifetime **[PENDING APPROVAL]**
Follow Split §2, in order. Each restart is a short sign-in outage (Split §3).
1. **T1:** at least 60 minutes before the release, set the 5-minute token lifetime. Verify with Split §2.1 on every pod.
2. **T2:** wait at least 60 minutes.
3. **Before T3:** run the Split §4 step 2 commands again. They must print the same image, image ID and replica count as the Stage 0 record. If they differ, stop and find out why.
4. **T3:** run the rest of Split §4: deploy auth-service (`V10` runs at startup), then the frontend.
5. **Verify:** Split §3 (old pod gone) and §5.
6. **T4:** after at least 5 more minutes, Split §2.2.
7. **T5:** restore the default lifetime. Verify with Split §2.1.

Stage 2 needs T4 passed. T5 may follow it in the same window.

## 5. Stages 2 and 3: application-service and interview-service **[PENDING APPROVAL]**
### Stage 2: application-service with `INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED=true`
Must deploy first: the current interview image still syncs with the panelist's token, and needs the flag `true`. This stage also carries Step 2's decision rule and Step 3's timeline change.

**Verify (Panel §8.5 step 2, §4):**
- [ ] Feedback on the old interview image still advances the application.
- [ ] Offer outcomes still work.
- [ ] `POST /internal/v1/applications/{id}/interview-panel-outcome` without a token returns 401.
- [ ] A panelist's `l1.select` returns 403.
- [ ] The timeline shows no comment on `l1.feedback` or `l2.feedback` entries.

### Stage 3: interview-service
Deploy with `Recreate` (Panel §3). `V4` and then `V5` run at startup. The relay starts and uses the new key. Keep the flag `true`.

**Verify (Panel §3, §4, §7, §8.5 step 3):**
- [ ] Old pod gone; `V4` and `V5` recorded as successful.
- [ ] Feedback count matches the Stage 0 record.
- [ ] Panelist isolation and the assigned hiring manager's `GET /{id}/feedbacks` work (Panel §4). A 503 there suggests a wrong `JOB_SERVICE_URL`.
- [ ] Part A: a user matching an attendee row with a different user ID gets 404, and scheduling with an ambiguous email gets 400 (Panel §7).
- [ ] A test event reaches `DELIVERED`, with one history row, through `GET /api/v1/interviews/{id}/panel-outcome`.

## 6. Stage 4: go/no-go, then flag `false` **[PENDING APPROVAL]**
**Do not change the flag until all of these hold, and the release owner has signed:**
- [ ] Stage 3's checks all passed.
- [ ] No old interview-service pod remains. The old image needs the flag `true`.
- [ ] `PENDING` rows are draining, and the oldest pending age is small (Panel §8.7).
- [ ] Every `FAILED` row has an understood cause, and none is unexplained (section 8).
- [ ] No suspect rows with rising `abandoned_claims`.
- [ ] No sustained 401s from the relay, which would suggest a key mismatch.
- [ ] Support has the retry procedure.

**Then:** set the flag to `false` and restart application-service.

**Verify (Panel §8.5 step 4):**
- [ ] A user's `l1.feedback` returns 403.
- [ ] The relay still advances an application.

## 7. Stage 5: post-release checks
Agree a monitoring period with the release owner. During it, run the read-only queries in Panel §8.7 **[PENDING APPROVAL]** and watch for:

| Signal | Expected | If not |
|---|---|---|
| `PENDING` count and oldest age | Drains within seconds to minutes | Check the relay and application-service |
| `FAILED` rows | Few, each understood | Section 8 |
| `abandoned_claims > 0` | Rare, returning to 0 | Find the crash in the logs |
| `ALREADY_SATISFIED` rows | Expected from the rollout window, rare afterwards | Review them after Stage 4 |
| Late-confirmation warnings | Very rare | Review the row: `satisfied_at` and `delivered_at` both set |
| Permission complaints | Those announced | Compare with the section 3 announcements before changing a role |

**Follow-ups, each separately approved:**
- Frontend gaps (Panel §6).
- Removing the flag in a later release (Panel §8.5 step 5).
- Part C.

## 8. Manual FAILED-event retry **[PENDING APPROVAL in production]**
**Never edit `interview_outbox` by hand.** A trigger refuses changes to identity, payload or finished status, and the data must stay as first stored.

**Who may retry:** a user with `interview.schedule` who is the interview's creator, a `SYSTEM_ADMIN`, `MANAGEMENT` or `HR_MANAGER`, or the job's assigned hiring manager.

1. **Find the rows:** the `FAILED` queries in Panel §8.7, read-only.
2. **Read the cause** in `last_error`, and fix it before retrying:

   | `last_error` shows | Likely cause | Before retrying |
   |---|---|---|
   | `abandoned by 5 workers in a row` | The event keeps killing or outliving its worker | Find the cause in the logs first |
   | `gave up after 28 attempts`, with `HTTP 401` or `403` | Key or scope problem | Correct the keys (section 2.4) |
   | `gave up after 28 attempts`, with `APPLICATION_NOT_IN_INTERVIEW_STAGE` | Application on hold or elsewhere; `l2.feedback` from a reschedule status is refused by design | Move the application back to a valid status through normal staff actions |
   | `gave up after 28 attempts`, with a timeout or 5xx | application-service was unavailable | Confirm it is healthy |
   | `HTTP 404` | Wrong application or tenant | Investigate; a retry won't help until that is understood |
   | `HTTP 409 PANEL_OUTCOME_CONFLICT` or `EVENT_ID_CONFLICT` | The event doesn't match the application | Investigate; a retry sends the same data and fails again |
   | `stored payload does not match its outbox row` | Corrupt row | Escalate. Don't retry |

3. **Retry:** `POST /api/v1/interviews/{id}/panel-outcome/retry`. The request is logged with the user's ID, and the event keeps its ID and payload.
4. **Read the answer:**

   | Answer | Means |
   |---|---|
   | 200, `state: PENDING` | Queued. Counters reset |
   | 409 `ALREADY_PENDING` | Already waiting; do nothing |
   | 409 `ALREADY_DELIVERED` | Already applied by this event |
   | 409 `ALREADY_SATISFIED` | The application got there another way. Final |
   | 409 `ALREADY_ADVANCED` | Closed by the `V5` backfill; no event needed |
   | 409 `NOT_APPLICABLE` | The round has no pipeline action |
   | 409 `NO_FEEDBACK` | No feedback yet |

5. **Confirm:** `GET /api/v1/interviews/{id}/panel-outcome` reaches `DELIVERED` or `ALREADY_SATISFIED`. If it goes `FAILED` again, stop and escalate.

## 9. Rollback constraints
Roll back in reverse order. Migrations are forward-only: reversing `V10` restores role data, and its Flyway record stays.

> **WARNING: never run the previous auth-service image on migrated role data, or the new image on restored role data.** The previous image starts normally on migrated data, then gives panelists hold, drop and duplicate and takes away their feedback. Stopping every auth-service pod comes first, whichever Stage 1 row applies.
>
> **Not tested:** the Kubernetes scale, wait, `set image` and rollout steps have not been run on any cluster, and the new image on restored data is unverified. Nothing here shows production readiness (section 10).

| From | Do this | Constraint | Reference |
|---|---|---|---|
| Stage 4 | Set the flag to `true`, restart application-service | Safe at any time; reopens direct user moves | Panel §8.6 |
| Stage 3 | Flag `true` **first**, then stop the relay once `PENDING` reaches 0, then revert interview-service. Keep `V5` | **Once any interview has a second feedback row, do not restore the pre-`V4` image: fix forward.** With the flag `false`, the old image's calls get 403 | Panel §5, §8.6 |
| Part A only | Reverting the image reopens the identity findings and the unbound-row gap | Same image as above, so the same constraint applies | Panel §7.3 |
| Stage 2 | `INTERVIEW_OUTBOX_RELAY_ENABLED=false` **first**, then revert application-service | Reopens the decision gap and brings back timeline comments. Without the first step, events get 404 and go `FAILED` | Panel §5, §8.6 |
| Stage 1, `V10` **did not run** (rollback) | Stop every auth-service pod and confirm `V10` did not run, then set the recorded image and scale to the recorded count. Do not use `rollout undo` | No role data changed and no permission effect. Auth outage until the pod is Ready | Split §3, §7.1, §7.2 |
| Stage 1, `V10` **ran** (reversal) | Prefer fixing forward. Otherwise, with approval and in this order: (1) stop every auth-service pod and confirm `V10` ran and no reversal has committed; (2) run the one-time restore transaction; (3) verify the database with auth-service still stopped; (4) seal the reversal; (5) set the recorded image, confirm it, and scale up; (6) verify the service, and only then consider the frontend | **One-time:** never run it again after it commits, and never drop its objects to retry. If verification fails after commit, keep auth-service stopped and escalate; recovery needs a separately reviewed procedure. Restores the access P1 removed. One continuous auth outage. The Release owner approves the reversal, and the affected role owner, or their deputy named at Stage 0, approves each decision, with the approval held in a ticket that the database owner checks first; the SQL cannot authenticate an approver. Custom roles created after `V10`, roles edited after it and malformed or duplicate-containing values are never overwritten automatically: the restore refuses to run until each has a decision. After the seal, later role changes, **including roles seeded when a tenant is first used**, appear in a separate report and do not count as reversal failures, but each `RECONCILE` row needs a matching approved change record before it is accepted, because the database cannot prove it was legitimate. A missing record before step 6 passes keeps auth-service stopped or scales it to zero; after step 6 it goes to the Release owner for a documented decision and is not accepted until then. Any `ESCALATE` row means scale to zero at once and escalate. Role administration and tenant onboarding are frozen until step 6 passes, and the Release owner signs off before reconciliation closes. Going forward again needs a fresh migration: do not redeploy the new image alone | Split §3, §7.1, §7.3, §7.4 |
| Any | After a rollback, requeue `FAILED` rows through section 8 | None | Panel §8.6 |

## 10. Known limits of the evidence
- Automated tests and a disposable end-to-end run passed against local processes and throwaway databases. **No image, Compose stack, Kubernetes cluster or production system has run this release.**
- The `V10` reversal SQL and the previous auth-service image were exercised on a disposable PostgreSQL 16.15 only, not on real tenant data. **The Kubernetes rollback and reversal steps have not been run on any cluster, and the new image on restored role data is unverified** (Split §7). The reversal's evidence fingerprint is a procedural integrity check, not tamper-proof protection (Split §7.4).
- Open items that a release decision should weigh: Part C not started, the first feedback remains the trigger, frontend gaps (Panel §6), key rotation (section 2.3), the offer-service lease gap, and the open security findings (section 12).
- Deadlines use the application's clock. The design assumes one replica, as the manifests set today.

## 11. Sign-off
| Stage | Release owner | Date and time | Result |
|---|---|---|---|
| 0 Prerequisites | | | |
| 1 Permission split | | | |
| 2 application-service | | | |
| 3 interview-service | | | |
| 4 Flag `false` | | | |
| 5 Monitoring closed | | | |
| `V10` reversal and reconciliation closed (only if performed; Split §7.3, §7.4) | | | |

## 12. Security findings that block release
> **OPEN. M1, M2 and M3 must be resolved before any stage of this release is deployed.**
> A finding closes only when its fix is committed, its regression tests pass, and the release images are built from that commit. Recording it here does not close it.

These findings come from a code review of commit `735b106`. The scenarios were not reproduced on a running system. Each is rated medium.

### 12.1 M1: a late panel event can move an application backwards
- **Problem:** application-service accepts `l1.feedback` from `CANDIDATE_RESCHEDULE` or `PANEL_RESCHEDULE` without checking the stage the reschedule was entered from. Those statuses can also be entered from `L2_SCHEDULE`, `L2_FEEDBACK`, `HR_ROUND` and `MANAGERIAL_ROUND`, and this rule is checked before the application's history.
- **Example:** interview A's event fails and A is cancelled. Interview B moves the application to L2, and the candidate reschedules. Retrying A's event returns the application to `L1_FEEDBACK`. Interviews left open by `V5` can follow the same path.
- **Impact:** an application can lose its later progress and appear in the wrong work queues. No data is exposed.
- **Required action:** refuse `l1.feedback` from a reschedule status when the most recent stage that reschedule was entered from is `L2_SCHEDULE`, `L2_FEEDBACK`, `HR_ROUND` or `MANAGERIAL_ROUND`. Do not test whether the application ever passed L1: `RESUME` can legitimately return an application to L1, and that application's L1 feedback must still apply. Add a regression test for each reschedule status.
- **Separate follow-up, not part of M1:** staff can still move an application from the reschedule of `HR_ROUND` or `MANAGERIAL_ROUND` to `L1_SCHEDULE` or `L2_SCHEDULE` (`ApplicationService.validateRescheduleStage`), and a late event can then apply from that status. Review this as its own stage-integrity item.

### 12.2 M2: an unassigned hiring manager can change any interview in the tenant
- **Problem:** interview-service treats `HIRING_MANAGER` as tenant-wide, so any hiring manager can cancel or reschedule any interview in the tenant and replace its attendees. Interview creators, and `SYSTEM_ADMIN`, `MANAGEMENT` and `HR_MANAGER` users, have the same write access today.
- **Impact:** a hiring manager with no role on a requisition can remove its panelists or add themselves. If they hold `interview.feedback`, they can then submit the first feedback, which closes the panel and moves the application. This bypasses the attendee rule in Panel §1.
- **Required action:** only the currently assigned hiring manager or an authorized `job.manage` administrator may cancel, reschedule or replace attendees. Interview creators get no independent exception. The restriction also applies to recruiters and other staff without those permissions. `SYSTEM_ADMIN`, `MANAGEMENT` and `HR_MANAGER` get no separate exception unless they have authorized `job.manage` access. interview-service does not check `job.manage` today, so the fix must add that check. Add allow and deny regression tests for each of these callers, and announce the change to staff before the fix ships.

### 12.3 M3: a cancelled interview can still produce a pipeline event
- **Problem:** there are three paths. The retry endpoint does not check the interview's status. Cancelling leaves an existing `PENDING` event to be delivered. Feedback checks the status outside the transaction that closes the panel, so a cancel can land between the two.
- **Impact:** an application can advance on an interview that no longer stands.
- **Required action:** check the interview's status inside the closing transaction and in the retry path, and decide and document what happens to a `PENDING` event on cancel. Add regression tests for the retry, the pending event and the race.
- **Separate review item:** this finding does not change who may retry a failed event (section 8). Review that authorization as a separate security item during the M3 work.

### 12.4 Related gate
While `INTERVIEW_FEEDBACK_USER_ACTIONS_ENABLED` is `true`, as the base manifest sets it, any `interview.feedback` holder can move an application into a feedback status. This is why the section 6 go/no-go is mandatory.
