# Talent Hiring Platform — Complete Freelancer Recruitment Workflow Gap Analysis

**Document Status:** READ-ONLY Architectural Audit & Implementation Plan  
**Target Revision:** `origin/fix/rate-card-issues` (`62480f52ac34fd2079ac4b829bdd83ebdaa08bae`)  
**Working Directory:** `C:\Users\saiga\IdeaProjects\talent-hiring` (Local HEAD: `1d991826`)  
**Audit Date:** 2026-11-05  
**Classification Standard:** Strictly Evidence-Based (`VERIFIED`, `PARTIALLY IMPLEMENTED`, `NOT IMPLEMENTED`, `PROPOSED`, `UNRESOLVED`)

---

## 1. Executive Summary

This audit evaluates the complete end-to-end recruitment lifecycle for Freelancers across the Talent Hiring platform. The scope spans the entire recruitment journey:

$$\text{Freelancer Job Posting} \longrightarrow \text{Candidate Application} \longrightarrow \text{Screening} \longrightarrow \text{Interview} \longrightarrow \text{Selection} \longrightarrow \text{Rate Negotiation} \longrightarrow \text{Rate Card Creation} \longrightarrow \text{Candidate Review} \longrightarrow \text{Candidate Acceptance} \longrightarrow \text{Freelancer Portal Handoff}$$

### 1.1 Confirmed Business Decisions

| # | Business Area | Confirmed Decision | Platform Impact |
|---|---|---|---|
| **D1** | **Employment Types** | Full-time, Contract, Internship, and Freelancer | Maintained across `JobService`, `OfferService`, and UI. |
| **D2** | **Freelancer Engagement Types** | Hourly, Daily, Weekly, Monthly, and Fixed-price | Replaces salaried "Annual CTC" for all Freelancer requisitions. |
| **D3** | **Freelancer Job Budget** | Numerical minimum and maximum budget range with explicit rate unit | Budget range tied to chosen engagement unit; no annual salary conversions. |
| **D4** | **Rate Negotiation** | Recruiter-owned negotiation phase | Applications enter `NEGOTIATION` after selection prior to Rate Card finalization. |
| **D5** | **Above-Budget Approval** | External approval required, recorded with structured audit evidence | Captures approver identity, approval timestamp, reference ticket, and justification. |
| **D6** | **Freelancer Operations** | Separate Freelancer Portal ownership | Talent Hiring owns hiring lifecycle through acceptance; Freelancer Portal owns post-acceptance onboarding, contracts, KYC, timesheets, and payouts. |

### 1.2 Key Architectural Realities

1. **Job Requisition Posting (`RequirementForm.jsx` / `Job.java`):**
   When `Freelancer` is selected in `RequirementForm.jsx`, the UI merely changes the section title to *"Experience & indicative annual value"* and labels fields as *"Indicative annual value min/max /yr"*, pre-filling placeholders `1200000` and `1900000`. In the backend (`Job.java`), values are stored strictly in `min_salary` and `max_salary`. There are **zero fields** for engagement types (Hourly, Daily, Weekly, Monthly, Fixed-price), rate units, hours caps, timezone, deliverables, or renewal terms.
2. **Candidate Commercial Intake (`CandidateForm.jsx` / `Application.java`):**
   `Candidate.java` represents a single global profile per tenant storing `current_ctc`, `expected_ctc`, and `package_in_lpa`. `Application.java` stores **zero commercial rate fields**. If a candidate applies to multiple jobs, their rate expectation cannot currently be recorded per application.
3. **Multi-Job Application Support (`uk_application_tenant_candidate_job_live`):**
   `application-service` **already supports** one candidate applying for multiple different jobs. The unique constraint in `V7__partial_unique_duplicate_constraint.sql` is scoped to `(tenant_id, candidate_id, job_id) WHERE NOT is_duplicate`. Each application maintains independent status, timeline, interview rounds, and commercial documents.
4. **Recruitment Lifecycle & Interview Reusability:**
   `interview-service` is strictly keyed to `applicationId` (`UUID`). Screening, interview scheduling, scorecard feedback, and selection decisions are completely employment-type agnostic and **100% reusable** for freelancers without creating parallel interview engines.
5. **Rate Card Decoupling Blockers:**
   In `offer-service`, `RateCardService.create` requires an `offerId` and asserts `requireAccepted(offer)`. In PostgreSQL, `rate_cards.offer_id` is defined as `UUID NOT NULL REFERENCES offers(id)`. Direct application-linked rate cards are currently impossible without database migration `V12` and service decoupling.
6. **Candidate Review & Acceptance Gap:**
   `RateCardReview.jsx` exists on disk but is **unrouted in `App.jsx`**. The candidate portal (`CandidateApplicationDetail.jsx`) only displays salaried offers. The Java backend has **zero candidate-facing rate card review or acceptance endpoints**.
7. **Freelancer Portal Boundary:**
   Zero outbound integration exists in ATS. `ApplicationStatus.MOVED_TO_FREELANCER` is defined as an enum value but has **zero transition rules** in `ApplicationStatusTransition.java`.

---

## 2. Audit A — Existing Job-Posting Functionality

### 2.1 Component & Service Map

| Component / File | Repository Path | Exact Line / Reference | Responsibility |
|---|---|---|---|
| **Requisition Page** | `frontend/src/pages/RequirementForm.jsx` | L28–L1149 | Full-page form for `/requirements/new` and `/requirements/:id/edit`. |
| **Constants & Types** | `frontend/src/lib/constants.js` | L8 | Defines `JOB_TYPES = EMPLOYMENT_TYPE_LABELS`. |
| **Employment Vocabulary** | `frontend/src/lib/employmentTypes.js` | L16–L78 | Defines vocabulary: `FULL_TIME`, `PART_TIME`, `CONTRACT`, `CONSULTANT`, `INTERNSHIP`, `TEMPORARY`, `FREELANCER`. |
| **Job DTOs** | `services/job-service/.../dto/CreateJobRequest.java` | L12–L96 | Inbound validation DTO for job creation. |
| **Job Controller** | `services/job-service/.../controller/JobController.java` | L34–L95 | Staff endpoints: `POST /api/v1/jobs`, `PUT /api/v1/jobs/{id}`, etc. |
| **Job Service** | `services/job-service/.../service/JobService.java` | L78–L230 | Business logic: entity mapping, recruiter assignment, version snapshotting. |
| **Job Entity** | `services/job-service/.../entity/Job.java` | L24–L140 | JPA entity mapped to `jobs` table in `job_db`. |
| **DB Migrations** | `services/job-service/.../db/migration/` | `V1` through `V18` | `V17__add_freelancer_employment_type.sql` added `FREELANCER` check constraint. |

### 2.2 What Actually Happens When Employment Types Are Selected

In `frontend/src/pages/RequirementForm.jsx`:

```javascript
// Lines 60-65 in RequirementForm.jsx:
const PAY_BASIS = {
  "Full-time": { label: "Annual CTC", per: "per year", short: "/yr" },
  Contract: { label: "Monthly rate", per: "per month", short: "/mo" },
  Internship: { label: "Monthly stipend", per: "per month", short: "/mo" },
  Freelancer: { label: "Indicative annual value", per: "per year", short: "/yr" },
};
```

1. **Full-time Selected:**
   - Section 2 heading becomes: *"Experience & annual ctc"*.
   - Budget inputs labeled: *"Annual CTC min \*"* and *"Annual CTC max \*"*, placeholder `["1200000", "1900000"]`.
   - Duration field (`contract_months`): **Hidden**.
   - Notice period and shift timings: **Mandatory**.
