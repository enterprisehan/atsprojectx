# Java service boundaries for the Python migration

Branch `feature/set-up-Kubernetes` · audit 2026-10-20 · decisions recorded 2026-10-20 (§4) · **proposal for review**

Batch numbers below refer to [PYTHON_TO_JAVA_MIGRATION_PLAN.md](PYTHON_TO_JAVA_MIGRATION_PLAN.md) (Batch 0–10, then "Later").

Evidence and per-route status: [PYTHON_TO_JAVA_PARITY.md](PYTHON_TO_JAVA_PARITY.md). Ordering: [PYTHON_TO_JAVA_MIGRATION_PLAN.md](PYTHON_TO_JAVA_MIGRATION_PLAN.md).

## 1. Action vocabulary

| Code | Action |
|---|---|
| **A** | Complete an existing Java microservice (the capability is already its responsibility) |
| **B** | Extend an existing Java microservice with a related business capability |
| **C** | New Java microservice (distinct domain, data ownership, security boundary, workload or deployment need) |
| **D** | Keep the Python implementation temporarily (migration dependencies not ready) |
| **E** | Defer, or drop as out of scope or replaced |

Guiding rules: one owner per table; no service reads another service's database; cross-service writes go through internal endpoints authenticated by service tokens, with an outbox where the caller must not lose the event (the existing pattern: `OfferOutboxStore` → `InternalOfferOutcomeController`); no circular synchronous calls.

## 2. Current Java services and what they own

| Service | Owns (database) | Public API | Calls (sync) | Emits |
|---|---|---|---|---|
| auth-service | users, roles, refresh sessions, candidate accounts and activation | `/auth/**`, `/users/**`, `/roles/**` | Notification (activation) | provisioning events |
| job-service | jobs, versions, recruiters, approval history, distributions | `/jobs/**`, `/analytics/requirements-report` | Application (report counts) | — |
| candidate-service | candidates (integer id), recruiter ownership | `/candidates/**` | Document (résumé) | `CandidateTransferredEvent` (in-process) |
| application-service | applications, status history, logistics, JD confirmation, provisioning outbox | `/applications/**`, `/application-logistics/**` | Candidate, Job, Document, Auth (provisioning) | `ApplicationStatusChangedEvent` etc. (**logged only**) |
| document-service | documents (blobs) | `/documents/**` | — | — |
| interview-service | interviews, feedback | `/interviews/**` | Application | direct SMTP emails |
| offer-service | offers, review-link refs, outcome outbox, notification outbox | `/offers/**` (predicate-routed) | Application, Candidate, Job, Notification | offer outcome → Application |
| notification-service | notifications, delivery attempts | none (internal intake only) | Auth (activation link resolve) | SMTP |
| api-gateway | — | edge, CSRF, routing, legacy proxy | all | — |

## 3. Decisions per missing or partial capability

### 3.1 Rate cards → **B: extend offer-service**

- **Why here:** A rate card is valid only against one **accepted offer of the same candidate**, re-checked at creation and at acceptance (Python `_require_matching_offer`). In Offer Service this is a real FK (`rate_cards.offer_id → offers.id`) and a single transaction. Anywhere else it is a synchronous cross-service check, and the window between check and write stays open. Offer Service also already has the signed public-token machinery (`PublicOfferTokenService`, `OfferReviewLinkRef`), the notification outbox, and the outcome relay to Application Service, which are the three things rate cards need.
- **Why not a new rate-card service:** It shares the offer's lifecycle and data, and it would need Offer Service on every write. Splitting it adds a network hop and a consistency problem, and buys no independent scaling or security benefit.
- **Why not application-service:** Application Service owns the pipeline status, not commercial terms. It is told about rate-card milestones through outcome events, exactly as for offers.
- **API:**
  - Batch 2: `/api/v1/rate-cards/**` (staff), `/api/v1/rate-cards/card-rules`, `/billing-types`, and `/api/v1/offers/employment-types`.
  - Batch 4, the candidate response (decision F, public token): `GET /api/v1/rate-cards/public/review?token=` and `POST /api/v1/rate-cards/public/respond`. These paths are deliberately distinct from legacy `/rate-card-response/**`, so both coexist until the Batch 10 cutover.
- **Data:** a new `rate_cards` table in `offer_db` (Batch 2). `tenant_id` is NOT NULL (Python had none). Partial unique index for one live card per `(tenant_id, candidate_id)`. `NUMERIC(12,2)`. Versioned. Also a review-link ref table storing the `jti` only (Batch 4).
- **AuthZ:** `ratecard.view` or `ratecard.manage` (already issued by Auth Service). `offer.manage` may read the rules. Public endpoints: signed token with expiry, `jti` revocation, replay protection, a redacted DTO and a per-IP rate limit.
- **Downstream:** Notification Service, new type `RATE_CARD_REVIEW_LINK` (Batch 4). Application Service, outcome events → `RATE_CARD_SENT`, `RATE_CARD_ACCEPTED` (Batch 3).
- **Employment types (decision A):** Offer Service holds the single Java → HRMS mapping. `CONSULTANT` is added to Offer and Job Services with widening CHECK migrations (Batch 2).

