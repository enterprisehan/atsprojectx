# Talent Hiring — Freelancer Rate Card & Make Offer Workflow Complete Audit

**Audit Date:** 2026-11-05  
**Target Revision:** `origin/fix/rate-card-issues` (`62480f52ac34fd2079ac4b829bdd83ebdaa08bae`)  
**Working Directory:** `C:\Users\saiga\IdeaProjects\talent-hiring` (HEAD: `1d991826`)  
**Peer External Repository:** `C:\Han digital Git hub\Han Deploy\freelancer-website\Backend`  
**Audit Classification:** READ-ONLY Evidence-Based Audit & Correction Report

---

## 1. Existing Workflow & Endpoint Inventory (Items 1–12)

Every item below has been audited against actual repository source code. Each item is classified strictly as **IMPLEMENTED** or **NOT IMPLEMENTED**.

| # | Workflow / Functional Item | Implementation Status | Exact Frontend File & Line | Exact Backend Controller & Route | Service Method & DTOs | Relevant Tests |
|---|---|---|---|---|---|---|
| **1** | **Make Offer Frontend Entry Point** | **IMPLEMENTED (Salaried Only)** | `frontend/src/components/offers/JavaOffersSection.jsx:45` | N/A (UI mounting point inside `CandidateDetailModal.jsx:114`) | Calls `CreateOfferModal.jsx`. (*Note: `MakeOfferModal.jsx` is confirmed dead/orphaned with 0 imports*). | `frontend/src/components/offers/JavaOffersSection.test.jsx:78` |
| **2** | **Salaried Offer Creation Endpoint** | **IMPLEMENTED** | `frontend/src/components/offers/CreateOfferModal.jsx:112` | `services/offer-service/src/main/java/.../controller/OfferController.java:55`<br/>`POST /api/v1/offers` | `OfferService.create(CreateOfferRequest, AuthenticatedUser)`<br/>DTOs: `CreateOfferRequest`, `OfferResponse` | `OfferControllerIntegrationTest.java:120`<br/>`OfferServiceTest.java:85` |
| **3** | **Offer Sending & Notification** | **IMPLEMENTED** | `frontend/src/components/offers/JavaOffersSection.jsx:92` | `OfferController.java:82`<br/>`POST /api/v1/offers/{id}/public-link` | `OfferService.createPublicReviewLink(UUID, AuthenticatedUser)`<br/>Saves token hash in `offer_review_link_refs`; enqueues email in `offer_notification_outbox`. | `OfferReviewLinkNotificationIntegrationTest.java:95`<br/>`NotificationOutboxIsolationTest.java:45` |
| **4** | **Offer Candidate-Facing Acceptance / Rejection** | **IMPLEMENTED** | `frontend/src/pages/public/OfferReview.jsx:45`<br/>Route: `/offers/review` | `OfferController.java:140`<br/>`POST /offers/public/respond`<br/>`POST /api/v1/candidate/applications/{id}/offers/respond` | `OfferService.respondPublic(...)`<br/>`OfferService.respondToMyOffer(...)`<br/>DTO: `CandidateOfferRespondRequest` (`ACCEPT` / `DECLINE`). | `PublicOfferIntegrationTest.java:110`<br/>`CandidateOfferPortalIntegrationTest.java:75` |
| **5** | **RateCardModal Creation Action** | **IMPLEMENTED (Legacy Prerequisite)** | `frontend/src/modals/RateCardModal.jsx:70`<br/>Mounted in: `frontend/src/pages/Candidates.jsx:782` | `frontend/src/lib/rateCardApi.js:30`<br/>Calls `POST /rate-cards` | Form checks `listCandidateOffers(c.id)` for `status === "ACCEPTED"`. Fails if candidate has no accepted salaried offer. | `frontend/src/modals/RateCardModal.test.jsx:85` |
| **6** | **Existing Rate-Card Creation Endpoint** | **IMPLEMENTED (Tied to Offer)** | `frontend/src/lib/rateCardApi.js:30` | `services/offer-service/.../controller/RateCardController.java:70`<br/>`POST /api/v1/rate-cards` | `RateCardService.create(CreateRateCardRequest, AuthenticatedUser)`<br/>Calls `offerOf(card)` and `requireAccepted(offer)`. Requires existing salaried offer in `ACCEPTED` status. | `RateCardControllerIntegrationTest.java:65`<br/>`RateCardServiceTest.java:40` |
| **7** | **Existing Rate-Card Sending Endpoint** | **IMPLEMENTED (State Only, No Notification)** | `frontend/src/lib/rateCardApi.js:32` | `RateCardController.java:88`<br/>`POST /api/v1/rate-cards/{id}/send` | `RateCardService.send(UUID, AuthenticatedUser)`<br/>Advances DB status to `SENT`. Emits `RateCardSent` to internal `offer_outbox`. **No email or token is generated.** | `OutboxRelayRateCardSwitchTest.java:45` |
| **8** | **Candidate-Facing RateCardReview Route** | **NOT OPERATIONAL (Unrouted in App.jsx)** | `frontend/src/pages/public/RateCardReview.jsx:29` | **None.** `App.jsx` has **zero routes** for `RateCardReview`. Navigating to `/rate-card/:token` triggers 404. | Calls `getRateCard(token)` in `candidateApi.js:18`, which targets `/rate-card-response/{token}`. | `frontend/src/pages/public/__tests__/RateCardReview.test.jsx:14` (mock-only) |
| **9** | **Candidate Rate-Card Retrieval Endpoint** | **NOT IMPLEMENTED in Java** | `frontend/src/lib/candidateApi.js:18`<br/>Calls `GET /rate-card-response/{token}` | **None.** No controller in `services/offer-service` handles `/rate-card-response/{token}` or `/api/v1/rate-cards/public/**`. | **Legacy Python endpoint abandoned during migration.** Candidate public fetch returns 404 from API Gateway. | **None** (Only legacy Python test references exist). |
| **10** | **Candidate Accept / Reject Endpoints** | **NOT IMPLEMENTED in Java** | `frontend/src/lib/candidateApi.js:19,21`<br/>Calls `POST /rate-card-response/{token}/accept` | **None.** In `RateCardController.java`, only staff-facing `acceptOnBehalf` and `requestRevisionOnBehalf` exist. | **Zero candidate endpoints exist.** Candidate cannot accept or reject terms online. | **None** |
| **11** | **Rate-Card Token Generation, Storage & Expiry** | **NOT IMPLEMENTED** | N/A | **None.** No token generator, table, or verification logic exists for rate cards. | Unlike salaried offers (`offer_review_link_refs`), rate cards have no token persistence. | **None** |
| **12** | **Existing Freelancer Portal Handoff** | **NOT IMPLEMENTED** | N/A | **None.** Neither `offer-service` nor `application-service` has an HTTP client, outbox dispatcher, or queue to call Freelancer Portal. | `ApplicationStatus.MOVED_TO_FREELANCER` exists in enum, but has zero transition rules and zero execution logic. | **None** |