2. **Contract Selected:**
   - Section 2 heading becomes: *"Experience & monthly rate"*.
   - Budget inputs labeled: *"Monthly rate min \*"* and *"Monthly rate max \*"*, placeholder `["80000", "120000"]`.
   - Duration field (`contract_months`): **Visible and mandatory** (1–120 months).
   - Notice period and shift timings: **Mandatory**.
3. **Internship Selected:**
   - Section 2 heading becomes: *"Experience & monthly stipend"*.
   - Hiring level defaults to *"Fresher"*, pinning minimum experience to `0`.
   - Budget inputs labeled: *"Monthly stipend min \*"* and *"Monthly stipend max \*"*, placeholder `["15000", "25000"]`.
   - Duration field (`contract_months`): **Visible and mandatory** (1–120 months).
4. **Freelancer Selected:**
   - Section 2 heading becomes: *"Experience & indicative annual value"*.
   - Budget inputs labeled: *"Indicative annual value min \*"* and *"Indicative annual value max \*"*.
   - Input placeholders show: `["1200000", "1900000"]` with suffix `/yr`.
   - Duration field (`contract_months`): **Hidden** (`isFixedTerm` returns `false` for `FREELANCER`).
   - Notice period ("30 Days") and shift timings ("General Shift"): **Still required**.
   - No engagement type (hourly/daily/etc.) or billing unit is presented.

### 2.3 Backend Payload & Storage Audit

When `save()` is executed in `RequirementForm.jsx` (L500–L535), the payload submitted to `POST /api/v1/jobs` is:

```json
{
  "client": "HAN Digital",
  "title": "AI Data Annotator",
  "description": "...",
  "employmentType": "FREELANCER",
  "workMode": "REMOTE",
  "minExperienceYears": 1,
  "maxExperienceYears": 3,
  "minSalary": 1200000,
  "maxSalary": 1500000,
  "currency": "INR",
  "shiftTimings": "General Shift (9:30 AM - 6:30 PM IST)",
  "noticePeriod": "30 Days",
  "contractDurationMonths": null,
  "numberOfPositions": 5,
  "requiredSkills": ["Data Annotation", "Python"]
}
```

**Verification Finding `[VERIFIED]`: `Job.java` has no rate or engagement model.**  
The backend persistence layer stores freelancer compensation into `min_salary` and `max_salary` (DECIMAL(12,2)). In `CreateJobRequest.java`:
```java
@AssertTrue(message = "contractDurationMonths is only applicable to CONTRACT or INTERNSHIP employment types")
private boolean isContractDurationValid() {
    return contractDurationMonths == null
            || employmentType == EmploymentType.CONTRACT
            || employmentType == EmploymentType.INTERNSHIP;
}
```
If the frontend were to transmit duration for a Freelancer job, `CreateJobRequest` **actively rejects the request with HTTP 400 Bad Request**.

---

## 3. Audit B — Freelancer Job-Posting Requirements

### 3.1 Field Comparison Across Employment Types

| Field Name | Full-Time | Contract | Internship | Current Freelancer `[VERIFIED]` | Target Freelancer `[PROPOSED]` |
|---|---|---|---|---|---|
| **Client & Role Title** | Mandatory | Mandatory | Mandatory | Mandatory | Mandatory |
| **Department & Location** | Mandatory (unless Remote) | Mandatory (unless Remote) | Mandatory (unless Remote) | Mandatory (unless Remote) | Mandatory (unless Remote) |
| **Work Mode** | Onsite / Hybrid / Remote | Onsite / Hybrid / Remote | Onsite / Hybrid / Remote | Onsite / Hybrid / Remote | Onsite / Hybrid / Remote |
| **Hiring Level & Exp** | Experienced / Fresher | Experienced / Fresher | Default Fresher | Experienced / Fresher | Experienced / Fresher |
| **Compensation Basis** | Annual CTC | Monthly Rate | Monthly Stipend | **Indicative Annual Value** | **Engagement Rate Range** |
| **Engagement Model** | N/A | Fixed Term Contract | Fixed Term Internship | **None (N/A)** | **Hourly / Daily / Weekly / Monthly / Fixed-price** |
| **Rate Unit** | Annual | Monthly | Monthly | **Annual** | **Hour / Day / Week / Month / Project** |
| **Budget Range** | `minSalary` / `maxSalary` | `minSalary` / `maxSalary` | `minSalary` / `maxSalary` | `minSalary` / `maxSalary` | `minRate` / `maxRate` |
| **Duration** | N/A | `contractDurationMonths` | `contractDurationMonths` | **Blocked / Hidden** | `engagementDurationWeeks` / `Months` |
| **Hours Cap** | Standard 40h/wk (implicit) | Standard 40h/wk (implicit) | Standard 40h/wk (implicit) | **None** | `maxBillableHours` / `expectedHoursPerWeek` |
| **Timezone Alignment** | Shift timings | Shift timings | Shift timings | Salaried shift timings | Target Timezone (e.g., IST, EST, UTC) |
| **Renewal Possibility** | N/A | Extension policy | Conversion | **None** | Renewable / Non-renewable / TBD |
| **Scope & Deliverables** | Job description | Job description | Job description | Job description | Scope of Work + Milestone Deliverables |
| **Payment Terms** | Monthly Payroll | Monthly Payroll | Monthly Stipend | **Monthly Payroll** | Net 15 / Net 30 / Bi-weekly / Milestones |

### 3.2 Target Mandatory Matrix per Freelancer Engagement Type

| Field | Hourly | Daily | Weekly | Monthly | Fixed-Price |
|---|---|---|---|---|---|
| `engagementType` | **Mandatory** (`HOURLY`) | **Mandatory** (`DAILY`) | **Mandatory** (`WEEKLY`) | **Mandatory** (`MONTHLY`) | **Mandatory** (`FIXED_PRICE`) |
| `minRate` & `maxRate` | **Mandatory** (> 0) | **Mandatory** (> 0) | **Mandatory** (> 0) | **Mandatory** (> 0) | **Mandatory** (> 0) |
| `rateUnit` | **Mandatory** (`HOUR`) | **Mandatory** (`DAY`) | **Mandatory** (`WEEK`) | **Mandatory** (`MONTH`) | **Mandatory** (`PROJECT`) |
| `currency` | **Mandatory** (ISO 4217) | **Mandatory** (ISO 4217) | **Mandatory** (ISO 4217) | **Mandatory** (ISO 4217) | **Mandatory** (ISO 4217) |
| `expectedStartDate` | **Mandatory** | **Mandatory** | **Mandatory** | **Mandatory** | **Mandatory** |
| `engagementDuration` | Optional | **Mandatory** (Days/Wks) | **Mandatory** (Weeks) | **Mandatory** (Months) | Optional (Target End Date) |
| `expectedHoursPerWeek` | **Mandatory** (1–60) | Optional | **Mandatory** (1–60) | Optional | Optional |
| `maxBillableHours` | **Mandatory** (Cap) | Optional | Optional | Optional | Not Applicable |
| `timeZone` | **Mandatory** | Optional | Optional | Optional | Optional |
| `scopeOfWork` | Optional | Optional | Optional | Optional | **Mandatory** |
| `deliverables` | Optional | Optional | Optional | Optional | **Mandatory** (>=1) |
| `paymentTerms` | **Mandatory** | **Mandatory** | **Mandatory** | **Mandatory** | **Mandatory** |

### 3.3 Dynamic Behavior in `RequirementForm.jsx`