### 3.2 Hire handoff (onboarding) → **B: extend offer-service**

- **Why here:** The trigger is an accepted offer. Its preconditions are the offer status, the accepted rate card bound to that offer, and the employment type stored on the offer, all owned by Offer Service. The outcome (`handoff_target`, status, reference, error) is offer state. Python stored it on `offers` (`20260720_0005`).
- **Why not a new "integration" service:** There is exactly one producer and two well-defined peer contracts. A separate service would need to read offers and rate cards remotely and would own no data of its own. Reconsider only if more peer integrations appear.
- **Gate (decision H):** not implemented until **both** the HRMS and Freelancer Portal owners confirm that `ats_offer_id` accepts a UUID string.
- **API:** `POST /api/v1/offers/{uuid}/onboard` (`offer.manage`). The gateway already routes UUID offer paths.
- **Data:** a migration adds the handoff columns to `offers` (Batch 5).
- **Downstream, Batch 5 (HRMS only):** HRMS over HTTPS with `X-Service-Token` (fail closed when the token or URL is unset; HTTPS in production). `TEMPORARY` is rejected (no confirmed HRMS mapping, decision A). **`FREELANCER` is rejected with a KYC message (decision B).** Application Service outcome events → `ON_BOARDED`, then `MOVED_TO_HRMS`.
- **Downstream, Later (Freelancer):** the Freelancer Portal client, `MOVED_TO_FREELANCER`, and `FREELANCER_BASE_URL`, built only after kyc-service is implemented and verified (§3.10).
- **Configuration:** `HANDOFF_SERVICE_TOKEN` (Secret *reference* only), `HRMS_BASE_URL`, timeout. `FREELANCER_BASE_URL` is added Later.

### 3.3 Pipeline statuses after `OFFER_ACCEPTED` → **A: complete application-service**

Add system-only transition rules in three stages, each shipped only with its producer:
- `OFFER_ACCEPTED → RATE_CARD_SENT → RATE_CARD_ACCEPTED` (Batch 3).
- `→ ON_BOARDED → MOVED_TO_HRMS` (Batch 5).
- `→ MOVED_TO_FREELANCER` (Later, with KYC). Never move backwards after a handoff (Python `HANDOFF_COMPLETE_STATUSES`). Generalise the internal outcome intake (today `offer-outcome`, which only accepts `OfferAccepted|OfferDeclined`) to accept rate-card and handoff events, idempotent on `eventId` and authenticated by the Offer Service token. The enum values already exist; only rules and intake are missing.

### 3.4 Careers (public jobs and apply) → **B: job-service (read) + application-service (apply)**, **D until verified**

- **Jobs list:** Job Service owns jobs and distributions. A public, read-only `GET /api/v1/careers/jobs` lists jobs that have an active `HAN_CAREERS` distribution, paged with size ≤100, and returns only candidate-safe fields (no salary or internal notes).
- **Apply:** Application Service is the natural orchestrator. It already calls Candidate Service (find or create) and Document Service (résumé) when staff create applications. A public `POST /api/v1/careers/apply` adds an IP rate limit and a CAPTCHA verifier that is off by default and fails closed once enabled, plus an "application received" notification.
- **Why not a new careers service:** It would own no data. It would only proxy to Job, Candidate and Application Services, duplicating their validation.
- **D:** Keep the legacy proxy (Compose `--profile legacy`) until the Java routes pass tests (Batch 6), the decision-G gates are met, and the cutover is approved (Batch 10). In k8s the legacy proxy has no backend today, so this work has the highest user impact.
- **Open:** tenant resolution for unauthenticated requests (plan Q4).

### 3.5 Job distribution truthfulness → **A: complete job-service**

Stop reporting `LINKEDIN` as `PUBLISHED` when no integration ran: refuse the channel, or record it as `NOT_CONNECTED`. The real LinkedIn integration (publish, and the Apply Connect webhook) is **E** for now. When scoped, it is **B** in Job Service (publish) and Application Service (webhook intake through the careers apply path). It is not a separate service.

### 3.6 Workflow notifications → **B: extend notification-service, plus producers**