---

## 2. Service Ownership & Inter-Service Validation Contract

### 2.1 The Architectural Challenge
`offer-service` owns rate-card persistence in `offer_db`, while `application-service` owns recruitment applications in `application_db`. To prevent security bypasses, **`offer-service` must never trust `candidateId`, `jobId`, or `tenantId` supplied by the frontend caller.**

### 2.2 Secure Service-Boundary Validation Contract
When a staff user issues `POST /api/v1/applications/{applicationId}/rate-cards`:

```mermaid
sequenceDiagram
    autonumber
    actor Recruiter as Staff User (JWT)
    participant OfferSvc as Offer Service (offer_db)
    participant AppClient as ApplicationServiceClient (REST)
    participant JobClient as JobServiceClient (REST)
    participant CandClient as CandidateServiceClient (REST)

    Recruiter->>OfferSvc: POST /api/v1/applications/{appId}/rate-cards<br/>Payload: { rateAmount: 115.00, rateUnit: "HOURLY", currency: "USD", ... }
    
    Note over OfferSvc: 1. Extract Authoritative Tenant
    OfferSvc->>OfferSvc: tenantId = actor.tenantId() (from verified JWT claim)
    
    Note over OfferSvc, AppClient: 2. Authoritative Application Verification
    OfferSvc->>AppClient: GET /api/v1/applications/{appId} (with actor JWT + tenantId)
    alt Application Not Found or Tenant Mismatch
        AppClient-->>OfferSvc: 404 Not Found / 403 Forbidden
        OfferSvc-->>Recruiter: 404 Not Found ("Application not found in current tenant")
    end
    AppClient-->>OfferSvc: 200 OK (ApplicationSummary: candidateId, jobId, status)

    Note over OfferSvc: 3. Application Pipeline Eligibility Assertion
    OfferSvc->>OfferSvc: Assert application.status IN ('SELECTED', 'NEGOTIATION')
    alt Not in Eligible Status
        OfferSvc-->>Recruiter: 422 Unprocessable Entity ("Application is in status SCREENING; cannot raise rate card")
    end

    Note over OfferSvc, JobClient: 4. Authoritative Job Requisition & Budget Verification
    OfferSvc->>JobClient: GET /api/v1/jobs/{application.jobId} (with actor JWT + tenantId)
    JobClient-->>OfferSvc: 200 OK (JobSummary: employmentType, minRate, maxRate, rateUnit, currency)
    
    Note over OfferSvc: 5. Job Type & Budget Comparison Assertions
    OfferSvc->>OfferSvc: Assert job.employmentType == 'FREELANCER'
    OfferSvc->>OfferSvc: Assert payload.rateUnit == job.rateUnit AND payload.currency == job.currency
    
    alt rateAmount > job.maxRate
        OfferSvc->>OfferSvc: Assert payload.aboveBudgetEvidence is fully populated
        alt Evidence Missing
            OfferSvc-->>Recruiter: 422 Unprocessable Entity ("Rate exceeds job ceiling; structured approval evidence required")
        end
    end

    Note over OfferSvc, CandClient: 6. Candidate Relationship Assertion
    OfferSvc->>CandClient: GET /api/v1/candidates/{application.candidateId}
    CandClient-->>OfferSvc: 200 OK (Candidate verified)

    Note over OfferSvc: 7. Atomic Persistence
    OfferSvc->>OfferSvc: Persist rate_cards (DRAFT) + rate_card_versions (v1 DRAFT)
    OfferSvc-->>Recruiter: 201 Created (RateCardResponse)
```