When `Freelancer` is selected:
1. **Section 2 Replaced:**
   Replace *"Experience & annual ctc"* with *"Freelancer Engagement & Budget"*.
   - Renders Engagement Type pills: `Hourly`, `Daily`, `Weekly`, `Monthly`, `Fixed-price`.
   - Rate inputs dynamically labeled by basis: e.g. *"Hourly rate min / max"* with placeholder `["50", "80"] /hr` or *"Fixed project budget min / max"* with placeholder `["50000", "100000"]`.
2. **Section 3 Adapted:**
   Replace Salaried *"Hiring logistics"* (Notice period and Shift timings):
   - For Freelancer, replace *"Notice period"* with *"Availability required"* (Immediate, 1 Week, 2 Weeks).
   - Replace *"Shift timings"* with *"Working hours & Timezone alignment"* (Weekly hours cap + Target timezone).
   - Render *"Engagement Duration & Renewal"* fields.
3. **Sticky Checklist & Meter Updates:**
   - Dynamic checklist removes salaried items ("Notice period", "Shift timings").
   - Injects freelancer validation blocks: "Engagement model & rate", "Hours cap & timezone", "Deliverables & terms".
4. **Live Preview Rail Updates:**
   - Preview card renders badge: `Freelancer · Hourly` or `Freelancer · Fixed-price`.
   - Renders rate row: `USD 60 – 80 /hr (max 40 hrs/wk)` instead of annual LPA.

---

## 4. Audit C — Candidate Application Architecture

### 4.1 Existing Architecture Overview

| Artifact | Repository File Path | Implementation Status |
|---|---|---|
| **Recruiter Application Page** | `frontend/src/pages/CandidateForm.jsx:580–660` | **VERIFIED:** Creates candidate profile via `POST /candidates`, then attaches to job via `POST /applications`. |
| **Candidate Portal Dashboard** | `frontend/src/pages/CandidateDashboard.jsx:25` | **VERIFIED:** Fetches `GET /applications/my-applications`. |
| **Candidate Application Detail** | `frontend/src/pages/CandidateApplicationDetail.jsx:45` | **VERIFIED:** Displays stages 1–5; Step 5 is salaried "Job Offer". |
| **Public Logistics Page** | `frontend/src/pages/public/LogisticsForm.jsx:30` | **VERIFIED:** Public token-gated intake for candidate confirmation. |
| **Application Entity** | `services/application-service/.../Application.java:25` | **VERIFIED:** Table `applications` in `application_db`. |
| **Candidate Entity** | `services/candidate-service/.../Candidate.java:24` | **VERIFIED:** Table `candidates` in `candidate_db`. |
| **Application Controller** | `services/application-service/.../ApplicationController.java:40` | **VERIFIED:** `POST /api/v1/applications`. |

### 4.2 Application Creation Workflow in Code

In `frontend/src/pages/CandidateForm.jsx` (L615–L645):
```javascript
// Step 1: Candidate identity created or looked up
const created = await api.post("/candidates", candidatePayload);
candidateId = created?.data?.id;

// Step 2: Application created under specific job
const appPayload = {
    candidateId,
    jobId: form.job_id,
    source: "PORTAL",
    recruiter: auth.user?.name,
    recruiterUserId: auth.user?.id
};
await api.post("/applications", appPayload);
```

### 4.3 Missing Freelancer Intake Fields

`Application.java` currently stores only operational data (`id`, `candidate_id`, `job_id`, `source`, `status`, `resume_document_id`, `logistics`, `answers`).

**Gap Finding `[VERIFIED]`: Application schema lacks commercial fields.**  
The target freelancer recruitment intake requires capturing commercial expectations **per application**:
- `expected_rate` (DECIMAL(10,2))
- `rate_unit` (VARCHAR(20): `HOUR`, `DAY`, `WEEK`, `MONTH`, `PROJECT`)
- `currency` (VARCHAR(3))
- `availability_date` (DATE)
- `available_hours_per_week` (INTEGER)
- `time_zone` (VARCHAR(50))
- `freelance_experience_years` (NUMERIC(4,1))
- `portfolio_url` (VARCHAR(1000))
- `github_url` (VARCHAR(1000))
- `existing_commitments` (TEXT)

**Validation Invariant `[PROPOSED]`:**
When an application is created against a `FREELANCER` job, `application-service` must query `job-service` and assert:
$$\text{application.rate\_unit} \equiv \text{job.rate\_unit}$$
$$\text{application.currency} \equiv \text{job.currency}$$

---

## 5. Audit D — Multiple Applications and Job Types Analysis

### 5.1 Verification of Mandatory Multi-Job Mandate

**Mandate Requirement:** One candidate must be able to apply for multiple job positions simultaneously across different employment types (e.g. Candidate A applying for Java Dev [Full-time], Python Dev [Contract], and AI Annotator [Freelancer]).

### 5.2 Database & Service Verification `[VERIFIED FACT]`

An inspection of `services/application-service/src/main/resources/db/migration/V7__partial_unique_duplicate_constraint.sql` reveals:

```sql
ALTER TABLE applications
    DROP CONSTRAINT IF EXISTS uk_application_tenant_candidate_job;

CREATE UNIQUE INDEX uk_application_tenant_candidate_job_live
    ON applications (tenant_id, candidate_id, job_id)
    WHERE NOT is_duplicate;
```

And in `ApplicationService.java` (L85–L95):
```java
if (applicationRepository.existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(
        request.getCandidateId(),
        request.getJobId(),
        tenantId)) {
    throw new DuplicateApplicationException("Candidate has already applied to this job");
}
```

### 5.3 Relationship Multiplicity Findings

| Entity / Dimension | Multiplicity | Storage Location | Isolation Level |
|---|---|---|---|
| **Candidate Profile** | 1 per candidate per tenant | `candidate_db.candidates` | Shared identity, contact, master resume. |
| **Applications** | **N per candidate** (1 per job) | `application_db.applications` | **Fully Isolated:** Each has distinct UUID, status, and recruiter. |
| **Status History** | N per application | `application_db.application_status_history` | Scoped to `application_id`. |
| **Interview Pipeline** | N rounds per application | `interview_db.interviews` | `Interview.applicationId` ensures interview schedules and scorecards do not bleed across jobs. |
| **Commercial Outcome** | 1 live commercial doc per app | `offer_db.offers` or `offer_db.rate_cards` | **Strict Isolation Required:** Salaried offer or Rate Card must point to `application_id`. |

**Verdict `[VERIFIED]`: The platform already natively supports multiple applications across different jobs and employment types.**  
The only requirement is that Rate Cards must be keyed to `application_id` rather than candidate identity.

---

## 6. Audit E — Recruitment Lifecycle & Stage Reusability

### 6.1 Lifecycle Stage Mapping

```mermaid
flowchart LR
    A["1. SCREENING<br/>(Resume & Profile)"] --> B["2. SHORTLISTED<br/>(Screening Selected)"]
    B --> C["3. INTERVIEWS<br/>(L1 / L2 / Technical)"]
    C --> D["4. SELECTION<br/>(Candidate Selected)"]
    D --> E["5. NEGOTIATION<br/>(Commercial Terms)"]
    
    E -->|Salaried Requisitions| F["6a. Salaried Offer<br/>(CreateOfferModal)"]
    F --> G["7a. Offer Review & Accept<br/>(OfferReview.jsx)"]
    G --> H["8a. MOVED_TO_HRMS<br/>(HRMS Onboarding)"]
    
    E -->|Freelancer Requisitions| I["6b. Rate Card Creation<br/>(RateCardModal)"]
    I --> J["7b. Candidate Rate Card Review<br/>(RateCardReview.jsx)"]
    J --> K["8b. Rate Card Acceptance<br/>(Token Verified)"]
    K --> L["9b. MOVED_TO_FREELANCER<br/>(Freelancer Portal Handoff)"]
```

