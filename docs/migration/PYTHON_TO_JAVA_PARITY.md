# Python → Java parity matrix

Branch `feature/set-up-Kubernetes` · audit 2026-10-20 · decisions A–H recorded 2026-10-20 in [JAVA_SERVICE_BOUNDARIES §4](JAVA_SERVICE_BOUNDARIES.md#4-decision-record) · **read-only audit, nothing implemented**

Companion documents: [JAVA_SERVICE_BOUNDARIES.md](JAVA_SERVICE_BOUNDARIES.md) (where each gap belongs) and [PYTHON_TO_JAVA_MIGRATION_PLAN.md](PYTHON_TO_JAVA_MIGRATION_PLAN.md) (batches).

## 0. Scope and evidence

| Side | Location | What was read |
|---|---|---|
| Legacy ATS (reference, read-only) | `OneDrive …/Desktop/talenthiring/talent-hiring-portal/backend_python` | `app/api/v1/*.py` (21 routers, **120 routes**), services, domain, models, schemas, `alembic/versions` (30 revisions), `tests/` (33 files). It is a superset of the older `Han digital Internal projects/…/backend` copy, which has no KYC, face match or SMS. |
| Peer: Freelancer Portal | `C:\Han digital Git hub\Han Deploy\freelancer-website\Backend` | `intake_controller.py`, `intake_service.py`, `service_auth.py`. This app **receives** the hire handoff. It is not part of the ATS. |
| Peer: HRMS | not available | Contract taken from the producer side only (`handoff_service._hrms_payload`). |
| Java | `services/*` | Every `@RestController` mapping and `@PreAuthorize`, the Flyway migrations, the clients, outboxes and events, and the test class names. |
| Gateway | `services/api-gateway` | `ServiceRoutesConfiguration`, `OfferRoutePredicates`, `GatewayFallbackRoutes`, `application.yaml`. |
| Frontend | `frontend/src` | Every `api.*` call site, `App.jsx` routes, and pages or modals that nothing imports or routes to. |
| Infra (not modified) | `compose.yaml`, `k8s/` | Legacy wiring, databases, upstream URLs. |

"COMPLETE" means verified by reading the code on both sides: route, request and response shape, guard, and key rules. **Nothing was run** in this audit. Java test coverage is cited by test-class name only.

### Status vocabulary

| Status | Meaning |
|---|---|
| **COMPLETE** | Java implements the business behaviour, and the frontend (if it has a consumer) calls Java. |
| **PARTIAL** | A Java endpoint exists, but rules, contract, side effects (email, status, downstream calls) or the frontend wiring differ. |
| **MISSING** | No Java equivalent. The caller gets `ENDPOINT_NOT_MIGRATED`, a handler-less 404, or a legacy proxy with no backend in k8s. |
| **DEAD/UNUSED** | There is no consumer, or the capability was replaced by a different Java design. |
| **DEFERRED** | Depends on a third-party provider or a peer-app decision, or is explicitly out of scope until decided. |

---

## 1. Summary

### 1.1 Counts (120 Python routes)

| Status | Routes | Breakdown |
|---|---|---|
| COMPLETE | 61 | auth 11, users 13, roles 5, candidates 16, jobs 9, analytics requirements-report 1, interviews 3, dashboard 1 (by client composition), offers 2 (get, create) |
| PARTIAL | 10 | candidates bulk and transfer 2, job distributions publish and withdraw 2, interview delete 1 (no cancel email), logistics GET and POST 2 (no invite issued), offers list 1 (param mismatch), offers public review and respond 2 (frontend page not routed) |
| MISSING | 22 | rate cards 13, offers employment-types and onboard 2, careers 2, settings 2, audit 1, search 1, analytics overview 1 |
| DEAD/UNUSED | 8 | candidates timeline-stage 1, jobs submit / approve / request-changes 3, jd-confirmation 2, offers PATCH status 1, system/version 1 |
| DEFERRED | 19 | ai 5, kyc 12, linkedin webhook 2 |

Per router: auth 11, users 13, roles 5, candidates 19, jobs 14, analytics 2, interviews 4, careers 2, dashboard 1, audit 1, search 1, settings 2, system 1, ai 5, jd_confirmation 2, logistics 2, offers 8, rate_cards 13 (10 staff + 3 public), kyc 12 (5 staff + 1 queue + 6 public), linkedin 2.

### 1.2 Endpoint parity versus workflow parity

Most endpoints exist. **Business workflows break at side effects that Java does not yet produce**:

| # | Workflow (Python behaviour) | Java workflow status | Root cause |
|---|---|---|---|
| W1 | Requisition: create → submit → approve or request changes → publish | **DEAD/UNUSED (replaced on purpose)** | The Java job lifecycle has no approval step (commit `aefb620`, `constants.js` `JOB_STATUS_LABELS`) |
| W2 | Job distribution: publish to HAN Careers and LinkedIn | **PARTIAL** | Java `JobService.publishDistributions` only writes rows; it **marks `LINKEDIN` as `PUBLISHED` without calling LinkedIn**. The careers page reads the legacy database, so jobs published in Java never appear there. |
| W3 | Public careers apply (CAPTCHA, IP rate limit, "application received" email) | **MISSING** | Proxied to legacy. Writes to `legacy_db`. Returns 502 in k8s (no legacy deployment). |
| W4 | Recruiter adds candidate and application | COMPLETE | Split into `POST /candidates` and `POST /applications` |
| W5 | Screening Selected → **logistics form emailed** → JD confirmation → hiring-manager review | **PARTIAL** | Java auto-moves `SCREENING_SELECTED → JD_SHARED` and JD confirmation is done in the candidate portal. **No production code calls `PublicTokenService.issueLogisticsToken`; only tests do.** The public logistics form is therefore unreachable. |
| W6 | Interviews: schedule, reschedule, cancel, with emails | **PARTIAL** | Java sends scheduled and rescheduled emails. **There is no cancel email** (`InterviewEmailServiceImpl`). |
| W7 | Candidate status emails (shortlisted, next round, selected, rejected) and recruiter alerts (JD responded, logistics submitted) | **MISSING** | Java `ApplicationStatusChangedEvent`, `JdConfirmationRespondedEvent` and `LogisticsSubmittedEvent` are only logged (`DomainEventLogger`). Notification Service supports only `OFFER_REVIEW_LINK` and `CANDIDATE_ACTIVATION`. |
| W8 | Offer: create → candidate reviews by emailed link → accept or decline | **PARTIAL** | The Java backend is complete (outbox, `OFFER_REVIEW_LINK` email, `PublicOfferController`). But the frontend routes `/offers/review` to `<Navigate to="/candidate/dashboard">` (commit `58b47be`). **The emailed token link drops the token and lands on a login wall.** Accepting through the portal works. |
| W9 | Rate card: create → send (email) → candidate accept or revise → reissue | **PARTIAL** | Staff side in Offer Service (Batch 2, branch `feature/offer-rate-cards`): create, edit, send (state only), withdraw, accept and request revision on the candidate's behalf. Pipeline statuses (Batch 3, branch `feature/rate-card-pipeline-outcomes`): send and accept move the application to `RATE_CARD_SENT` and `RATE_CARD_ACCEPTED` through the offer outbox and Application Service's `hiring-outcome` intake. Still missing: the candidate email and token page (Batch 4). `RateCardReview.jsx` is still **not routed**. |
| W10 | KYC (email and mobile OTP, selfie face match, staff approve) gating Freelancer onboarding | **DEFERRED** | No Java code. The UI has only a static block. |
| W11 | Hire handoff: onboard → HRMS or Freelancer Portal → `MOVED_TO_*` | **MISSING** | No Java code. `OnboardModal` is unmounted. Application statuses after `OFFER_ACCEPTED` exist as enum values but have **no transition rules**. |
| W12 | Recruiter transfer, bulk assign and delete, bulk status | COMPLETE (small contract gaps) | Bulk status moved to `/applications/bulk-status` |
| W13 | Audit trail viewer | **MISSING** | There is no cross-service activity store |
| W14 | Admin settings (careers URL and status, CAPTCHA toggle, LinkedIn status) | **MISSING** | Python kept these in a `settings.json` file on disk |
| W15 | Global search and analytics overview | **MISSING** | — |
| W16 | **Legacy data carried into Java databases** | **MISSING** | There is no ETL or backfill tooling. `legacy_db` is still created in k8s and Compose. Only `POST /candidates/migrate-resumes` exists, and it works inside Java. |

---

## 2. Gateway behaviour today

`ServiceRoutesConfiguration` routes to Java: `/api/v1/auth/**`, `/users/**`, `/roles/**` → auth. `/jobs/**`, `/analytics/requirements-report` → job. `/candidates/**` → candidate. `/applications/**`, `/jd-confirmation/**`, `/application-logistics/**` → application. `/documents/**` → document. `/interviews/**` → interview. Offers are routed only on these predicates: UUID path, `my-offers/**`, `public/**`, `GET ?candidateId`, and `POST` with `X-Offer-Api: java`.

**Legacy proxy** (fixed `LEGACY_API_URL`, default `http://localhost:8000`, never discovered): `GET /careers/jobs`, `POST /careers/apply`, and `GET|POST /rate-card-response/{token}[/accept|/request-revision]`.
- Compose: the opt-in `legacy-api` service (`--profile legacy`). Without it, these return 502.
- k8s: **no legacy deployment and no `LEGACY_API_URL`**, so these always return 502. `legacy_db` is still provisioned by `k8s/base/postgres/initdb`.

**Everything else under `/api/**`** returns a JSON 404 `ENDPOINT_NOT_MIGRATED` (`GatewayFallbackRoutes`).

---

## 3. Per-router inventory

Columns: **Consumers**: frontend call site, or "—" if none. **Contract**: request and response compatibility with what the frontend sends. **AuthZ / tenant**: Python guard → Java guard. **Deps**: database, events, email, peers. **Tests**: Python test → Java test class. **Action**: A to E as defined in [JAVA_SERVICE_BOUNDARIES.md](JAVA_SERVICE_BOUNDARIES.md).

### 3.1 `auth.py` (prefix `/auth`) → Auth Service `AuthController`

| Python route | Consumers | Java | Status | Contract | AuthZ / tenant | Deps | Tests (Py → Java) | Action |
|---|---|---|---|---|---|---|---|---|
| POST `/login` | `Login` | same | COMPLETE | same cookie and CSRF model | throttle → `RateLimitFilter` | refresh_tokens | `test_auth_actor_is_not_self_asserted` → `AuthControllerTest`, `RoleLoginTest`, `RateLimitFilterTest` | — |
| POST `/login/recruiter`, `/login/management` | — | same | COMPLETE | same | throttle | — | → `RoleLoginTest` | — |
| POST `/refresh` | `lib/api.js` interceptor | same | COMPLETE | HttpOnly refresh cookie | — | refresh sessions | → `RefreshTokenServiceTest` | — |
| POST `/signup` | — | same | COMPLETE | — | `user.manage` → `StaffAccess.USER_MANAGE` | verification email (Java direct SMTP, `EmailServiceImpl`) | → `AuthControllerTest` | — |
| POST `/signup-onetime` | — | same | COMPLETE | — | throttle | — | — | — |
| GET `/verify/{token}` (HTML) | email link | same | COMPLETE | `text/html` | public | — | — | — |
| POST `/generate_otp`, `/reset_password` | **no UI** | same | COMPLETE | — | throttle | OTP email (direct SMTP) | → `AuthControllerTest` | — (no forgot-password page; out of migration scope) |
| POST `/change_password` | `ChangePassword` | same | COMPLETE | — | authenticated | password-changed email | — | — |
| POST `/logout` | header menu | same | COMPLETE | — | — | revoke refresh | — | — |
| *(Java only)* `/candidate/provision`, `/candidate/{id}/activation/revoke`, `/candidate/activate` | `CandidateActivate` | new | — | — | provision / `user.manage` / public token | `CANDIDATE_ACTIVATION` notification | `CandidateActivation*Test` | — |

### 3.2 `users.py` (prefix `/users`) → Auth Service `UsersController`

| Python route | Consumers | Java | Status | Notes |
|---|---|---|---|---|
| GET `/me` | many | same | COMPLETE | — |
| GET, POST `/staff`; PATCH `/staff/{id}` | `Users` | same | COMPLETE | `user.manage` on both sides (`UsersControllerTest`) |
| GET `/recruiters`, `/recruiter-options`, `/hiring-manager-options` | pickers | same | COMPLETE | Python: any user. Java: `STAFF_ONLY`, so candidates are excluded (`CandidateStaffDirectoryAccessTest`). This is a deliberate tightening. |
| POST `/disable`, `/active`, `/deactivate` | — | same | COMPLETE | `user.manage` |
| POST, GET `/{id}/image`; POST `/{id}/image/delete` | — | same | COMPLETE | Ownership is checked inside the method (no `@PreAuthorize`), as in Python |
| *(Java only)* `/names`, `/attendee-options` | interview modals | new | — | — |

### 3.3 `roles.py` (prefix `/roles`, `user.manage`) → Auth Service `RolesController`

GET `/modules`, GET `""`, POST `""`, PUT `/{name}`, DELETE `/{name}`: **COMPLETE**. The class-level guard is `StaffAccess.USER_MANAGE` (`RolesControllerTest`). DELETE has no UI consumer. The Java module catalog has **no `kyc.*`** (Python `KYC_VIEW` and `KYC_MANAGE`, migration `20260915_1001`), which is consistent with KYC being deferred.

### 3.4 `candidates.py` (prefix `/candidates`) → Candidate Service and Application Service

| Python route | Consumers | Java | Status | Contract / rule notes | AuthZ | Tests (Py → Java) | Action |
|---|---|---|---|---|---|---|---|
| GET `""`, GET `/search` | Candidates, TalentPool, pickers, dashboard | `CandidateSearchController` | COMPLETE | Tenant-scoped via `TenantResolver` | `candidate.view` | → `CandidateSearchControllerTest`, `CandidateSearchSecurityTest` | — |
| GET `/export` | Candidates "Export CSV" | same | COMPLETE | Python had `export_rate_limit`. **A Java rate limit was not found; to verify.** | `candidate.view` | → `CandidateExportServiceTest` | A (verify) |
| POST `/bulk` (status, assign, delete) | `Candidates.doBulk` | `CandidateRecruiterController.bulkCandidates` (assign, delete) + `POST /applications/bulk-status` | **COMPLETE** (Batch 1 branch); activity log → Batch 9 | Status moved to applications by design. **Batch 1:** the response carries `"N candidate(s) updated"`, as legacy, and `reportBulk` falls back to `"N updated"`, so the toast never shows `null` or `undefined`. No per-candidate activity log until the Batch 9 audit service. | `bulk.manage` | `test_pipeline_transitions` → `CandidateRecruiterSecurityTest` | A |
| GET `/queues`, `/queues/{key}` | Dashboard, QueuePage | `WorkQueueController` (`/applications/queues`) | COMPLETE (moved) | — | `candidate.view` | `test_work_queues` → `WorkQueueIntegrationTest` | — |
| GET `/by-recruiter/{r}` | `TransferModal` | same | COMPLETE | — | `candidate.view` | — | — |
| POST `/transfer` | `TransferModal` | same | **COMPLETE** (Batch 1 branch); activity log → Batch 9 | **Batch 1:** the message is `"Transferred N candidate(s) from X to Y"`, as legacy. Statuses: same recruiter **400** (Python 422); a source recruiter with no candidates **404** `NO_CANDIDATES_TO_TRANSFER`, as legacy; ids none of which the source recruiter owns (including another tenant's ids) **404**, as legacy. `null` ids moves all of the source's candidates. **Deliberate divergence:** `ids: []` moves nothing (200, `affected: 0`), where Python treated an empty list as "all". Python logged one `transferred` activity per candidate; Java emits one `CandidateTransferredEvent`. | `candidate.edit` | → `CandidateRecruiterSecurityTest` | A |
| GET `/{id}`, PUT `/{id}`, DELETE `/{id}`, GET `/{id}/resume` | detail, form | `CandidateController` | COMPLETE | Résumé served via Document Service | view / edit / delete | `test_resume_authorization` → `CandidateControllerSecurityTest` | — |
| POST `""` | CandidateForm | `POST /candidates` + `POST /applications` | COMPLETE | Python created both in one call; Java splits them. Duplicate guard: `test_duplicate_application_constraint` → `DuplicateApplicationException`. | `candidate.create` | → `CandidateControllerTest`, `ApplicationServiceTest` | — |
| PATCH `/{id}/status` | detail | `PATCH /applications/{id}/status` | COMPLETE (endpoint) / **PARTIAL (workflow W5, W7)** | Per-transition permission in `ApplicationStatusTransition` (`candidate.move`, `candidate.screen` and so on). **No candidate status emails. No logistics invite.** | per transition | `test_pipeline_transitions`, `test_hiring_flow_updates` → `ApplicationPipelineIntegrationTest`, `JdShareOnScreeningSelectedTest` | B (notifications) |
| GET `/{id}/actions`, `/{id}/timeline` | detail | `/applications/{id}/actions`, `/timeline` | COMPLETE (moved) | — | `candidate.view` | — | — |
| POST `/{id}/send-to-hiring-manager`, `/{id}/hm-review` | via actions | transition graph (`HIRING_MANAGER_REVIEW`) | COMPLETE | — | `candidate.screen`, `candidate.hm_review` | `test_hm_handoff_single_source` → `HiringManagerDecisionAuthorizationTest` | — |
| GET `/{id}/timeline-stage` | — | none | DEAD/UNUSED | no consumer | — | — | E |
| *(not in Python)* CSV import of candidates | — | none | n/a | **Never existed.** New feature only if requested. | — | — | decision E |

### 3.5 `jobs.py` (prefix `/jobs`) and `analytics.py` → Job Service

| Python route | Consumers | Java | Status | Notes | Action |
|---|---|---|---|---|---|
| GET `""`, GET `/{id}`, `/{id}/role`, `/{id}/report` | Requirements, reports | `JobController` | COMPLETE | Java uses UUID ids. `STAFF_ONLY`. (`JobControllerTest`, `JobReportTest`) | — |
| POST `""`, PUT `/{id}`, PATCH `/{id}/status`, DELETE `/{id}` | RequirementForm | same | COMPLETE | `job.manage`. Java adds `reopen`, `recruiters`, `versions` and `approval-history`. (`JobConcurrentStatusIntegrationTest`) | — |
| POST `/{id}/submit-for-approval`, `/approve`, `/request-changes` | — | none | DEAD/UNUSED | Replaced by design: no approval step (`test_job_approve_permission` has no Java counterpart, by design) | E |
| GET `/{id}/distributions` | Requirements | same | COMPLETE | — | — |
| POST `/{id}/distributions/publish`, `/withdraw` | Requirements | same | **PARTIAL** | Python called `LinkedInIntegrationService` for `LINKEDIN`. **Java marks it `PUBLISHED` with URL `/careers/jobs/{id}` and calls nothing.** HAN_CAREERS is published in the Java database, but the careers site reads legacy. | B (honest status now; LinkedIn deferred) |
| GET `/analytics/requirements-report` | Reports | `AnalyticsController` | COMPLETE | `analytics.view`, not candidates (`RequirementsReportServiceTest`) | — |
| GET `/analytics/overview` | `Analytics.jsx` | none | **MISSING** | `ENDPOINT_NOT_MIGRATED` | A (compose client-side) |

### 3.6 `interviews.py` (prefix `/interviews`) → Interview Service

| Python route | Consumers | Java | Status | Notes |
|---|---|---|---|---|
| GET `""`, GET `/{id}` | Calendar, MyInterviews | same | COMPLETE | `interview.schedule` or `interview.feedback` |
| POST `""` | ScheduleInterview | same | COMPLETE | Java also requires `candidate.view`. Scheduled email sent. (`test_interview_round_eligibility` → `InterviewSchedulingConsistencyTest`) |
| DELETE `/{id}` | Calendar | same | **PARTIAL** | **No cancellation email** (Python `interview_cancelled_email`) |
| *(Java only)* reschedule, feedback CRUD, `my-interviews/by-application` | — | new | — | `InterviewFeedbackIntegrationTest` |

### 3.7 `logistics.py` and `jd_confirmation.py` (public, token) → Application Service

| Python route | Consumers | Java | Status | Notes | Action |
|---|---|---|---|---|---|
| GET, POST `/application-logistics/{token}` | `pages/public/LogisticsForm.jsx` (`/#/apply/logistics`) | `LogisticsController` | **PARTIAL** | The endpoints are correct (`PublicTokenService`, `LogisticsSubmitRequestTest`). **No production code issues the token or emails the link.** Python sent `logistics_form_email` on entering SCREENING SELECTED and alerted the recruiter on submit. | B |
| GET, POST `/jd-confirmation/{token}` | — | replaced by `POST /applications/my-applications/{id}/jd-confirmation` (portal) | DEAD/UNUSED | The gateway still routes `/api/v1/jd-confirmation/**` to Application Service, which has no handler. This is a dead route. | E (remove route at cutover) |

### 3.8 `offers.py` (prefix `/offers`) → Offer Service

| Python route | Consumers | Java | Status | Contract / rules | AuthZ / tenant | Deps | Tests (Py → Java) | Action |
|---|---|---|---|---|---|---|---|---|
| GET `""` (`candidate_id`, `status`, paged) | `offerApi.listOffers` (camelCase); **`RateCardModal` (`?candidate_id=`)** | `GET /offers?candidateId=` | **COMPLETE** (Batch 2) | Python status was `"Accepted"`; Java is `ACCEPTED`. Fixed in Batch 2: `RateCardModal` calls `listCandidateOffers` (`GET /offers?candidateId=`) and compares `status === "ACCEPTED"`. | view or manage | — | `test_offer_candidate_sync` → `OfferControllerIntegrationTest` | A (frontend fix) |
| GET `/{id}` | `offerApi` | `GET /offers/{uuid}` | COMPLETE | int → UUID | view or manage | — | → `OfferSecurityIntegrationTest` | — |
| POST `""` | `offerApi.createOffer` (`X-Offer-Api: java`) | same | COMPLETE | Application-scoped; one pending offer per application (`V2`) | `offer.manage` + `candidate.view` | snapshots from Candidate, Job and Application | `test_offer_eligibility` → `OfferWorkflowDownstreamTest` | — |
| PATCH `/{id}/status` | — | withdraw + candidate respond | DEAD/UNUSED | Staff can no longer set Accepted or Declined by hand | — | — | — | decision D |
| GET `/employment-types` | `MakeOfferModal`, `OnboardModal` (**both unmounted**) | `OfferController.employmentTypes` (Batch 2): Java value, HRMS label, category | **COMPLETE** (branch) | Python returned HRMS spelling. Java `EmploymentType` differs (decision A), so each value carries its HRMS label. The gateway routes `GET /api/v1/offers/employment-types` to Offer Service by exact path. | — | — | `test_onboard_employment_type` → none | A |
| POST `/{id}/onboard` | `OnboardModal` (**unmounted**) | none (a UUID path reaches Offer Service, which has no handler) | **MISSING** | See W11 and §4 | `offer.manage` | HRMS, Freelancer Portal, rate card, KYC | `test_hire_handoff`, `test_handoff_failure_persists`, `test_onboard_requires_rate_card`, `test_onboarded_status_is_earned` → none | B |
| GET `/public/review`, POST `/public/respond` | `offerApi.getPublicOfferReview` used only by `pages/public/OfferReview.jsx`, which is **lazily imported but never routed** | `PublicOfferController` | **PARTIAL** | The Java backend is complete. The frontend route `/offers/review` redirects to the login-gated dashboard and discards `?token=`. Notification `OFFER_REVIEW_LINK` still emails `/offers/review?token=…` (`OfferReviewUrlPolicy.DEFAULT_PATH`). Expiry, `jti` revocation, replay rejection and redaction exist; **there is no per-IP rate limit** in Offer Service or the gateway (Python had `public_form_rate_limit`). | public token, `jti` revocation | notification outbox | → `PublicOfferIntegrationTest`, `PublicOfferTokenServiceTest` | F decided: Batch 4 |

### 3.9 `rate_cards.py` (`/rate-cards`, staff; `/rate-card-response`, public) → Offer Service (staff side)

**Batch 2 (branch `feature/offer-rate-cards`, 2026-10-29):** the ten staff routes below are implemented in Offer Service (`RateCardController`, `RateCardService`, `V8__create_rate_cards.sql`) and routed by the gateway; `send` changes state only (no email, no pipeline status). The three `/rate-card-response` rows stay **MISSING** in Java and on the legacy proxy until Batch 4. Owner: **Offer Service** (B). See [JAVA_SERVICE_BOUNDARIES.md §3.1](JAVA_SERVICE_BOUNDARIES.md).

Correction, verified in the legacy code: `active_for_candidate` (`repositories/rate_card.py`) counts **ACCEPTED** as live too, so legacy allowed exactly one binding card per candidate. V8 followed that. **Deliberate divergence (2026-10-30, V9):** Java now allows one live card per offer and one card under negotiation (DRAFT, SENT, REVISION_REQUESTED) per candidate, so a re-hired candidate can get a card under the new accepted offer. The wording below is superseded on this point.

| Python route | Consumers | Python rules to carry over | AuthZ | Python tests |
|---|---|---|---|---|
| GET `/billing-types?employment_type=` | — | Closed set `HOURLY, DAILY, WEEKLY, MONTHLY, FIXED`. Freelance → `HOURLY, DAILY, WEEKLY, FIXED`. Payroll → `MONTHLY, FIXED`. Unspecified → all. | ratecard view or manage, or `offer.manage` | `test_rate_card_offer_binding` |
| GET `/card-rules` | `RateCardModal`, `MakeOfferModal` | `{employment_types, auto_invoiceable:[HOURLY], cap_required_for, by_employment_type{category,billing_types}}` | same | — |
| GET `""` (`candidate_id`, `status`, paged) | `RateCardModal` (reads `.data` as an array; Python returned `{items,…}`, a latent legacy bug) | Unknown status → 422 | ratecard view or manage | — |
| GET `/{id}` | — | 404 | same | — |
| POST `""` | `RateCardModal` | Candidate exists. **The offer belongs to the candidate and is ACCEPTED.** One live card (DRAFT, SENT or REVISION_REQUESTED) per candidate, else 409. Basis valid for the category. `max_hours` required for freelance time bases and forbidden otherwise. `end_date >= start_date`. `rate > 0`, `NUMERIC(12,2)`. Currency upper-cased. Role and project default from the candidate or offer. Activity log entry. | `ratecard.manage` | `test_rate_card_offer_binding` |
| PUT `/{id}` | `RateCardModal` | Only in DRAFT or REVISION_REQUESTED, else 409 | manage | — |
| POST `/{id}/send` | `RateCardModal` | DRAFT or REVISION_REQUESTED → SENT. A reissue bumps the version and clears `revision_notes`. **Candidate → `RATE_CARD_SENT`** (Batch 3: `RateCardSent` through the outbox, first send per offer only). Emails a signed link `#/rate-card/{token}` (Batch 4). | manage | — |
| POST `/{id}/withdraw` | `RateCardModal` | Reason 1–2000 characters. Sets `superseded_at`. | manage | — |
| POST `/{id}/accept-on-behalf` | `RateCardModal` | SENT → ACCEPTED. **Re-checks that the offer is ACCEPTED.** **Candidate → `RATE_CARD_ACCEPTED`** (Batch 3: `RateCardAccepted`, `actorType` CANDIDATE). | manage | — |
| POST `/{id}/request-revision-on-behalf` | `RateCardModal` | SENT → REVISION_REQUESTED, notes 1–2000 characters | manage | — |
| GET `/rate-card-response/{token}` | `RateCardReview.jsx` (**not routed**) | Redacts `created_by`, `offer_id`, `job_id`, `superseded_at`, `notes` | signed token + rate limit | — |
| POST `/rate-card-response/{token}/accept` | same | Replay guard: already ACCEPTED or WITHDRAWN → 422 | token | — |
| POST `/rate-card-response/{token}/request-revision` | same | Notes required | token | — |

Database (Python `20260730_0006`, `20260806_0010`, `20260826_1700`): `rate_cards` with `candidate_id` FK, nullable `offer_id` (required for new rows), `rate NUMERIC(12,2)`, version, lifecycle timestamps, and indexes `(candidate_id,status)` and `(status,created_at)`. **Python stores no tenant column. Java must add `tenant_id`.**

### 3.10 `careers.py` (public) → none (legacy proxy)

| Python route | Consumers | Status | Rules | Action |
|---|---|---|---|---|
| GET `/careers/jobs` (page, size ≤100) | `CandidatePortal.jsx`, which **is inside the staff `RequireAuth` shell** (a staff preview, not a public site) | **MISSING** | Published HAN_CAREERS jobs only | B (Job Service) |
| POST `/careers/apply` | `ApplyModal.jsx` | **MISSING** | 15/min per IP. CAPTCHA (hCaptcha, reCAPTCHA or Turnstile), off by default and fail-closed once enabled. Find or create the candidate. Duplicate application guard. Résumé. `application_received_email`. | B (Application Service orchestrates Candidate and Document) |

### 3.11 Cross-cutting routers

| Python route | Consumers | Status | Python behaviour | Action |
|---|---|---|---|---|
| GET `/audit?entity_type&limit≤500` | `Audit.jsx` (`audit.view`) | **MISSING** | One `activity` table written by every service | C (audit-service), interim A |
| GET `/settings` | `Settings.jsx` | **MISSING** | `settings.json` on disk (careers URL and status, CAPTCHA) plus LinkedIn status computed from configuration and the last distribution | B (Job Service) |
| POST `/settings` | `Settings.jsx` | **MISSING** | `user.manage` | B |
| GET `/search?q=` | `SearchModal.jsx` | **MISSING** | 5 candidates + 5 jobs + 5 users, ILIKE | A (frontend composition) |
| GET `/dashboard/overview` | — (replaced) | COMPLETE | Composed in `lib/dashboardOverview.js` | — |
| GET `/system/version` | — | DEAD/UNUSED | Static JSON. Java uses actuator on the management port. | E |

### 3.12 `ai.py` (prefix `/ai`, `ai_rate_limit`) → none

POST `/parse-resume`, `/match`, `/match-batch`, `/questions`, `/market-salary`. Consumers: `CandidateForm`, `ProfileAnalysis`, `JobDetailModal`, `SalaryModal`. All **DEFERRED**: they depend on an LLM provider, its keys and its cost. They currently get `ENDPOINT_NOT_MIGRATED`. Action: E now, C when scoped.

### 3.13 `kyc.py` (`/candidates/{id}/kyc`, `/kyc`, `/kyc-response`) → none

Staff: GET, POST `/resend`, `/approve`, `/interview-photo`, `/reject`. Queue: GET `/kyc`. Public: GET `/{token}`, POST `/{token}/email/otp`, `/email/verify`, `/mobile/otp`, `/mobile/verify`, `/selfie`.

All **DEFERRED**: SMS provider, face-match provider, biometric photos, migrations `20260915_1000`–`1200`. The only consumer is a static block in `CandidateApplicationDetail.jsx`. The business coupling is that Python `OfferService.onboard` **refuses Freelancer onboarding unless KYC = Approved**, and the Freelancer Portal intake assumes it was verified. That makes KYC a blocker for W11's Freelancer path only (decision B).

### 3.14 `integrations/linkedin.py` (`/integrations/linkedin/applications/webhook`)

GET (verification) and POST (Apply Connect application): **DEFERRED**. LinkedIn credentials, organisation URN and webhook URL are needed. No frontend consumer. It shares the intake path with careers apply.

---

## 4. Hire handoff contract (needed for W11)

| | HRMS | Freelancer Portal (verified in its source) |
|---|---|---|
| Endpoint | `POST {HRMS_BASE_URL}/api/intake/employees` | `POST {FREELANCER_BASE_URL}/intake/freelancers` |
| Auth | `X-Service-Token` (shared secret) | `X-Service-Token`, constant-time compare, **503 if unset on the Portal**, 401 on mismatch, 30/min |
| Body | `source_ref`, `name`, `email`, `phone`, `designation`, `employment_type`, `location`, `salary`, `ats_offer_id`, `ats_job_id`. **No `rate_card` key** (HRMS uses `extra="forbid"`). | `source_ref`, `name`, `email`, `skills`, `ats_offer_id`, `ats_job_id`, `rate_card{ats_rate_card_id, ats_version, role, project, billing_type, currency, rate, start_date, end_date, max_hours}`, `kyc{…}` |
| Response | (not available) | **Raw body**, not the ATS envelope: `{created, user_id, detail}` 200; `{error}` 422 / 409 (email belongs to another user) / 500 |
| Idempotency | on `source_ref` | on `source_ref` (returns `created:false`) |
| Preconditions (ATS side) | offer ACCEPTED; live rate card ACCEPTED and bound to this offer; employment type canonical | the same, plus **KYC Approved** |

The Java offer `id` is a UUID, so `ats_offer_id` changes type from int to string. **That is a consumer-first contract change.** Under decision H, the handoff is not implemented until both peers confirm that they accept a UUID string. Under decision B, the Freelancer column applies only after KYC is implemented and verified ("Later" in the plan). Batch 5 implements the HRMS column only.

---

## 5. Data and schema dependencies

- Each Java service owns one database (`k8s/base/postgres/initdb/10-create-service-databases.sh`). No Java service reads `legacy_db`.
- Identifier types changed: jobs, applications and offers are UUIDs in Java and were integers in Python. Candidates are still `INTEGER`. Rate cards, the handoff payload and any legacy ETL must map them.
- Python tables with **no Java owner yet**: `rate_cards`, `candidate_kyc` (and OTP and face-match columns), `activity` (audit), `job_distributions` LinkedIn sync fields (Java has the rows but no sync), `settings.json` (not a table), `sessions` (replaced by Java refresh tokens).
- Python columns with no Java counterpart: `offers.handoff_target`, `handoff_status`, `handoff_error` and related (`20260720_0005`); `offers.employment_type` uses HRMS spelling.

## 6. Duplicated or obsolete routes

| Item | Where | Recommendation |
|---|---|---|
| `/api/v1/jd-confirmation/**` → Application Service (no handler) | gateway | Remove at cutover |
| Legacy proxy for `/rate-card-response/**` while the frontend page is unrouted | gateway, `RateCardReview.jsx` | Batch 4 adds Java public endpoints at `/api/v1/rate-cards/public/**` (no path collision) and routes the page to them. The legacy route is removed only at the Batch 10 cutover. |
| `MakeOfferModal.jsx` (unmounted; superseded by `offerApi.createOffer`) | frontend | Retire after confirming no usage (a file delete needs approval) |
| `OnboardModal.jsx` (unmounted) | frontend | Mount in Batch 5 (HRMS only; Freelancer and Temporary shown disabled) |
| `OfferReview.jsx` lazy-imported but never routed, and `/offers/review` redirect | frontend | Decision F: route it in Batch 4 and add the missing public-endpoint rate limit |
| Three email paths: Auth Service and Interview Service send through their own `JavaMailSender`; Offer Service and Auth activation go through Notification Service | services | Converge new email on Notification Service. Leave existing direct senders until a separate change. |
| Java `LINKEDIN` distribution "PUBLISHED" without an integration | Job Service | Report it as `NOT_CONNECTED` or refuse until LinkedIn is implemented |
