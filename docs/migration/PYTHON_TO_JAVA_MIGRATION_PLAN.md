# Python → Java migration plan

Branch `feature/set-up-Kubernetes` · audit 2026-10-20 · decisions recorded 2026-10-20 · **plan for review: no batch has started**

Inputs:
- [PYTHON_TO_JAVA_PARITY.md](PYTHON_TO_JAVA_PARITY.md): what is missing.
- [JAVA_SERVICE_BOUNDARIES.md](JAVA_SERVICE_BOUNDARIES.md): where it goes, and **§4, the decision record A–H**.

Batch numbers (0–10, then "Later") are the same in all three documents.

## Ground rules for every batch

- The Python backend is untouched and stays the fallback. **No gateway route moves off legacy until** the Java replacement has passed its tests, the Batch 10 gates (decision G) are met, **and** that specific cutover is explicitly approved. Feature batches add Java routes **next to** legacy ones and never replace them.
- Flyway migrations are additive only (new tables, nullable columns, widened CHECK constraints). Nothing is dropped or renamed while legacy is the fallback. They run only through a service's normal startup against local or test databases, never against live databases. The version numbers named below (Offer V7–V10, Job V16–V17, Application V13) are **indicative**, based on the latest existing versions (Offer V6, Job V15, Application V12). Batches that run in parallel take the next free number at implementation time.
- Every new staff endpoint has a `@PreAuthorize`. Tenant comes from `TenantResolver`, and every repository query is tenant-scoped. Internal endpoints use service tokens and stay blocked at the edge (`/internal/**`).
- **Public token pages (decision F)** are limited to offer review, rate-card review and the existing logistics form (see open question Q3). Every public token endpoint has expiry, `jti` revocation, replay protection, response redaction and a per-IP rate limit. All other candidate data stays behind candidate-portal authorization (`candidate_portal.view` plus an ownership check).
- Every batch ships with these tests: unit, controller security (401, 403 per permission), Postgres integration (Testcontainers, as the existing `*PostgresIntegrationTest`), cross-tenant 404, contract (the response shape the frontend reads), gateway routing (where routes are added), and frontend unit (`vitest`).
- Docker Compose is not changed. k8s manifests are edited only where a batch needs new config, by Secret *reference*, and are not applied.

## Batch overview

| # | Batch | Services | Depends on | Parallel with |
|---|---|---|---|---|
| 0 | Decision record (done) and open external confirmations (H, Q1–Q6) | — | — | — |
| 1 | Small contract fixes | candidate, frontend | — | 2, 6 |
| 2 | Rate cards, staff side + employment-type vocabulary (A) | offer, job, gateway, frontend | — | 1, 6 |
| 3 | Rate-card pipeline outcomes | application, offer | 2 | 6 |
| 4 | Public token review pages: offers and rate cards (F) | offer, notification, gateway, frontend | 2, 3 | 6 |
| 5 | Hire handoff, **HRMS path only** | offer, application, k8s config, frontend | 2–4, **H confirmed by both consumers**, Q1 | 6 |
| 6 | Careers in Java and honest job distribution | job, application, candidate, document, gateway | Q4 | 1–5 |
| 7 | Workflow notifications | notification, application, interview | 3, 6, Q3 | 8 |
| 8 | Settings, global search, analytics overview (+ optional interim pipeline-activity view, C) | job, application, frontend | 6 | 7 |
| 9 | Audit service (C) | new audit-service, producers | — | 7, 8 |
| 10 | Legacy data migration and cutover (G) | migration job, gateway | 1–9 for the routes being cut over, Q5 | — |
| Later | KYC service **and the Freelancer handoff path** (B); AI service; LinkedIn integration; CSV candidate import (E) | — | B, H, scoping | — |

---

## Batch 0: Decisions and external confirmations