### 6.2 Service Reusability Matrix

| Lifecycle Stage | Underlying Service | Status Enum (`ApplicationStatus.java`) | Reusability for Freelancers |
|---|---|---|---|
| **Applied** | `application-service` | `SCREENING` | **100% Reusable** |
| **Screening** | `application-service` / `ai-service` | `SCREENING_SELECTED`, `SCREEN_REJECTED` | **100% Reusable** |
| **HM Review** | `application-service` | `HIRING_MANAGER_REVIEW`, `INTERVIEW_READY` | **100% Reusable** |
| **Interview Scheduling** | `interview-service` | `L1_SCHEDULE`, `L2_SCHEDULE` | **100% Reusable** (Application UUID bound) |
| **Feedback & Scorecard** | `interview-service` | `L1_FEEDBACK`, `L2_FEEDBACK` | **100% Reusable** |
| **Selection** | `application-service` | `SELECTED` | **100% Reusable** |
| **Rate Negotiation** | `application-service` | `NEGOTIATION` | **100% Reusable** (Action `negotiation.start`) |
| **Commercial Creation** | `offer-service` | `RATE_CARD_SENT` (Batch 3) | **Needs Decoupling** (Remove salaried offer gate) |
| **Candidate Decision** | `offer-service` | `RATE_CARD_ACCEPTED` | **Needs Implementation** (Public endpoints missing) |
| **Portal Handoff** | `application-service` | `MOVED_TO_FREELANCER` | **Needs Implementation** (Orphaned status) |

### 6.3 Pipeline Transition Rules Audit (`ApplicationStatusTransition.java`)

In `services/application-service/.../ApplicationStatusTransition.java`:

```java
// Lines 340-345 in ApplicationStatusTransition.java:
addSystemRule(ApplicationStatus.OFFER_ACCEPTED, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND);
addSystemRule(ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED, Action.RATE_CARD_ACCEPT);
```

**Fatal Defect Finding `[VERIFIED]`: Rate card milestone requires salaried offer acceptance.**  
`RATE_CARD_SENT` can currently only transition from `OFFER_ACCEPTED`. When a recruiter issues a rate card for a freelancer application that is in `SELECTED` or `NEGOTIATION`, `HiringOutcomeService` throws:
```
409 Conflict: "The application is in status SELECTED, not at the rate-card stage."
```
Furthermore, `MOVED_TO_FREELANCER` has **zero registered transition rules** in `ApplicationStatusTransition.java`.

---

## 7. Audit F — Make Offer and Rate Card Integration

### 7.1 Existing Component & Endpoint Inventory

| Functional Capability | Current Implementation Status | Exact Source File & Line | Target Freelancer Behavior |
|---|---|---|---|
| **Make Offer Action** | `IMPLEMENTED (Salaried Only)` | `JavaOffersSection.jsx:45` | Salaried jobs open `CreateOfferModal`. Freelancer jobs directly open `RateCardModal`. |
| **Rate Card Action** | `BLOCKED (Offer Dependent)` | `RateCardModal.jsx:70` | Must create rate card directly from application without requiring salaried offer. |
| **Rate Card Creation API** | `COUPLED TO OFFER` | `RateCardController.java:70`<br/>`POST /api/v1/rate-cards` | Create `POST /api/v1/applications/{applicationId}/rate-cards`. |
| **Rate Card DB Schema** | `COUPLED TO OFFER` | `db/migration/V8__create_rate_cards.sql:16` | `offer_id` is `NOT NULL REFERENCES offers(id)`. Must become nullable in `V12`. |
| **Above-Budget Approval** | `NOT IMPLEMENTED` | N/A | Schema and DTOs lack approver name, ticket reference, and justification notes. |
| **Candidate Review Route** | `NOT OPERATIONAL` | `RateCardReview.jsx`<br/>(`App.jsx` line 30–80) | Unrouted in `App.jsx`. Must route to `/#/rate-cards/review?token=`. |
| **Candidate Review API** | `NOT IMPLEMENTED in Java` | `candidateApi.js:18` | Calls legacy Python `/rate-card-response/{token}`. Needs Java endpoint `GET /api/v1/rate-cards/public/review`. |
| **Candidate Accept API** | `NOT IMPLEMENTED in Java` | `candidateApi.js:19` | Calls legacy Python `/rate-card-response/{token}/accept`. Needs Java endpoint `POST /api/v1/rate-cards/public/respond`. |
| **Candidate Portal Tab** | `NOT IMPLEMENTED` | `CandidateApplicationDetail.jsx:20` | Candidate portal Step 5 is salaried only; must support Rate Card review and acceptance. |

### 7.2 The Rate Card Catch-22

The system currently traps recruiters in an impossible state:
1. `OfferService.java` has a configuration flag `offer.offers.freelancer-requires-rate-card` (default: `false`).
2. If set to `true`, creating a salaried offer on a Freelancer requisition throws:
   `409 Conflict: "Freelancer requisitions use a Rate Card instead of an Offer."`
3. But `RateCardService.create()` calls `requireAccepted(offer)` and `rate_cards.offer_id` is `NOT NULL`.
4. Therefore: A rate card cannot be created without an accepted offer, but an offer cannot be created for a freelancer!

---

## 8. Audit G — Freelancer Portal Boundary & Responsibility

### 8.1 System Ownership Matrix

```mermaid
flowchart TD
    subgraph Talent_Hiring ["Talent Hiring Platform (ATS)"]
        TH1["Job Requisition & Budget Range"]
        TH2["Application Sourcing & Intake"]
        TH3["AI Screening & Profiling"]
        TH4["Interview Rounds & Scorecards"]
        TH5["Recruiter Negotiation"]
        TH6["Rate Card Generation & Versioning"]
        TH7["Above-Budget Approval Audit"]
        TH8["Candidate Review & Acceptance"]
        TH9["Handoff Outbox Event"]
    end

    subgraph Freelancer_Portal ["Freelancer Portal (External Operations)"]
        FP1["Freelancer Onboarding & Profile Setup"]
        FP2["KYC & Identity Verification"]
        FP3["Master Services Agreement (MSA) & Contracts"]
        FP4["Project Assignment & Work Orders"]
        FP5["Weekly Timesheets & Task Logging"]
        FP6["Milestone Approval"]
        FP7["Invoicing & Tax Deductions"]
        FP8["Payment Processing & Payouts"]
    end

    TH9 -->|Outbox Relay / Webhook| FP1
    TH9 -.->|Reference UUID| FP4
```

### 8.2 Boundary Rules & Guardrails

1. **Zero Duplicate KYC in Talent Hiring:**
   Talent Hiring must not perform KYC document collection or banking verification. All KYC is owned exclusively by the Freelancer Portal.
2. **Zero Duplicate Invoicing or Timesheet Tracking:**
   Talent Hiring completes its commercial responsibility when the candidate accepts the Rate Card.
3. **Idempotent Handoff Contract:**
   When an application reaches `RATE_CARD_ACCEPTED`:
   - ATS records an outbound event in `application_handoff_outbox`.
   - The event transmits: `applicationId`, `candidateId`, `jobId`, `rateCardId`, `rateCardVersion`, agreed commercial terms (`rate`, `rateUnit`, `currency`, `maxHours`), candidate contact info, and hiring manager details.
   - Upon confirmed acknowledgement from Freelancer Portal, application advances to terminal status `MOVED_TO_FREELANCER`.