Missing emails: logistics invite, candidate status updates (shortlisted, next round, selected, rejected), recruiter alerts (JD responded, logistics submitted), interview cancelled, application received, and rate-card review link.
- Notification Service owns templates, delivery, retry and secure-link resolution. Add types to `ProducerNotificationTypes` with per-producer allow-lists (`ProducerContracts`), add templates, and add any new secure-link policy (logistics form URL).
- Producers write to their own notification outbox, as Offer Service does: Application Service (status, logistics, JD), Interview Service (cancel), Offer Service (rate card).
- **The logistics token must be issued by Application Service** (`PublicTokenService.issueLogisticsToken`, currently uncalled) on entering `SCREENING_SELECTED`, and delivered through this path (Batch 7). Whether the logistics form remains a public token page under decision F is plan question Q3.
- Existing direct-SMTP senders in Auth and Interview Services stay as they are. This is not a refactor; new mail goes through Notification Service.

### 3.7 Settings → **B: extend job-service**

The Python settings are careers configuration (URL, status, CAPTCHA toggle) plus LinkedIn connection status derived from distributions. Job Service owns careers and distributions. Add a `tenant_settings` table (tenant-scoped, unlike Python's `settings.json`). `GET` for authenticated staff, `POST` requiring `user.manage`. LinkedIn status reports `NOT CONNECTED` until 3.5 is done. The careers apply path (3.4) reads the CAPTCHA toggle through an internal endpoint, or its own configuration, to avoid a synchronous call on every apply.

### 3.8 Global search and analytics overview → **A: complete through frontend composition over existing services**

This follows the established `lib/dashboardOverview.js` pattern. Search uses `/candidates/search?q=&size=5`, `/jobs?…&size=5` (confirm a text filter exists) and `/users/staff` or `/users/names`. Analytics uses `/applications/job-summary`, `/analytics/requirements-report` and `/jobs`. A server endpoint is added to the owning service only for a metric that cannot be composed without unbounded fan-out. **No new service.**

### 3.9 Audit trail → **C: new `audit-service`** (Batch 9; optional interim **A** in Batch 8)

- **Why a new service:** Audit data spans every domain and is owned by none of them. Putting it in, say, Application Service would make every other service depend on it and give it a database it does not own. It is append-only, write-heavy, and read by a different, narrower audience (`audit.view`) under different retention needs. Its availability must not block business writes, which it won't when fed asynchronously.
- **Responsibilities:** Ingest domain events (actor, tenant, entity type and id, action, summary, timestamp, correlation id). Serve `GET /api/v1/audit?entityType&limit≤500` (response contract compatible with `Audit.jsx`). Enforce a retention policy.
- **API boundary:** public read only. Internal `POST /internal/v1/audit-events` with a service token, idempotent on `eventId`.
- **Database:** `audit_db`, owned by `audit_user`.
- **AuthN/AuthZ:** staff JWT with `audit.view` for reads. Per-producer service tokens for writes, with an allow-list of producers.
- **Dependencies:** none synchronous. Producers use their outboxes. The existing `DomainEventLogger` listeners become outbox writers.
- **Gateway:** `/api/v1/audit` → audit-service. `/internal/**` stays blocked at the edge.
- **Configuration and deployment:** standard Spring Boot, Eureka registration, a k8s Deployment, Service, ConfigMap and a Secret reference, and a database added to `initdb`. (These manifests are written later, under approval; not now.)
- **Tests:** ingest idempotency, tenant isolation on read, `audit.view` enforcement, producer allow-list, retention.
- **Interim (A, optional, Batch 8):** only if the Audit page is needed before Batch 9, expose `GET /api/v1/applications/activity` (`audit.view`, tenant-scoped, read-only) over `application_status_history`, with no new table. Label the page "Pipeline activity (interim)". Retire it when Batch 9 lands.

### 3.10 KYC → **C: new `kyc-service`**, implementation deferred (decision B)

- **Why a new service if built:** It handles OTPs, contact verification and **biometric selfies** with a face-match provider. That is a stricter security and retention boundary than the candidate profile, which many staff roles read. It has its own external providers (SMS, face match), its own public token flow, and an independent deployment cadence tied to provider changes. Keeping biometric data out of `candidate_db` limits its blast radius.
- **Responsibilities:** invite, email and mobile OTP, selfie with face match, staff approve or reject, and a queue. Expose an internal `GET /internal/v1/kyc/{candidateId}/status` for Offer Service's onboarding gate.
- **Data:** `kyc_db` (encrypted columns, retention policy). **AuthZ:** add `kyc.view` and `kyc.manage` to Auth Service's catalog.
- **Until it is implemented and verified:** Offer Service refuses Freelancer onboarding with a 422 naming KYC (Batch 5). HRMS onboarding is unaffected. The Freelancer handoff path itself is built in "Later", after KYC.

### 3.11 AI features → **E now; C (`ai-service`) when scoped**

A distinct workload (LLM latency, per-tenant cost and rate limits, provider secrets, independent scaling) that matches no existing domain. Until it is scoped, the frontend should treat `ENDPOINT_NOT_MIGRATED` on `/ai/**` as "feature unavailable" rather than as an error.

### 3.12 Small contract fixes → **A**

- Candidate Service: a `message` on `POST /candidates/bulk` and `/transfer`; confirm the HTTP status for "no candidates for recruiter".
- Frontend: `RateCardModal` uses `offerApi.listOffers` (camelCase `candidateId`, `ACCEPTED`).
- Gateway: drop `/api/v1/jd-confirmation/**` at cutover.

### 3.13 Replaced or dead → **E**

Job approval endpoints (by design, no approval step), `candidates/{id}/timeline-stage`, `offers PATCH status` (decision D), `jd-confirmation` public token (replaced by the portal), `system/version` (use actuator).

### 3.14 Legacy data → **D, then a one-off migration job (not a service)**, Batch 10

There is no ETL today. Before any legacy route is cut over, a one-off, idempotent backfill must map legacy integer ids to Java UUIDs (jobs, applications, offers) and carry candidates, applications, status history, offers, rate cards and activity. It runs as a k8s Job from a dedicated module. Decision G gates **any** cutover on three things: a dry run against copies, per-tenant reconciliation sign-off, and an approved written rollback plan, including the policy for data written in Java after the cutover (plan Q5). The legacy deployment and database stay available for the agreed fallback window.

## 4. Decision record

Recorded 2026-10-20. Open follow-ups Q1–Q6 are in the [plan's open questions](PYTHON_TO_JAVA_MIGRATION_PLAN.md#open-questions).

| Id | Decision | Status | Effect | Batches |
|---|---|---|---|---|
| A | Map `INTERNSHIP → Intern`. Add `CONSULTANT` (Offer and Job enums, widening CHECK migrations). **Reject `TEMPORARY` at onboarding** until its business mapping is confirmed. FULL_TIME, PART_TIME, CONTRACT and FREELANCER map to the matching HRMS spellings. | **Decided** (TEMPORARY mapping open: Q1) | One mapping, in Offer Service | 2 (vocabulary), 5 (rejection) |
| B | **Block Freelancer onboarding until KYC is implemented and verified.** HRMS onboarding is not blocked. | **Decided** | Batch 5 is HRMS only. The Freelancer Portal client is built Later, with kyc-service. | 5, Later |
| C | Separate **audit-service** as a later batch. Optional temporary pipeline-activity view before it. | **Decided** | §3.9 | 8 (optional interim), 9 |
| D | Staff acceptance or rejection of offers on behalf of candidates **stays removed**. | **Decided** | Python `PATCH /offers/{id}/status` stays DEAD/UNUSED | — |
| E | CSV candidate import **deferred** as a new feature, outside migration parity. | **Decided** | — | Later |
| F | **Signed public-token pages for offer and rate-card review**, with expiry, revocation, replay protection, redaction and rate limiting. Candidate-portal authorization is kept for all other candidate data. | **Decided** (logistics form scope open: Q3) | Route `OfferReview.jsx`. Add a public-endpoint rate limit (missing today). Rate-card public endpoints at `/api/v1/rate-cards/public/**`. | 4 |
| G | **A dry-run legacy-data migration, per-tenant reconciliation and an explicit rollback plan** before any legacy route cutover. | **Decided** (rollback data policy open: Q5) | Batch 10 gates | 10 |
| H | Do **not implement the handoff** until both HRMS and the Freelancer Portal confirm that `ats_offer_id` accepts a UUID string. | **Pending external confirmation** | Batch 5 is blocked until both confirm | 5, Later |

## 5. Dependency graph (target)

```
gateway ──► auth, job, candidate, application, document, interview, offer, [audit]
offer ──sync──► application, candidate, job        (snapshots, eligibility)
offer ──outbox──► application  (offer, rate-card, handoff outcomes)
offer ──outbox──► notification (offer link, rate-card link)
offer ──HTTPS──► HRMS                              (handoff, Batch 5, gated by H)
offer ──HTTPS──► Freelancer Portal                 (handoff, Later: after KYC, gated by B and H)
offer ──sync──► [kyc] internal status              (Freelancer gate, Later)
application ──sync──► candidate, job, document, auth
application ──outbox──► notification (logistics, status, recruiter alerts, application received)
interview ──sync──► application ; ──outbox──► notification (cancel)
job ──sync──► application (report counts)
all ──outbox──► [audit]
```

**Existing cycle (not introduced here):** Job Service calls Application Service for report counts (`ReportClients`, `AnalyticsDownstreamUnavailableTest`), and Application Service calls Job Service for job summaries. They are different endpoints, so there is no request-level recursion, but the two services are deploy-coupled. These proposals add **no new synchronous cycle**: Application Service never calls Offer Service synchronously (outcomes arrive through Offer Service's outbox), and careers jobs (3.4) are served by Job Service without calling back into Application Service.