- **Decided** (record: [JAVA_SERVICE_BOUNDARIES §4](JAVA_SERVICE_BOUNDARIES.md#4-decision-record)): A, B, C, D, E, F, G. H is decided as a *gate* but is still pending external confirmation.
- **Before Batch 5 can start:** written confirmation from the **HRMS and Freelancer Portal owners** that `ats_offer_id` accepts a UUID string (H). The Freelancer Portal's `intake_service` stores no `ats_offer_id` today and reads only `source_ref`, `name`, `email` and `skills`, but confirmation is still required. The HRMS contract is not available locally.
- **Open questions** Q1–Q6 are listed at the end of this document.

## Batch 1: Small contract fixes (A)

> **Status (2026-10-30): implemented on branch `feature/candidate-batch-1-contract-fixes` (based on Batch 2, `3d44da9`); not merged or deployed.** The candidate-service messages and transfer statuses are done; their tests pass. The `RateCardModal` offer lookup was already done in Batch 2. Transfer statuses as decided: same recruiter 400; no candidates for the source recruiter, or ids none of which it owns, 404 `NO_CANDIDATES_TO_TRANSFER`; `ids: []` moves nothing; `null` moves all. See [PYTHON_TO_JAVA_PARITY.md](PYTHON_TO_JAVA_PARITY.md) for the one deliberate divergence from legacy (`ids: []`).

- **Endpoints:** `POST /api/v1/candidates/bulk` and `/transfer` (Candidate Service). Frontend `RateCardModal` offer lookup.
- **Java:** return `ApiResponse.ok("N candidate(s) updated", result)` and `ApiResponse.ok("Transferred N candidate(s) from X to Y", result)`. Confirm and document the HTTP status of `InvalidRecruiterTransferException` (Python returned 404 when nothing matched).
- **Frontend:** `RateCardModal` calls `offerApi.listOffers({candidateId})` and compares `status === "ACCEPTED"`. The modal still gets `ENDPOINT_NOT_MIGRATED` for `/rate-cards` until Batch 2; this change only removes the offer-lookup error.
- **Database / gateway:** none.
- **Tests:** controller tests assert `message`; the frontend bulk toast never shows "undefined".
- **Acceptance:** bulk assign shows "N candidate(s) updated"; transfer shows the count.
- **Rollback:** revert the change. No data effects.

## Batch 2: Rate cards, staff side, plus the employment-type vocabulary (B, offer-service; A, job-service)

> **Status (2026-10-29): implemented on branch `feature/offer-rate-cards`; not merged or deployed.** Decisions taken while implementing, for review:
> - Uniqueness (decided 2026-10-30, `V9__split_rate_card_uniqueness.sql`): **one live card per offer** (DRAFT, SENT, REVISION_REQUESTED, ACCEPTED) and **one card under negotiation per candidate** (DRAFT, SENT, REVISION_REQUESTED) across offers. This replaces V8's candidate-wide index, which counted ACCEPTED as legacy `active_for_candidate` did. A candidate re-hired under a new accepted offer can now get a new card once the earlier one is ACCEPTED or WITHDRAWN. A violation of either index is 409 `DUPLICATE_RATE_CARD`.
> - A card's employment type **must equal its offer's** (400 `EMPLOYMENT_TYPE_MISMATCH` otherwise); it defaults to the offer's when omitted, as does the currency. The offer's type routes the handoff, so one hire cannot carry two answers.
> - Card visibility follows offers: HR_MANAGER, MANAGEMENT and SYSTEM_ADMIN see the tenant; anyone else sees cards they raised or cards under offers they raised. A card may only be raised under an offer the caller can see. Anything else is 404 (cards) or 422 (the offer in a create body).
> - The "activity record for each action" is the new append-only `rate_card_events` table in `offer_db`, until an audit service exists.

- **Employment types (decision A):**
  - Add `CONSULTANT` to the enums in Offer Service and Job Service.
  - Widen the CHECK constraints: Offer Service `V7__add_consultant_employment_type.sql`; Job Service `V16__add_consultant_employment_type.sql`.
  - Add one shared boundary mapping in Offer Service, `EmploymentTypes.toHrms`:

    | Java value | HRMS value |
    |---|---|
    | `FULL_TIME` | Full Time |
    | `PART_TIME` | Part Time |
    | `CONTRACT` | Contract |
    | `CONSULTANT` | Consultant |
    | `INTERNSHIP` | Intern |
    | `FREELANCER` | Freelancer |
    | `TEMPORARY` | **no mapping**: rejected at onboarding (Batch 5) until Q1 is answered |

  - **Compatibility:** widening a CHECK is backward compatible. Existing rows are unaffected. Job Service's `contractDurationMonths` rule (CONTRACT or INTERNSHIP only) is unchanged; whether CONSULTANT allows a duration is open question Q2. The default is no.
- **Endpoints (new):** `GET /api/v1/rate-cards/card-rules`, `GET /billing-types`, `GET /api/v1/rate-cards?candidateId&status&page&size`, `GET /{id}`, `POST`, `PUT /{id}`, `POST /{id}/send|withdraw|accept-on-behalf|request-revision-on-behalf`, `GET /api/v1/offers/employment-types` (returns the Java value and the HRMS label).
- **Java:** `RateCardRules` (category derived through the mapping above, with `FREELANCER` as freelance and everything else as payroll; bases; cap rule; transitions; editable states). `RateCard` entity and repository. `RateCardService`:
  - The offer is in the same tenant, belongs to the same candidate, and is `ACCEPTED`.
  - One live card per candidate, otherwise 409.
  - Edits only in DRAFT or REVISION_REQUESTED.
  - A reissue bumps the version.
  - Accept re-checks the offer.
  - An activity record is written for each action.

  **`send` changes state only in this batch.** It moves the card to SENT with no email and no outcome event; the candidate email comes in Batch 4 and the pipeline status in Batch 3. Until then, staff record the candidate's answer with accept-on-behalf or request-revision-on-behalf.
- **Database:** `V8__create_rate_cards.sql` in `offer_db`.
  - Columns: `id UUID`, `tenant_id NOT NULL`, `offer_id UUID NOT NULL FK offers(id)`, `application_id`, `candidate_id`, `job_id`, `role`, `project`, `employment_type`, `billing_type`, `currency CHAR(3)`, `rate NUMERIC(12,2) CHECK > 0`, `start_date`, `end_date CHECK >= start`, `max_hours CHECK > 0`, `status` CHECK, `version`, created-by id and name, `sent_at`, `accepted_at`, `revision_notes`, `withdrawn_reason`, `superseded_at`, `notes`, timestamps.
  - Partial unique index on `(tenant_id, candidate_id) WHERE status IN ('DRAFT','SENT','REVISION_REQUESTED')`.
  - Legacy rate cards stay in `legacy_db` until Batch 10.
- **Gateway:** add `path("/api/v1/rate-cards/**")` and `GET("/api/v1/offers/employment-types")` to the offer route, with routing tests in the style of `OfferRoutingIntegrationTest`. The legacy `/rate-card-response/**` route is **not touched**.
- **Frontend:** `RateCardModal` reads the Java envelope (`data.items`) and the camelCase fields. Employment-type options come from `card-rules`.
- **Security:** `ratecard.view` or `ratecard.manage`; `offer.manage` may read the rules. Cross-tenant ids return 404. Candidates get 403 on every staff route.
- **Tests:**
  - Unit: the rules matrix (category × basis × cap, including CONSULTANT as payroll), the transition table, and the mapping table (TEMPORARY has no HRMS value).
  - Integration: offer not accepted, or another candidate's offer, gives 422. A second live card gives 409. Editing after SENT gives 409. Accepting after the offer is withdrawn gives 422. A reissue gives version 2. Cross-tenant gives 404.
  - Migrations: Job Service accepts a CONSULTANT job; existing rows still validate.
- **Acceptance:** on a local stack with no legacy backend running, a recruiter with `ratecard.manage` creates, edits, sends (state only), records acceptance and withdraws a card for a candidate with an ACCEPTED Java offer.
- **Rollback:** remove the two gateway predicates, so the modal returns to today's `ENDPOINT_NOT_MIGRATED`. Cards already created stay in `offer_db`, unused. The migrations stay, because they are additive: the widened CHECK and the new table are harmless.

## Batch 3: Rate-card pipeline outcomes (A, application-service; B, offer-service)

> **Status (2026-10-30): implemented on branch `feature/rate-card-pipeline-outcomes` (based on `3588bda`); not merged or deployed.** What was built, and where it differs from the plan below:
> - **Intake:** a new `POST /internal/v1/applications/{id}/hiring-outcome` (scope `application.hiring-outcome:write`), separate from `offer-outcome`, which is unchanged. Body: `eventId, eventType (RateCardSent|RateCardAccepted), eventVersion 1, offerId, rateCardId, cardVersion, candidateId, jobId, actorType, occurredAt`. No rate, currency or notes. `actorType` is `STAFF` for a send, `CANDIDATE` for an acceptance (also when staff record it on the candidate's behalf).
> - **Rules:** system-only `ratecard.send` (`OFFER_ACCEPTED → RATE_CARD_SENT`) and `ratecard.accept` (`RATE_CARD_SENT → RATE_CARD_ACCEPTED`). A staff PATCH to either status, or either action, is **400** (the existing system-only convention, as for `offer.accept`), **not the 403 written below**. Revision requests and withdrawals change nothing: a withdrawn, sent card leaves the application at `RATE_CARD_SENT`, as in legacy.
> - **Idempotency:** the same `eventId` again is `alreadyApplied` with no new history row; an `eventId` already used for the other milestone or another application is 409 `EVENT_ID_CONFLICT`; a milestone the application has reached or passed is `alreadyApplied` (never backwards, so a late send after the acceptance is 200). An acceptance before its send is 409 `RATE_CARD_NOT_SENT`, the one retryable 409.
> - **Outbox (Offer Service `V10__allow_rate_card_outcome_events.sql`):** widens `ck_offer_outbox_event_type` (the plan's "Database: none" did not hold) and adds a partial index for per-application ordering. `uq_offer_outbox_offer_event_type` is kept, so only the **first** send under an offer writes `RateCardSent` (insert-if-absent); a reissue, or a new card after a withdrawal, writes none. **Known limitation:** if that first `RateCardSent` row ends FAILED, a later send cannot re-emit it; it needs a manual replay. `RateCardAccepted` is a plain insert: one per offer (one live card per offer, V9).
> - **Ordering:** the relay delivers each application's events in order: a row is not claimed while an older PENDING row of the same application exists (in flight, in back-off or held by the switch below). Other applications are not held up. "Older" is `offer_outbox.seq` (also in V10), never the application clock: an insert trigger takes a transaction-scoped advisory lock on the application before drawing from a `CACHE 1` sequence, so for one application seq order is commit order even with skewed Offer Service clocks. This ordering applies to the existing offer events (`OfferAccepted`, `OfferDeclined`) as well as the rate-card events: an offer event still being retried holds back later events of the same application.
> - **Rollback:** set `OFFER_OUTBOX_RELAY_RATE_CARD_EVENTS_ENABLED=false` (`offer.outbox.relay.rate-card-events-enabled`). Rate-card rows then stay PENDING, untouched, and offer outcomes keep flowing; switch it back on to deliver them in order. The statuses stay valid enum values.
> - **Reporting:** `RATE_CARD_SENT` and `RATE_CARD_ACCEPTED` now count as filled, and `RATE_CARD_SENT` as progressed, so a seat stays filled through the rate-card stage (Python's `POSITION_CLOSING_STATUSES` intent).
> - **Unchanged:** the candidate portal still maps `RATE_CARD_SENT` to *Action required* (the candidate's email and review page are Batch 4); gateway, frontend and job-service.

- **Application Service:** system-only transition rules `OFFER_ACCEPTED → RATE_CARD_SENT → RATE_CARD_ACCEPTED`. A revision leaves the application in `RATE_CARD_SENT`. Extend the internal outcome intake (widen `OfferOutcomeRequest.eventType` with `RateCardSent` and `RateCardAccepted`, or add `POST /internal/v1/applications/{id}/hiring-outcome`), idempotent on `eventId` and authenticated by the Offer Service token.
  - **Handoff events (`ON_BOARDED`, `MOVED_TO_*`) are *not* added here.** They arrive with Batch 5, so no unreachable rules are shipped before H is confirmed.
- **Offer Service:** rate-card send and accept write outcome rows to the existing `offer_outbox`, relayed by `OfferOutcomeRelay`. From this batch on, `send` also emits `RateCardSent`.
- **Database:** none, unless event types are constrained by a CHECK (then a widening migration).
- **Risk:** `PipelineOutcome` already counts `RATE_CARD_ACCEPTED` as positive. Verify that job-report counts don't double-count.
- **Tests:** replay is a no-op; out-of-order arrival is rejected; a wrong service token gives 401; a staff PATCH to these statuses gives 403.
- **Acceptance:** send and accept move the application timeline to "Rate card sent" and then "Rate card accepted".
- **Rollback:** disable the relay for the rate-card event types (feature flag). Rows stay queued, and the statuses remain valid enum values.

## Batch 4: Public token review pages for offers and rate cards (decision F)

- **Offers (fixes W8):** the backend is already done (`PublicOfferController`, expiry, `jti` revocation, replay rejection, redacted `PublicOfferReviewResponse`).
  - Route `pages/public/OfferReview.jsx` at `/#/offers/review` in place of the current `<Navigate to="/candidate/dashboard">`, so the emailed `OFFER_REVIEW_LINK` works again.
  - Add the missing **per-IP rate limit** on `/api/v1/offers/public/**`. Neither Offer Service nor the gateway has one today.
- **Rate cards:**
  - Offer Service issues a signed token on each send. A new ref table, `V9__create_rate_card_review_link_refs.sql`, mirrors `offer_review_link_refs`: it stores the `jti` only, and a withdraw or reissue revokes the old token.
  - Public endpoints are `GET /api/v1/rate-cards/public/review?token=` and `POST /api/v1/rate-cards/public/respond` (`{token, decision: ACCEPT|REQUEST_REVISION, notes}`).
    - They redact `createdBy`, `offerId`, `jobId`, `supersededAt` and `notes`.
    - A replay (already ACCEPTED or WITHDRAWN) gives 422, and the per-IP rate limit applies.
  - **Paths are deliberately different from legacy `/rate-card-response/**`**, so the Java and legacy routes coexist without a gateway predicate collision. They are already covered by the Batch 2 `/rate-cards/**` route. Their `SecurityConfig` permits exactly these two paths, as for offers.
  - A new Notification Service type, `RATE_CARD_REVIEW_LINK`, with a template and a `SecureLinkRule` policy for path `/rate-cards/review`. Offer Service writes it to its notification outbox on send.
  - The frontend routes `pages/public/RateCardReview.jsx` at `/#/rate-cards/review?token=` and switches it from `candidateApi` (`/rate-card-response`) to the new Java endpoints.
- **Portal boundary:** neither page exposes anything beyond the redacted review DTO. Candidate portal routes are unchanged.
- **Tests:** a tampered, expired, revoked or reissued token is rejected (the old one after a reissue); field redaction; replay gives 422; the rate limit gives 429; the notification outbox is written in the same transaction as the send (`OfferReviewLinkNotificationIntegrationTest` pattern); frontend route tests for both pages.
- **Acceptance:** an emailed offer link and an emailed rate-card link each open their public page without login. Accept and revise work once, and replay is refused.
- **Rollback:**
  - Offers: restore the redirect, which takes us back to today's behaviour.
  - Rate cards: disable `RATE_CARD_REVIEW_LINK` producer rows and remove the frontend route. Staff on-behalf actions keep working.
  - The legacy `/rate-card-response/**` route is untouched throughout.

## Batch 5: Hire handoff, HRMS path only (B, offer-service)

**Gate:** do not start until **both** HRMS and Freelancer Portal owners confirm that `ats_offer_id` accepts a UUID string (H). Freelancer onboarding stays blocked by decision B.

- **Endpoint:** `POST /api/v1/offers/{uuid}/onboard` `{employmentType?}`, requiring `offer.manage`.
- **Java:** `OfferOnboardingService` resolves the employment type from, in order, the request, the offer, then the job's type.
  - The resolved type must have an HRMS mapping. `TEMPORARY` gives **422** "no HRMS mapping confirmed".
  - The offer must be ACCEPTED, and the live rate card ACCEPTED and bound to this offer.
  - **`FREELANCER` gives 422** "Freelancer onboarding requires verified KYC, which is not yet available". No Freelancer Portal call is made and no handoff row is written.
  - Every other type is sent to HRMS. `HrmsHandoffClient` is a RestClient with a timeout and correlation id, and never logs the body. It fails closed if the token or URL is missing, and requires HTTPS under the production profile.
  - The HRMS payload follows [PARITY §4](PYTHON_TO_JAVA_PARITY.md#4-hire-handoff-contract-needed-for-w11), with **no `rate_card` key**, `ats_offer_id` as a UUID string and the HRMS employment-type label.
  - The outcome is persisted even on failure and can be retried.
- **Application Service:** system rules `RATE_CARD_ACCEPTED → ON_BOARDED → MOVED_TO_HRMS`, with no backward moves after `MOVED_TO_*`. Intake event `HireHandedOff` (target `hrms`), delivered through Offer Service's outbox.
- **Database:** `V10__offer_handoff.sql` adds nullable columns `handoff_target`, `handoff_status`, `handoff_reference`, `handoff_error`, `handoff_attempted_at` and `handoff_completed_at`.
- **Config and k8s (edited, not applied):** `HANDOFF_SERVICE_TOKEN` as a `secretKeyRef` to a key the operator provides (no secret values are generated), and `HRMS_BASE_URL` in a ConfigMap. Update the `k8s/tests` secret matrix to expect the key. **There is no `FREELANCER_BASE_URL` yet.**
- **Frontend:** mount `OnboardModal` on ACCEPTED offers. Remove the hard-coded fallback list, take options from `/offers/employment-types`, and show Freelancer and Temporary as disabled with the reason.
- **Tests:**
  - WireMock HRMS: 200 created, 200 replay, 409, 422, 500, timeout, and a malformed body.
  - Fail-closed config. HTTPS in production.
  - The HRMS payload has no `rate_card`. The card is bound to the offer.
  - FREELANCER gives 422 with no outbound call. TEMPORARY gives 422.
  - Re-clicking is idempotent. Cross-tenant gives 404. 403 without `offer.manage`.
- **Acceptance:** against a WireMock HRMS (or an HRMS test instance, if its owners provide one), onboarding a Full Time hire with an accepted rate card produces exactly one HRMS intake call. The application ends at `MOVED_TO_HRMS`, and a retry creates no duplicate. A Freelancer offer is refused with the KYC message.
- **Rollback:** unmount the modal. The endpoint and columns stay; they are additive and nullable. Hires already handed off **cannot be recalled** by rollback: HRMS owns them once created. A failed handoff leaves `handoff_status = failed` and nothing else.

## Batch 6: Careers in Java and honest job distribution (B, job- and application-service)

- **Endpoints:** `GET /api/v1/careers/jobs` (Job Service, public, size ≤100, jobs with an active `HAN_CAREERS` distribution, candidate-safe fields) and `POST /api/v1/careers/apply` (Application Service, public).
- **Apply rules (ported):** IP rate limit of 15/min. CAPTCHA (hCaptcha, reCAPTCHA or Turnstile), off by default and fail-closed once enabled. Find or create the candidate by email through Candidate Service. Duplicate-application guard. Résumé through Document Service (`ResumeTypeSniffer`). An "application received" notification row is queued now and delivered once Batch 7 adds the type. Response `{candidateId}`.
- **Distribution:** `publishDistributions` refuses `LINKEDIN`, or records `NOT_CONNECTED`, until the LinkedIn integration exists.
- **Gateway:** the Java routes are reachable for testing **without displacing** the legacy `/careers/**` routes: a temporary distinct prefix or a header predicate, chosen at implementation time. The switch is Batch 10.
- **Tenant for public requests:** open question Q4. **The batch cannot start until it is answered.**
- **Tests:** only published jobs are listed; paging caps; CAPTCHA (disabled passes; enabled with a bad token or unreachable provider is rejected); 429; duplicate gives 409; a bad résumé type is rejected; tenant resolution per Q4.
- **Acceptance:** a job published to HAN_CAREERS in Java is listed, and applying creates a candidate and an application visible on the Candidates page, with no legacy backend running.
- **Rollback:** the legacy routes were never moved. Remove the temporary Java route.

## Batch 7: Workflow notifications (B, notification-service and producers)

- **Notification Service** adds these types, with producer allow-lists in `ProducerContracts`:
  - `LOGISTICS_FORM_LINK`, with a secure-link policy for `/#/apply/logistics?token=` (subject to Q3).
  - `APPLICATION_STATUS_UPDATE`, in shortlisted, next round, selected and rejected variants.
  - `RECRUITER_JD_RESPONSE` and `RECRUITER_LOGISTICS_SUBMITTED`.
  - `INTERVIEW_CANCELLED`.
  - `APPLICATION_RECEIVED`.
- **Application Service:**
  - Add a notification outbox and relay, plus `V13__create_application_notification_outbox.sql`.
  - The `DomainEventLogger` listeners become outbox writers inside the transaction.
  - On entering `SCREENING_SELECTED`, issue the logistics token (`issueLogisticsToken`, uncalled today) and queue `LOGISTICS_FORM_LINK`.
  - Whether logistics must finish before `JD_SHARED` (it was a precondition in Python) is open question Q6.
- **Interview Service:** the cancel email goes through the outbox (recommended), or stays on the existing direct SMTP path.
- **Tests:** outbox rows are written in the same transaction; none is written for staff-only transitions; templates render; the allow-list rejects other producers; the logistics link round-trips (issue, then `GET /application-logistics/{token}`).
- **Acceptance:** Screening Selected sends the logistics link, and submitting it alerts the recruiter. A rejection sends the rejection email. Deleting an interview sends a cancellation. The queued careers rows from Batch 6 are delivered.
- **Rollback:** feature-flag the relays off. Rows stay queued. No business state depends on delivery.

## Batch 8: Settings, global search, analytics overview (B job-service; A frontend), plus an optional interim activity view (C)

- **Job Service:** `V17__create_tenant_settings.sql`, `GET /api/v1/settings` (staff) and `POST` (`user.manage`). LinkedIn status is reported honestly as `NOT CONNECTED`. Gateway route `/api/v1/settings` → job.
- **Frontend:** `SearchModal` and `Analytics.jsx` are composed from existing APIs, following the `lib/dashboardOverview.js` pattern.
- **Optional interim (decision C):** only if the Audit page is needed before Batch 9, add `GET /api/v1/applications/activity` (`audit.view`, tenant-scoped, read-only over `application_status_history`). `Audit.jsx` then shows it labelled "Pipeline activity (interim)". It is removed or redirected when Batch 9 lands. **No new table.**
- **Tests:** settings are tenant-isolated; 403 on POST for non-admins; composition tolerates one service being down; the interim view enforces `audit.view` and tenant isolation.
- **Rollback:** the frontend falls back to its current error states. The settings table is additive.

## Batch 9: Audit service (C)

- New module `services/audit-service` with `audit_db`. Internal ingest `POST /internal/v1/audit-events` (service token, idempotent on `eventId`, producer allow-list) and public `GET /api/v1/audit?entityType&limit≤500` (`audit.view`).
- Eureka registration and a gateway route. k8s base manifests and the `initdb` database entry are **written, not applied**.
- Producers add audit outbox rows: application, offer and candidate first, then auth (logins, role changes) and job.
- **Tests:** ingest idempotency, tenant isolation, `audit.view`, producer allow-list, `Audit.jsx` contract.
- **Acceptance:** an application status change, an offer creation and a role change each appear exactly once in `/audit` for their tenant only.
- **Rollback:** remove the gateway route, so the page returns to the Batch 8 interim view or `ENDPOINT_NOT_MIGRATED`. Producer outbox rows queue harmlessly.

## Batch 10: Legacy data migration and cutover (decision G)

**Gates (all are required before *any* legacy route cutover):**
1. **Dry run.** A separate, idempotent migration module runs as a k8s Job in `--dry-run` mode against a **copy** of `legacy_db` and copies of the target databases.
   - It produces a legacy-id → UUID map for jobs, applications and offers.
   - It migrates candidates, applications plus status history, offers, rate cards (including the outstanding legacy tokens; see Q5) and activity → audit.
   - It writes a report of every row it would create, skip or reject.
2. **Per-tenant reconciliation.** Row counts and content checksums per tenant and per entity, from source to target, are signed off. Any rejected rows are explained.
3. **Rollback plan, written and approved, before the cutover.** It contains:
   - The gateway predicate revert (a config-only change) for each cut-over route group.
   - The legacy deployment and `legacy_db` kept **running read-only-to-users** for the agreed fallback window.
   - The data-divergence policy for anything written in Java after the cutover. Open question Q5 settles reconcile-back versus forward-only. **No cutover happens until it is answered.**
   - Who decides to roll back, and the time limit for doing so.

**Cutover order** (each step approved separately): careers (`/careers/**`) → rate-card response (`/rate-card-response/**`) → removal of the `/jd-confirmation/**` dead route and the `LEGACY_API_URL` upstream. After the fallback window closes, retire legacy as a separate, approved change.

## Later (decision-gated)

- **KYC service and the Freelancer handoff path (decision B):** build `kyc-service` (see [JAVA_SERVICE_BOUNDARIES §3.10](JAVA_SERVICE_BOUNDARIES.md#310-kyc--c-new-kyc-service-implementation-deferred-decision-b)). Add `kyc.view` and `kyc.manage` to Auth Service. **Only after KYC is implemented and verified**:
  - Add `FreelancerPortalHandoffClient`: a raw-body response, `X-Service-Token`, and a payload with the `rate_card` and `kyc` blocks.
  - Add the `FREELANCER_BASE_URL` config and the `RATE_CARD_ACCEPTED → ON_BOARDED → MOVED_TO_FREELANCER` rules.
  - Replace Batch 5's Freelancer 422 with an internal KYC status check.
  - It also requires H to be confirmed by the Portal owner.
  - Acceptance: against the local Freelancer Portal (the attached Flask app), onboarding creates exactly one user, and a retry returns `created:false`.
- **AI service (C):** when scoped.
- **LinkedIn integration (B):** Job Service publish and the Application Service webhook, after Batch 6.
- **CSV candidate import (decision E):** deferred as a new feature (Candidate Service), not part of migration parity.

## Open questions

| Id | Question | Blocks |
|---|---|---|
| Q1 | What is the business mapping for `TEMPORARY` (HRMS has no such type)? Until it's answered, onboarding rejects it. | TEMPORARY hires in Batch 5 only |
| Q2 | Does `CONSULTANT` allow `contractDurationMonths` in Job Service? The default is no. | Batch 2 (Job Service validation) |
| Q3 | Decision F names offer and rate-card review as the public token pages. The **existing** public logistics form (`/application-logistics/{token}`, already in Java) is also candidate data behind a token. Should it stay a public token page (a third exception to F), or move behind the candidate portal? | Batch 7 (logistics link) |
| Q4 | Tenant resolution for unauthenticated careers requests: one configured default tenant, or by host or subdomain? | Batch 6 |
| Q5 | At cutover, are outstanding legacy offer and rate-card links re-issued by Java or honoured through migrated `jti`s? And is rollback after Java has accepted writes reconcile-back or forward-only? | Batch 10 |
| Q6 | Must logistics be submitted before `JD_SHARED` / hiring-manager review (the Python rule), or stay optional as in Java today? | Batch 7 |
| H | Do the HRMS and Freelancer Portal owners confirm that `ats_offer_id` accepts a UUID string? (external) | Batch 5, Later (Freelancer) |

## Validation (when implementation starts)

- `mvn -q verify` per touched service. Frontend `npm run test` and `npm run build`. Gateway routing tests. `k8s/tests/*.ps1` for batches that touch manifests.
- The local cluster is used only when a batch needs it, after confirming the current cluster context, and never with destructive tests or changes to existing business data.