---

## 9. Comprehensive Gap Classification Table

Every finding is classified strictly into:
- **`VERIFIED`**: Proven fact verified directly from repository code.
- **`PARTIALLY IMPLEMENTED`**: Foundation exists but incomplete or inactive.
- **`NOT IMPLEMENTED`**: Zero code exists in the repository.
- **`PROPOSED`**: Target architectural design proposed to close a gap.
- **`UNRESOLVED`**: External dependency or ambiguous business question requiring stakeholder decision.

| # | Workflow Phase | Finding Description | Status | Exact Repository Path & Evidence |
|---|---|---|---|---|
| **1** | Job Posting | `FREELANCER` exists in `ck_jobs_employment_type` | `VERIFIED` | `services/job-service/src/main/resources/db/migration/V17__add_freelancer_employment_type.sql` |
| **2** | Job Posting | Requisition form displays salaried CTC for Freelancer | `VERIFIED` | `frontend/src/pages/RequirementForm.jsx:64` (`PAY_BASIS["Freelancer"]`) |
| **3** | Job Posting | Job entity stores only `min_salary`, `max_salary` | `VERIFIED` | `services/job-service/.../entity/Job.java:82` |
| **4** | Job Posting | Duration rejected for Freelancer requisitions | `VERIFIED` | `services/job-service/.../dto/CreateJobRequest.java:125` (`isContractDurationValid`) |
| **5** | Job Posting | Engagement types (Hourly/Daily/Weekly/Monthly/Fixed) | `NOT IMPLEMENTED` | Missing from `Job.java`, `CreateJobRequest.java`, and `RequirementForm.jsx`. |
| **6** | Job Posting | Rate unit, hours cap, timezone, deliverables schema | `NOT IMPLEMENTED` | No columns in `jobs` or `job_versions` tables. |
| **7** | Application | Multi-job applications for 1 candidate supported | `VERIFIED` | `services/application-service/.../db/migration/V7__partial_unique_duplicate_constraint.sql` |
| **8** | Application | Commercial rate intake on Application entity | `NOT IMPLEMENTED` | `services/application-service/.../entity/Application.java` has 0 rate fields. |
| **9** | Recruitment | Screening and Interview stages reuse for Freelancer | `VERIFIED` | `services/interview-service/.../entity/Interview.java:30` (Keyed to `applicationId`). |
| **10** | Negotiation | Recruiter negotiation stage in pipeline | `VERIFIED` | `ApplicationStatusTransition.java:185` (`negotiation.start`, `selection.confirm`). |
| **11** | Rate Card | Rate card table exists with versioning | `VERIFIED` | `services/offer-service/.../db/migration/V8__create_rate_cards.sql:10` |
| **12** | Rate Card | Rate card requires accepted salaried offer | `VERIFIED` | `services/offer-service/.../service/RateCardService.java:128` (`requireAccepted(offer)`). |
| **13** | Rate Card | `rate_cards.offer_id` is non-nullable foreign key | `VERIFIED` | `services/offer-service/.../db/migration/V8__create_rate_cards.sql:16` (`offer_id UUID NOT NULL`). |
| **14** | Rate Card | Direct application-linked rate card API | `NOT IMPLEMENTED` | Missing `POST /api/v1/applications/{applicationId}/rate-cards`. |
| **15** | Rate Card | Immutable historical version table (`rate_card_versions`) | `NOT IMPLEMENTED` | Current `rate_cards` updates rows in place. |
| **16** | Rate Card | Above-budget approval structured audit capture | `NOT IMPLEMENTED` | No approver fields in `rate_cards` table or `CreateRateCardRequest.java`. |
| **17** | Candidate Review | Candidate public rate card route | `NOT IMPLEMENTED` | `RateCardReview.jsx` exists on disk but is unrouted in `frontend/src/App.jsx`. |
| **18** | Candidate Review | Java backend candidate review endpoints | `NOT IMPLEMENTED` | `candidateApi.js:18` targets legacy Python `/rate-card-response/{token}`. |
| **19** | Candidate Portal | Rate card review in Candidate Portal dashboard | `NOT IMPLEMENTED` | `CandidateApplicationDetail.jsx:45` only fetches salaried offers. |
| **20** | Portal Handoff | ATS outbox dispatcher to Freelancer Portal | `NOT IMPLEMENTED` | Zero HTTP clients or outbox tables in ATS targeting Freelancer Portal. |
| **21** | Portal Handoff | Pipeline transition to `MOVED_TO_FREELANCER` | `NOT IMPLEMENTED` | Enum exists in `ApplicationStatus.java`, but 0 transition rules exist. |
| **22** | Git Workspace | Working directory 139 commits behind origin | `VERIFIED BLOCKER` | Local HEAD `1d991826` vs origin `62480f52ac34fd2079ac4b829bdd83ebdaa08bae`. |

---

## 10. Frontend Files and Components Inventory

### 10.1 Required Frontend Changes

| Component / File Path | Current Status | Required Modifications |
|---|---|---|
| `frontend/src/pages/RequirementForm.jsx` | `VERIFIED (Salaried Bias)` | Add engagement type pills, dynamic rate inputs by basis, hours cap, timezone, deliverables, and adapt completion checklist. |
| `frontend/src/lib/employmentTypes.js` | `VERIFIED` | Add helper functions: `isFreelancer()`, `freelancerRateUnits()`, `freelancerBases()`. |
| `frontend/src/pages/CandidateForm.jsx` | `VERIFIED (Profile Only)` | When selected job is `FREELANCER`, display commercial intake fields (expected rate, rate unit, availability, portfolio). |
| `frontend/src/pages/Candidates.jsx` | `VERIFIED` | Pass `applicationId` to `RateCardModal` instead of candidate-only object. |
| `frontend/src/modals/CandidateDetailModal.jsx` | `VERIFIED` | Update "Offers" tab to render "Offers & Rate Cards" based on job employment type. |
| `frontend/src/modals/RateCardModal.jsx` | `VERIFIED (Offer Dependent)` | Decouple from `acceptedOffers`. Load directly via `applicationId`. Add above-budget approval capture. |
| `frontend/src/lib/rateCardApi.js` | `VERIFIED` | Add application-linked API: `createApplicationRateCard(applicationId, data)`. |
| `frontend/src/lib/candidateApi.js` | `VERIFIED (Legacy Python)` | Repoint `getRateCard(token)` and `acceptRateCard(token)` to Java public endpoints. |
| `frontend/src/pages/public/RateCardReview.jsx` | `VERIFIED (Unrouted)` | Connect to Java public API contract; add rate unit display. |
| `frontend/src/App.jsx` | `VERIFIED` | Register public route `<Route path="/rate-cards/review" element={<RateCardReview />} />`. |
| `frontend/src/pages/CandidateApplicationDetail.jsx` | `VERIFIED (Salaried Only)` | Add Rate Card display and decision actions for Step 5 when application is for a Freelancer job. |

---

## 11. Backend Services, Endpoints and DTOs

### 11.1 `job-service` Inventory