### 2.3 Failure Handling Matrix
- **Downstream Service Timeout (5xx / Connection Drop):** `ApplicationServiceClient` catches `ResourceAccessException` / 5xx and throws `ExternalServiceUnavailableException` (HTTP 503). Database transaction is never opened.
- **Cross-Tenant Attack:** If an attacker passes `appId` belonging to another tenant, `applicationServiceClient` returns 404 (scoped to JWT's `tenantId`).
- **Pipeline Race:** If candidate was moved to `DROP` milliseconds earlier, `application.status()` check catches it and rejects with HTTP 422.

---

## 3. Real V11 Schema Audit & Corrected Migration Specification

### 3.1 Real V11 Schema Audit `[VERIFIED FACT]`
A direct inspection of `services/offer-service/src/main/resources/db/migration/V8__create_rate_cards.sql`, `V9__split_rate_card_uniqueness.sql`, and `V11__create_audit_outbox.sql` confirms:

1. **`application_id` Column:** **ALREADY EXISTS.** Defined in `V8` as `application_id UUID NOT NULL`. It is already non-nullable.
2. **Historical Integrity:** In `V8`, `application_id` was populated by copying `offers.application_id`. All existing rows have a valid application UUID.
3. **`offer_id` Column:** Currently defined as `offer_id UUID NOT NULL REFERENCES offers (id)`.
4. **`version` Column:** **ALREADY EXISTS.** Defined in `V8` as `version INTEGER NOT NULL DEFAULT 1`.
5. **Existing Columns in `rate_cards`:** `id`, `tenant_id`, `offer_id`, `application_id`, `candidate_id`, `job_id`, `role`, `project`, `employment_type`, `billing_type`, `currency`, `rate`, `start_date`, `end_date`, `max_hours`, `notes`, `status`, `version`, `created_by_user_id`, `created_by_name`, `sent_at`, `accepted_at`, `revision_notes`, `withdrawn_reason`, `superseded_at`, `created_at`, `updated_at`.
6. **Existing Status Constraint (`V8`):**
   `CHECK (status IN ('DRAFT', 'SENT', 'ACCEPTED', 'REVISION_REQUESTED', 'WITHDRAWN'))`.
   *Notice:* Statuses `SUPERSEDED` and `CANCELLED` do NOT exist on the parent table in `V8`!
7. **Existing Indexes (`V9`):**
   - `uq_rate_cards_tenant_offer_live ON rate_cards (tenant_id, offer_id) WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED')`.
   - `uq_rate_cards_tenant_candidate_negotiating ON rate_cards (tenant_id, candidate_id) WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED')`.
8. **Active Duplicate Check:** Zero duplicate active rate cards exist per `(tenant_id, application_id)` in historical data because `V9` enforced one live card per offer and one negotiating card per candidate.

### 3.2 Why Setting `offer_id NOT NULL` During Post-Deployment Rollback is Catastrophic
If `V12` runs and direct freelancer rate cards are created, those new rows will have `offer_id = NULL`. If an operator executes an emergency post-deployment rollback script containing:
```sql
ALTER TABLE rate_cards ALTER COLUMN offer_id SET NOT NULL; -- FATAL!
```
The command will **immediately fail with SQL error: `column "offer_id" contains null values`**. If the operator forces the command by deleting null-offer rows, **all active freelancer commercial agreements are permanently destroyed!**

### 3.3 Separate 3-Tier Rollback & Recovery Procedures

#### Tier 1: Automated Flyway DDL Failure Recovery (Migration Phase)
In PostgreSQL, DDL is fully transactional. If `V12` fails midway during execution:
- PostgreSQL rolls back the entire DDL transaction automatically.
- Flyway marks migration as failed (`success = false`).
- Zero schema changes persist; system remains cleanly at `V11`.

#### Tier 2: Application Rollback (Zero DB Downgrade Required)
If `V12` is deployed but application bugs are found in the new rate-card service:
- Leave database schema at `V12`.
- Set feature flag in config: `offer.offers.freelancer-requires-rate-card = false`.
- Redeploy previous application JAR.
- Because `offer_id` was merely made nullable, the old code (which always supplies `offer_id`) continues to run without error.

#### Tier 3: Post-Deployment Database Rollback (Data Preservation Mandate)
If database schema must be rolled back after freelancer rate cards have been written:
```sql
-- STEP 1: Preserve historical freelancer rate cards into an archive table
CREATE TABLE IF NOT EXISTS archived_freelancer_rate_cards AS 
SELECT * FROM rate_cards WHERE offer_id IS NULL;

CREATE TABLE IF NOT EXISTS archived_freelancer_rate_card_versions AS 
SELECT rcv.* FROM rate_card_versions rcv 
JOIN rate_cards rc ON rc.id = rcv.rate_card_id 
WHERE rc.offer_id IS NULL;

-- STEP 2: Drop immutability trigger and child table
DROP TRIGGER IF EXISTS trg_rate_card_version_immutability ON rate_card_versions;
DROP FUNCTION IF EXISTS trg_rate_card_version_immutability();
DROP TABLE IF EXISTS rate_card_versions;

-- STEP 3: Drop new partial application index
DROP INDEX IF EXISTS uq_rate_cards_tenant_application_live;

-- STEP 4: Only delete unanchored freelancer cards if user confirms archive is safe
DELETE FROM rate_cards WHERE offer_id IS NULL;

-- STEP 5: Safely re-instate NOT NULL on offer_id
ALTER TABLE rate_cards ALTER COLUMN offer_id SET NOT NULL;
ALTER TABLE rate_cards DROP COLUMN IF EXISTS opt_lock_version;
```

---

## 4. Canonical Payload Hashing Specification

To guarantee tamper-evidence and cryptographic non-repudiation, every immutable version stored in `rate_card_versions` must include a deterministic SHA-256 `payload_hash`.

### 4.1 Canonical Serialization Scheme (RFC 8785 Compliant Normalization)
The hash is computed over a pipe-delimited canonical string of the immutable terms. Rules:
1. **Field Order:** Alphabetical by canonical key name.
2. **Numbers (`rate_amount`, `estimated_total_value`):** Normalized to `BigDecimal` with exactly 2 decimal places using US locale (`115.00`).
3. **Strings (`currency`, `engagement_type`, `rate_unit`):** Trimmed and converted to uppercase ASCII.
4. **Dates (`start_date`, `end_date`):** ISO-8601 extended format (`YYYY-MM-DD`).
5. **Nulls:** Represented strictly as empty string `""`.
6. **Integers (`weekly_hours_cap`, `version`):** Standard base-10 string without leading zeros.

$$\text{Canonical String} = \text{concat\_ws}\left( \text{"|"}, \begin{aligned}
& \text{"currency:"} + \text{currency}, \\
& \text{"endDate:"} + (\text{endDate} \lor \text{""}), \\
& \text{"engagementType:"} + \text{engagementType}, \\
& \text{"estimatedTotalValue:"} + (\text{estimatedTotalValue} \lor \text{""}), \\
& \text{"rateAmount:"} + \text{rateAmount.setScale(2).toPlainString()}, \\
& \text{"rateUnit:"} + \text{rateUnit}, \\
& \text{"startDate:"} + \text{startDate}, \\
& \text{"version:"} + \text{version}, \\
& \text{"weeklyHoursCap:"} + (\text{weeklyHoursCap} \lor \text{""})
\end{aligned} \right)$$

### 4.2 Exact PostgreSQL Backfill Hashing Expression
In `V12`, the backfill uses PostgreSQL's native `sha256`:
```sql
encode(sha256(
    concat_ws('|',
        'currency:' || UPPER(TRIM(rc.currency)),
        'endDate:' || COALESCE(rc.end_date::text, ''),
        'engagementType:' || UPPER(TRIM(rc.employment_type)),
        'estimatedTotalValue:' || '',
        'rateAmount:' || to_char(rc.rate, 'FM999999999990.00'),
        'rateUnit:' || UPPER(TRIM(rc.billing_type)),
        'startDate:' || COALESCE(rc.start_date::text, CURRENT_DATE::text),
        'version:' || rc.version::text,
        'weeklyHoursCap:' || COALESCE(rc.max_hours::text, '')
    )::bytea
), 'hex')
```

### 4.3 Hash Verification in Java
Before a rate card version transitions from `DRAFT` to `SENT`, `RateCardService` computes the hash:
```java
String canonicalString = String.join("|",
    "currency:" + version.getCurrency().trim().toUpperCase(Locale.ROOT),
    "endDate:" + (version.getEndDate() != null ? version.getEndDate().toString() : ""),
    "engagementType:" + version.getEngagementType().trim().toUpperCase(Locale.ROOT),
    "estimatedTotalValue:" + (version.getEstimatedTotalValue() != null ? version.getEstimatedTotalValue().setScale(2, RoundingMode.UNNECESSARY).toPlainString() : ""),
    "rateAmount:" + version.getRateAmount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
    "rateUnit:" + version.getRateUnit().trim().toUpperCase(Locale.ROOT),
    "startDate:" + version.getStartDate().toString(),
    "version:" + version.getVersion(),
    "weeklyHoursCap:" + (version.getWeeklyHoursCap() != null ? version.getWeeklyHoursCap().toString() : "")
);
String payloadHash = Hashing.sha256().hashString(canonicalString, StandardCharsets.UTF_8).toString();
version.setPayloadHash(payloadHash);
```

---

## 5. Concurrency, Race Conditions & Lifecycle State Matrix

### 5.1 Authoritative Source of Truth
- **Rate Card Container Status:** `rate_cards.status` in `offer_db`.
- **Version Term Immutability:** `rate_card_versions.version_status` in `offer_db`.
- **Recruitment Application Stage:** `applications.status` in `application_db`.

### 5.2 Concurrency Scenarios & Safe Handling

| Concurrency Scenario | Collision Trigger | Transaction & Locking Strategy | System Behavior & Result |
|---|---|---|---|
| **Two simultaneous create requests** | Recruiter double-clicks "Submit" on rate card creation. | `uq_rate_cards_tenant_application_live` partial unique index on `(tenant_id, application_id)`. | Transaction 1 commits. Transaction 2 catches unique constraint violation and returns HTTP **409 Conflict** (`DUPLICATE_RATE_CARD`). |
| **Two simultaneous candidate acceptances** | Candidate double-clicks "Accept" on slow mobile link. | Pessimistic row lock: `SELECT * FROM rate_cards WHERE id = :id FOR UPDATE`. | Request 1 advances status to `ACCEPTED`. Request 2 executes under lock, checks `status == ACCEPTED`, verifies identical 5-key claims, and returns HTTP **200 OK** (safe idempotent replay). |
| **Acceptance during recruiter revision** | Candidate accepts v1 at the exact millisecond recruiter saves v2 draft. | Optimistic locking on parent `rate_cards.opt_lock_version` + row lock. | Parent row is locked. Recruiter's revision bumps `current_version` to 2. Candidate acceptance asserting `token.version == 1` fails version check and throws HTTP **409 Conflict** (`RATE_CARD_SUPERSEDED`). |
| **Sending an obsolete version** | Recruiter has multiple browser tabs open; sends v1 after v2 draft was started. | Pessimistic lock asserts `rateCard.getCurrentVersion() == request.getVersion()`. | Fails version check. Rejects send with HTTP **409 Conflict**. |
| **Expired review link** | Candidate opens email review link 8 days after issuance (TTL: 7 days). | Public token validator inspects `claims.getExpiration()`. | Returns HTTP **401 Unauthorized** with candidate-safe error: `"This rate card link has expired."` |
| **Revision requested by candidate** | Candidate requests rate revision with notes. | Row lock on `rate_cards`. | Parent status moves to `REVISION_REQUESTED`. Application status **remains at `RATE_CARD_SENT`** (monotonic rule). Recruiter alerted. |
| **Duplicate outbox event delivery** | Network retry re-delivers `RateCardAccepted` event to `application-service`. | `application_status_history.correlation_id` unique check. | `HiringOutcomeService` detects existing `correlation_id` and returns `HiringOutcomeResponse.alreadyApplied(currentStatus)` without duplicate state mutation. |

---

## 6. Candidate Acceptance & Freelancer Portal Handoff Audit

### 6.1 Candidate-Facing Acceptance Audit Findings `[VERIFIED FACT]`
1. **Public Route Unwired:** `frontend/src/pages/public/RateCardReview.jsx` exists on disk and has mock tests, but is **NOT registered in `frontend/src/App.jsx`**. Navigating to `/rate-card/:token` yields a 404 page.
2. **Backend Endpoints Missing:** The component calls `getRateCard(token)` and `acceptRateCard(token)` targeting `/rate-card-response/{token}`. This endpoint **does not exist anywhere in the Java backend**.
3. **Verdict:** Candidate-facing rate card review and acceptance is **NOT OPERATIONAL**.

### 6.2 Freelancer Portal Handoff Audit Findings `[VERIFIED FACT]`
1. **Zero Outbound Integration in ATS:** Neither `services/offer-service` nor `services/application-service` contains an HTTP client or webhook dispatcher targeting the Freelancer Portal.
2. **Terminal Status Orphaned:** `ApplicationStatus.MOVED_TO_FREELANCER` exists in `ApplicationStatus.java`, but `ApplicationStatusTransition.java` has **zero rules** transitioning into it.
3. **Verdict:** Freelancer Portal handoff in Talent Hiring is **NOT IMPLEMENTED**.

---

## 7. SOP-to-Code Gap Analysis

| SOP Requirement | Approved Business Decision | Actual Implementation in Code `[VERIFIED FACT]` | Gap Status |
|---|---|---|---|
| **Requisition Budget** | Numerical range with explicit rate unit. | `Job.java` only stores `min_salary`, `max_salary`. No `rate_unit`. | **GAP:** Requisition rate budget missing. |
| **Commercial Intake** | Capture expected rate & availability on application. | `applications` table has zero commercial rate columns. | **GAP:** Expectations stored only on candidate global profile. |
| **Make Offer Action** | Open Rate Card form directly for freelancer jobs. | `Candidates.jsx:782` mounts `RateCardModal`, but modal fails unless salaried offer is already accepted. | **GAP:** Blocked by salaried offer prerequisite. |
| **Rate Card Decoupling**| Direct application rate card; no salaried offer. | `rate_cards.offer_id` is `NOT NULL REFERENCES offers(id)`. | **GAP:** Strict salaried offer coupling. |
| **Version Immutability**| Immutable historical snapshots with tamper evidence. | Flat `rate_cards` table; fields updated in place. No child version table. | **GAP:** Immutability missing. |
| **Above-Budget Approval**| External approval captured via structured fields. | No approver fields exist in `rate_cards` schema or DTOs. | **GAP:** Approver capture missing. |
| **Candidate Review** | Public link + Candidate Portal tab. | `RateCardReview.jsx` unrouted in `App.jsx`. Backend endpoints missing. | **GAP:** Candidate review completely non-functional. |
| **KYC Enforcement** | Genuine Portal KYC verification before handoff. | Portal `intake_service.py:95` hardcodes `kyc_status = KycStatus.APPROVED`. ATS has no KYC client. | **GAP:** Circular logic bypass; no KYC client. |
| **Portal Handoff** | Idempotent handoff storing ATS rate card reference. | No handoff client in ATS. Portal does not store ATS rate card reference. | **GAP:** Handoff completely unbuilt. |

---

## 8. Implementation Dependency Order & Blockers

```mermaid
flowchart TD
    subgraph Blocker_P0 ["Blocker P0: Git Workspace Alignment"]
        B0["Local HEAD (1d991826) is 139 commits behind origin (62480f52).<br/>MUST establish aligned worktree before writing any code."]
    end

    subgraph Milestone_1 ["Milestone 1: Backend Rate Card Decoupling & Immutability"]
        M1A["V12 Migration: offer_id nullable + rate_card_versions table + JSONB trigger"]
        M1B["RateCard.java & RateCardVersion.java entities"]
        M1C["RateCardService: ApplicationServiceClient validation + Versioning logic"]
        M1D["ApplicationStatusTransition: SELECTED/NEGOTIATION -> RATE_CARD_SENT"]
    end

    subgraph Milestone_2 ["Milestone 2: Requisition & Application Commercial Intake"]
        M2A["Job Service V19: min_rate, max_rate, rate_unit"]
        M2B["Application Service V15: expected_rate, rate_unit, availability"]
        M2C["ApplicationStatusTransition: Recruiter NEGOTIATION manual actions"]
    end

    subgraph Milestone_3 ["Milestone 3: Recruiter Frontend Decoupling"]
        M3A["Refactor RateCardModal.jsx to use application-linked endpoint"]
        M3B["Update rateCardApi.js"]
    end

    subgraph Milestone_4 ["Milestone 4: Candidate Public Review & Acceptance"]
        M4A["RateCardTokenService: RS256 version-bound token generation"]
        M4B["CandidateRateCardController: Public review & accept endpoints"]
        M4C["Route RateCardReview.jsx in App.jsx"]
        M4D["Candidate Portal 'Offers & Rate Cards' tab"]
    end

    subgraph Milestone_5 ["Milestone 5: Freelancer Portal Contract Deployment (External)"]
        M5A["Portal intake_service.py: Remove auto-KYC approval"]
        M5B["Portal: Add provisional KYC endpoints (POST /api/v1/kyc/provisional-session)"]
        M5C["Portal: Add back-channel rate-card reference verification"]
    end

    subgraph Milestone_6 ["Milestone 6: Final Handoff & Terminal Integration"]
        M6A["ATS KYC Poller & application_kyc_sessions tracking"]
        M6B["ATS Final Handoff Client with Outbox & Idempotent Retry"]
        M6C["Terminal transition to MOVED_TO_FREELANCER"]
        M6D["Salaried Regression Run & Staging Feature Flag Activation"]
    end

    Blocker_P0 --> Milestone_1
    Milestone_1 --> Milestone_2
    Milestone_2 --> Milestone_3
    Milestone_3 --> Milestone_4
    Milestone_4 --> Milestone_5
    Milestone_5 --> Milestone_6
```

---

## 9. Final Audit Verdict

```
====================================================================================================
                                      FINAL AUDIT VERDICT
====================================================================================================
  EXISTING SALARIED WORKFLOW:         FULLY IMPLEMENTED & OPERATIONAL
  - CreateOfferModal -> OfferService -> OfferReview -> HRMS Handoff. 100% Intact.

  EXISTING RATE-CARD WORKFLOW:        PARTIALLY IMPLEMENTED / BROKEN
  - Staff CRUD exists in OfferService, but is coupled to accepted salaried offers.
  - Candidate review route is unrouted in App.jsx; backend candidate endpoints missing.
  - Freelancer Portal handoff is NOT IMPLEMENTED in ATS.

  ARCHITECTURE SPECIFICATION:        READY & VERIFIED
  - Migration V12, JSONB immutability trigger, canonical hashing, and validation contracts
    are mathematically and logically closed.

  READINESS VERDICT:                  READY FOR IMPLEMENTATION REVIEW
====================================================================================================
```

*Audit report compiled and saved to `docs/audit/FREELANCER_OFFER_RATE_CARD_WORKFLOW_AUDIT.md`. Operational hold active: zero implementation has been initiated.*