- **Entity:** `Job.java`, `JobVersion.java`
- **Controller:** `JobController.java`
- **Service:** `JobService.java`
- **Target DTO Additions:**
  ```java
  public class CreateJobRequest {
      // Freelancer extensions
      private FreelancerEngagementType engagementType; // HOURLY, DAILY, WEEKLY, MONTHLY, FIXED_PRICE
      private BigDecimal minRate;
      private BigDecimal maxRate;
      private RateUnit rateUnit; // HOUR, DAY, WEEK, MONTH, PROJECT
      private Integer maxBillableHours;
      private Integer expectedHoursPerWeek;
      private String timeZone;
      private String renewalPossibility;
      private String scopeOfWork;
      private List<String> deliverables;
      private String paymentTerms;
  }
  ```
- **Endpoints to Support:**
  - `POST /api/v1/jobs` (Persist freelancer fields)
  - `PUT /api/v1/jobs/{id}` (Update freelancer fields)
  - `GET /api/v1/jobs/{id}` (Return `JobResponse` with freelancer fields)

### 11.2 `application-service` Inventory

- **Entity:** `Application.java`, `ApplicationStatusHistory.java`
- **Controller:** `ApplicationController.java`, `InternalHiringOutcomeController.java`
- **Service:** `ApplicationService.java`, `HiringOutcomeService.java`, `ApplicationStatusTransition.java`
- **Target DTO Additions:**
  ```java
  public class CreateApplicationRequest {
      // Commercial intake extensions
      private BigDecimal expectedRate;
      private String rateUnit;
      private String currency;
      private LocalDate availabilityDate;
      private Integer availableHoursPerWeek;
      private String timeZone;
      private String portfolioUrl;
      private String githubUrl;
      private String existingCommitments;
  }
  ```
- **Transition Rule Additions (`ApplicationStatusTransition.java`):**
  - `addSystemRule(ApplicationStatus.SELECTED, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND)`
  - `addSystemRule(ApplicationStatus.NEGOTIATION, ApplicationStatus.RATE_CARD_SENT, Action.RATE_CARD_SEND)`
  - `addSystemRule(ApplicationStatus.RATE_CARD_SENT, ApplicationStatus.RATE_CARD_ACCEPTED, Action.RATE_CARD_ACCEPT)`
  - `addSystemRule(ApplicationStatus.RATE_CARD_ACCEPTED, ApplicationStatus.MOVED_TO_FREELANCER, Action.PORTAL_HANDOFF)`

### 11.3 `offer-service` Inventory

- **Entity:** `RateCard.java`, `RateCardVersion.java` (New child entity)
- **Controllers:**
  - `RateCardController.java` (Staff endpoints)
  - `PublicRateCardController.java` (New candidate public endpoints)
- **Services:**
  - `RateCardService.java`
  - `RateCardTokenService.java` (New RS256 token generator)
  - `RateCardOutcomeEvents.java` (Emits `RateCardSent` and `RateCardAccepted` outbox events)
- **Endpoints to Support:**
  - `POST /api/v1/applications/{applicationId}/rate-cards` (Create direct rate card)
  - `GET /api/v1/applications/{applicationId}/rate-cards` (List rate cards for application)
  - `GET /api/v1/rate-cards/public/review?token={token}` (Candidate public review)
  - `POST /api/v1/rate-cards/public/respond` (Candidate public accept/reject)

---

## 12. Database Schema and Migration Findings

### 12.1 `job-service` Migration `V19__add_freelancer_job_engagement_fields.sql`

```sql
ALTER TABLE jobs
    ADD COLUMN engagement_type VARCHAR(20),
    ADD COLUMN min_rate NUMERIC(12, 2),
    ADD COLUMN max_rate NUMERIC(12, 2),
    ADD COLUMN rate_unit VARCHAR(20),
    ADD COLUMN max_billable_hours INTEGER,
    ADD COLUMN expected_hours_per_week INTEGER,
    ADD COLUMN time_zone VARCHAR(50),
    ADD COLUMN renewal_possibility VARCHAR(30),
    ADD COLUMN scope_of_work TEXT,
    ADD COLUMN deliverables JSONB,
    ADD COLUMN payment_terms VARCHAR(100);

ALTER TABLE jobs
    ADD CONSTRAINT ck_jobs_freelancer_rates
    CHECK (
        (employment_type <> 'FREELANCER') OR
        (min_rate IS NOT NULL AND max_rate IS NOT NULL AND max_rate >= min_rate AND rate_unit IS NOT NULL)
    );

ALTER TABLE job_versions
    ADD COLUMN engagement_type VARCHAR(20),
    ADD COLUMN min_rate NUMERIC(12, 2),
    ADD COLUMN max_rate NUMERIC(12, 2),
    ADD COLUMN rate_unit VARCHAR(20),
    ADD COLUMN max_billable_hours INTEGER,
    ADD COLUMN expected_hours_per_week INTEGER,
    ADD COLUMN time_zone VARCHAR(50),
    ADD COLUMN renewal_possibility VARCHAR(30),
    ADD COLUMN scope_of_work TEXT,
    ADD COLUMN deliverables JSONB,
    ADD COLUMN payment_terms VARCHAR(100);
```

### 12.2 `application-service` Migration `V15__add_freelancer_application_fields.sql`

```sql
ALTER TABLE applications
    ADD COLUMN expected_rate NUMERIC(12, 2),
    ADD COLUMN rate_unit VARCHAR(20),
    ADD COLUMN currency VARCHAR(3),
    ADD COLUMN availability_date DATE,
    ADD COLUMN available_hours_per_week INTEGER,
    ADD COLUMN time_zone VARCHAR(50),
    ADD COLUMN freelance_experience_years NUMERIC(4, 1),
    ADD COLUMN portfolio_url VARCHAR(1000),
    ADD COLUMN github_url VARCHAR(1000),
    ADD COLUMN existing_commitments TEXT;

CREATE TABLE application_handoff_outbox (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id VARCHAR(100) NOT NULL,
    application_id UUID NOT NULL,
    event_type VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    retry_count INTEGER NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX ix_handoff_outbox_pending ON application_handoff_outbox (status, created_at)
    WHERE status IN ('PENDING', 'RETRY');
```

### 12.3 `offer-service` Migration `V12__decouple_rate_cards_from_offers.sql`

```sql
-- Step 1: Make offer_id nullable
ALTER TABLE rate_cards ALTER COLUMN offer_id DROP NOT NULL;

-- Step 2: Add above-budget approval fields
ALTER TABLE rate_cards
    ADD COLUMN above_budget_approved BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN above_budget_approver_id INTEGER,
    ADD COLUMN above_budget_approver_name VARCHAR(255),
    ADD COLUMN above_budget_approval_ref VARCHAR(100),
    ADD COLUMN above_budget_justification TEXT,
    ADD COLUMN opt_lock_version INTEGER NOT NULL DEFAULT 1;

-- Step 3: Create partial unique index on application_id for live cards
CREATE UNIQUE INDEX uq_rate_cards_tenant_application_live
    ON rate_cards (tenant_id, application_id)
    WHERE status IN ('DRAFT', 'SENT', 'REVISION_REQUESTED', 'ACCEPTED');

-- Step 4: Create immutable versions child table
CREATE TABLE rate_card_versions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    rate_card_id UUID NOT NULL REFERENCES rate_cards(id) ON DELETE CASCADE,
    tenant_id VARCHAR(100) NOT NULL,
    version INTEGER NOT NULL,
    rate_amount NUMERIC(12, 2) NOT NULL,
    rate_unit VARCHAR(20) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    weekly_hours_cap INTEGER,
    start_date DATE NOT NULL,
    end_date DATE,
    version_status VARCHAR(20) NOT NULL,
    payload_hash VARCHAR(64) NOT NULL,
    created_by_user_id INTEGER NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_rate_card_versions_card_version UNIQUE (rate_card_id, version)
);
```

---

## 13. Existing Tests and Missing Test Coverage

### 13.1 Existing Test Inventory

| Service | Test Class / File | Coverage Area | Status |
|---|---|---|---|
| `job-service` | `JobControllerTest.java` | Staff job CRUD, validation | Operational |
| `job-service` | `FreelancerEmploymentTypeMigrationTest.java` | `V17` CHECK constraint | Operational |
| `application-service` | `ApplicationPipelineIntegrationTest.java` | Stage transitions | Operational |
| `application-service` | `HiringOutcomeIntegrationTest.java` | Inbound rate card events | Operational (Salaried only) |
| `offer-service` | `OfferControllerIntegrationTest.java` | Salaried offer lifecycle | Operational |
| `offer-service` | `RateCardRulesTest.java` | Billing types and caps | Operational |
| `offer-service` | `OutboxRelayRateCardSwitchTest.java` | Event relay | Operational |
| `frontend` | `RequirementForm.test.jsx` | Requisition UI validation | Operational |
| `frontend` | `RateCardModal.test.jsx` | Rate card form | Operational (Mock-only) |
| `frontend` | `RateCardReview.test.jsx` | Review page | Mock-only (Unrouted) |

### 13.2 Required Test Coverage Additions

1. **`job-service`:**
   - `FreelancerJobValidationTest`: Validates engagement types, budget min/max, rate units, and rejection of negative rates.
   - `FreelancerJobVersionSnapshotTest`: Verifies freelancer engagement fields snapshot into `job_versions`.
2. **`application-service`:**
   - `FreelancerApplicationCommercialIntakeTest`: Validates expected rate, matching rate unit to job, and currency consistency.
   - `MultiJobApplicationIsolationTest`: Asserts one candidate applying to 3 different employment types retains separate state and history.
   - `FreelancerStatusTransitionTest`: Tests `SELECTED` / `NEGOTIATION` $\rightarrow$ `RATE_CARD_SENT` $\rightarrow$ `RATE_CARD_ACCEPTED` $\rightarrow$ `MOVED_TO_FREELANCER`.
3. **`offer-service`:**
   - `DirectApplicationRateCardIntegrationTest`: Asserts creation without `offerId`.
   - `AboveBudgetApprovalEvidenceTest`: Asserts rates exceeding job max ceiling require structured approver details.
   - `RateCardImmutabilityTriggerTest`: Verifies SQL trigger prevents in-place tampering of `rate_card_versions`.
   - `CanonicalPayloadHashingTest`: Verifies SHA-256 payload hash calculation matches PostgreSQL native expression.
   - `CandidatePublicRateCardReviewIntegrationTest`: Tests token-gated public retrieval and accept/reject replay protection.
4. **`frontend`:**
   - `RequirementForm.freelancer.test.jsx`: Tests dynamic rendering of engagement models and rate basis.
   - `RateCardModal.decoupled.test.jsx`: Tests creating rate card without salaried offer dependency.
   - `RateCardReview.public.test.jsx`: End-to-end component test with real router context.

---

## 14. Security and Authorization Findings

### 14.1 Multi-Tenant Data Segregation

1. **Authoritative JWT Tenant Extraction:**
   Every staff call must derive `tenant_id` exclusively from verified JWT claims (`principal.tenantId()`). Frontend-supplied `tenantId` in request bodies must be completely ignored.
2. **Cross-Tenant Attack Prevention:**
   When creating a Rate Card (`POST /api/v1/applications/{appId}/rate-cards`), `offer-service` calls `application-service` passing the caller's JWT. If the application belongs to another tenant, `application-service` returns `404 Not Found`.

### 14.2 Candidate Public Token Security

1. **RS256 Asymmetric Cryptographic Signing:**
   Candidate rate-card review links must use short-lived, digitally signed JWT tokens containing:
   - `sub`: `applicationId`
   - `cardId`: `rateCardId`
   - `version`: `currentVersion`
   - `hash`: `payloadHash`
   - `exp`: 7 days from issuance
2. **Version-Bound Tamper Evidence:**
   If a recruiter issues a revision (bumping version from v1 to v2), the candidate clicking the v1 link must be rejected with:
   `409 Conflict: "This rate card has been superseded by a newer version."`
3. **Anti-Tampering Canonical Payload Hashing:**
   Every version stores a deterministic SHA-256 hash of its commercial terms. Upon acceptance, the hash in the token is compared against the database row. Any mismatch aborts acceptance with `422 Unprocessable Entity`.

---

## 15. Exact Implementation Gaps

| Gap ID | Component / Area | Description of Gap | Severity | Required Action |
|---|---|---|---|---|
| **GAP-01** | `job-service` | `jobs` table has no engagement type or rate unit columns. | **CRITICAL** | Apply migration `V19`; extend `Job.java` and `CreateJobRequest.java`. |
| **GAP-02** | `RequirementForm.jsx` | Displays indicative annual CTC and hides duration for Freelancers. | **HIGH** | Refactor Section 2 to render dynamic engagement models and rate units. |
| **GAP-03** | `application-service` | `applications` table has no commercial intake fields. | **HIGH** | Apply migration `V15`; update `CreateApplicationRequest.java`. |
| **GAP-04** | `application-service` | Transition rules trap rate cards under `OFFER_ACCEPTED`. | **CRITICAL** | Add system rules in `ApplicationStatusTransition.java` for `SELECTED`/`NEGOTIATION`. |
| **GAP-05** | `application-service` | `MOVED_TO_FREELANCER` has zero transitions or handoff logic. | **HIGH** | Add transition rule and create `application_handoff_outbox`. |
| **GAP-06** | `offer-service` | `rate_cards.offer_id` is NOT NULL; service requires accepted offer. | **CRITICAL** | Apply migration `V12`; decouple `RateCardService.java`. |
| **GAP-07** | `offer-service` | Missing version snapshotting and immutable version table. | **CRITICAL** | Implement `RateCardVersion.java` and canonical hashing. |
| **GAP-08** | `offer-service` | Missing above-budget approval evidence capture. | **MEDIUM** | Add approval fields to `rate_cards` and check against job max rate. |
| **GAP-09** | `offer-service` | Zero Java candidate public review/accept endpoints. | **CRITICAL** | Build `PublicRateCardController.java` and `RateCardTokenService.java`. |
| **GAP-10** | `frontend` | `RateCardReview.jsx` unrouted in `App.jsx`. | **HIGH** | Add route in `App.jsx` pointing to `/rate-cards/review`. |
| **GAP-11** | `frontend` | `RateCardModal.jsx` fails without accepted salaried offer. | **CRITICAL** | Refactor to mount under `applicationId` and call decoupled endpoint. |
| **GAP-12** | `frontend` | Candidate Portal Step 5 does not support Rate Cards. | **MEDIUM** | Extend `CandidateApplicationDetail.jsx` to render Rate Cards. |
| **GAP-13** | Integration | Zero outbound handoff client to Freelancer Portal. | **HIGH** | Implement `FreelancerPortalHandoffRelay` with idempotent retries. |

---

## 16. Dependency-Ordered Implementation Plan

```mermaid
flowchart TD
    subgraph Blocker_0 ["Phase 0: Workspace Alignment (Mandatory Prerequisite)"]
        P0["Align Git branch 'fix/rate-card-issues' with origin (62480f52).<br/>Resolve 139 diverged commits before modifying any code."]
    end

    subgraph Phase_1 ["Phase 1: Database Migrations & Entities"]
        P1A["job-service: V19__add_freelancer_job_engagement_fields.sql"]
        P1B["application-service: V15__add_freelancer_application_fields.sql"]
        P1C["offer-service: V12__decouple_rate_cards_from_offers.sql"]
    end

    subgraph Phase_2 ["Phase 2: Core Backend Decoupling & Services"]
        P2A["job-service: Update Job.java, CreateJobRequest, and JobService"]
        P2B["application-service: Update Application.java, CreateApplicationRequest"]
        P2C["application-service: ApplicationStatusTransition (SELECTED/NEGOTIATION -> RATE_CARD_SENT)"]
        P2D["offer-service: RateCardService decoupling + RateCardVersion entity"]
        P2E["offer-service: Canonical SHA-256 payload hashing + Above-budget validation"]
    end

    subgraph Phase_3 ["Phase 3: Recruiter Frontend Refactoring"]
        P3A["RequirementForm.jsx: Dynamic Freelancer engagement models & rate inputs"]
        P3B["CandidateForm.jsx: Commercial intake fields for Freelancer requisitions"]
        P3C["RateCardModal.jsx: Decouple from offers; mount via applicationId"]
        P3D["Candidates.jsx & CandidateDetailModal.jsx: Mount Rate Card by application"]
    end

    subgraph Phase_4 ["Phase 4: Candidate Public Review & Portal Integration"]
        P4A["offer-service: PublicRateCardController (GET /review, POST /respond)"]
        P4B["offer-service: RateCardTokenService (RS256 version-bound token generation)"]
        P4C["frontend: Register /rate-cards/review in App.jsx"]
        P4D["frontend: Repoint candidateApi.js to Java public endpoints"]
        P4E["frontend: CandidateApplicationDetail.jsx Rate Card tab"]
    end

    subgraph Phase_5 ["Phase 5: Freelancer Portal Boundary & Handoff"]
        P5A["application-service: application_handoff_outbox table & scheduler"]
        P5B["application-service: Handoff client with idempotent correlation ID"]
        P5C["application-service: Transition to MOVED_TO_FREELANCER upon dispatch"]
    end

    subgraph Phase_6 ["Phase 6: Verification & End-to-End Regression"]
        P6A["Execute Freelancer end-to-end recruitment integration tests"]
        P6B["Execute Salaried recruitment regression suite (Zero regression)"]
    end

    Blocker_0 --> Phase_1
    Phase_1 --> Phase_2
    Phase_2 --> Phase_3
    Phase_3 --> Phase_4
    Phase_4 --> Phase_5
    Phase_5 --> Phase_6
```

---

## 17. Acceptance Criteria

| Stage | Verification Scenario | Expected System Result |
|---|---|---|
| **1. Job Posting** | Recruiter selects "Freelancer" and "Hourly" in `RequirementForm.jsx`. | Form dynamically displays hourly rate range ($60–$80/hr), hours cap (40h/wk), timezone (EST), and duration. Indicative annual CTC is hidden. |
| **2. Job Persistence** | Recruiter posts the requirement. | `jobs` row created with `employment_type = 'FREELANCER'`, `min_rate = 60.00`, `max_rate = 80.00`, `rate_unit = 'HOUR'`. Status is immediately `ACTIVE`. |
| **3. Application** | Candidate applies or is added to the Freelancer job. | Candidate profile created in `candidate_db`; Application row created in `application_db` with `expected_rate = 70.00`, `rate_unit = 'HOUR'`. Status is `SCREENING`. |
| **4. Multi-Job** | Same candidate applies for a Full-time Java Developer job. | Second Application row created under `(candidate_id, java_job_id)`. First freelancer application remains completely independent. |
| **5. Interview** | Recruiter schedules L1 interview for freelancer application. | `interview-service` schedules interview under `applicationId`; scorecard submitted; application advances to `L1_SELECTED` $\rightarrow$ `SELECTED`. |
| **6. Negotiation** | Recruiter moves candidate to Negotiation. | Application status moves to `NEGOTIATION`. Recruiter agrees on $75.00/hr. |
| **7. Rate Card (Standard)** | Recruiter creates Rate Card for $75.00/hr. | Rate card created in `DRAFT` status directly linked to `application_id`. `offer_id` is null. Salaried offer is not created. |
| **8. Rate Card (Above Budget)** | Recruiter enters $95.00/hr (exceeds $80 max ceiling). | Form requires approver name, ticket ref, and notes. Rate card records structured approval evidence. |
| **9. Rate Card Send** | Recruiter clicks "Send Rate Card". | Card moves to `SENT`. Version 1 snapshot persisted with SHA-256 hash. Public RS256 token generated. Application advances to `RATE_CARD_SENT`. |
| **10. Candidate Review** | Candidate opens emailed link or Candidate Portal. | Navigates to `/rate-cards/review?token=...`. Sees $75.00/hr, 40h/wk cap. Terms match tamper-proof hash. |
| **11. Candidate Accept** | Candidate clicks "Accept". | Rate card moves to `ACCEPTED`. Internal event updates application status to `RATE_CARD_ACCEPTED`. |
| **12. Portal Handoff** | System processes acceptance. | Outbox dispatcher transmits handoff payload to Freelancer Portal. Application advances to `MOVED_TO_FREELANCER`. |
| **13. Salaried Regression** | Recruiter posts Full-time job and issues offer. | CreateOfferModal, OfferReview, and HRMS handoff operate with 100% fidelity. |

---

## 18. Risks and Unresolved Questions

### 18.1 Technical & Operational Risks

1. **Git Alignment Risk (`Blocker P0`):**
   The local working branch `fix/rate-card-issues` is 139 commits behind `origin/fix/rate-card-issues`. No code implementation should begin without establishing an aligned worktree to prevent catastrophic merge collisions.
2. **Database Rollback Risk:**
   Once `V12` runs and direct freelancer rate cards are created, `offer_id` contains nulls. Any naive emergency rollback script attempting `ALTER TABLE rate_cards ALTER COLUMN offer_id SET NOT NULL` will fail catastrophically and destroy freelancer commercial data. The 3-tier rollback procedure specified in Section 3 of `FREELANCER_OFFER_RATE_CARD_WORKFLOW_AUDIT.md` must be followed.
3. **External Freelancer Portal API Availability:**
   If the external Freelancer Portal backend is temporarily unreachable, Talent Hiring must rely on its transactional outbox (`application_handoff_outbox`) with exponential backoff rather than failing synchronously.

### 18.2 Unresolved Business Questions

| # | Question for Stakeholder Approval | Current Assumption in Plan | Alternative Option |
|---|---|---|---|
| **Q1** | Can a Freelancer application be hired without any interview rounds (direct selection from screening)? | Assumed **Yes**: Staff can move from `SCREENING_SELECTED` directly to `NEGOTIATION` or `SELECTED`. | Enforce at least one screening call before negotiation. |
| **Q2** | Who possesses authority to approve above-budget freelancer rates? | External approver recorded as text/user ID reference with justification notes. | Build formal in-app approval workflow inside Talent Hiring. |
| **Q3** | Should candidate rate-card review links expire after 7 days or 14 days? | Assumed **7 days** (consistent with salaried offers). | Configurable per tenant via `settings.py`. |
| **Q4** | In the Candidate Portal, should candidates see their Rate Card and Salaried Offers in a single unified "Offers & Rate Cards" tab? | Assumed **Yes**: Tab dynamically renders based on whether the document is an Offer or a Rate Card. | Separate "Offers" and "Rate Cards" into two distinct portal tabs. |

---

*Report compiled and verified under READ-ONLY conditions. No source files, configurations, or database schemas have been altered.*

