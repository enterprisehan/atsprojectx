# Complete E2E Hiring Workflow Continuation Report: Interview & Offer Lifecycle

**Date:** 2026-11-04  
**Environment:** Local Development Environment running on Docker Compose  
**API Gateway Base URL:** `http://localhost:8080/api/v1`  
**Target Entities:**
- Job ID: `ba69741f-4077-43d0-9462-f2f93392606a`
- Candidate Beta ID: `36` (Application ID: `019ac5ee-4ba0-4218-81d6-912034bfb86d`)
- Candidate Alpha ID: `35` (Application ID: `fa307b33-41f9-4f01-b7aa-a69413d2c77b`)
- Candidate Delta ID: `38` (Application ID: `8de96e74-9650-4466-9a3d-dc82a32c5613`)

---

## 1. Previously Completed Operations (Reference Only)

In the initial execution phase (`AUDIT_E2E_WORKFLOW_EXECUTION_REPORT.md`):
1. **Job Service (`ba69741f-4077-43d0-9462-f2f93392606a`):** Created (`JOB_CREATED`), fetched, updated (`JOB_UPDATED`), paused (`JOB_STATUS_CHANGED`), reactivated (`JOB_STATUS_CHANGED`), and published (`JOB_PUBLISHED`).
2. **Candidate Service:** Created Candidate Alpha (`35`), Beta (`36`), and Gamma (`37`) (`CANDIDATE_CREATED`); fetched all three; updated Alpha (`CANDIDATE_UPDATED`).
3. **Application Service:** Created applications for Alpha, Beta, and Gamma (`APPLICATION_CREATED`). Advanced Alpha and Beta via `screening.select` (which emitted `APPLICATION_SCREENING_SELECT` and auto-transitioned to `JD_SHARED`, emitting `APPLICATION_JD_SHARE`). Rejected Gamma (`APPLICATION_SCREENING_REJECT`).
4. **Document Service:** Uploaded resume (`DOCUMENT_UPLOADED`), accessed (`DOCUMENT_ACCESSED`), and purged (`DOCUMENT_DELETED`).

---

## 2. Explanation & Reconciliation of Previous Report Discrepancy

In the previous summary, a discrepancy was noted:
- Baseline event count reported: 16
- Max Event ID reported: 103 (interpreted as net increase 87)
- Action & Service breakdown reported: 91

### Root Cause Analysis & Database Query Findings:
1. **Sequence Gaps (`id` vs `COUNT(*)`):**
   - The PostgreSQL primary key `audit_events_id_seq` has 8 missing sequence IDs (`16` to `23` inclusive), which occurred due to aborted rollbacks or test restarts during early phase migrations:
     ```sql
     SELECT s.i AS missing_id FROM generate_series(1, 105) s(i) 
     LEFT JOIN audit_events a ON s.i = a.id WHERE a.id IS NULL;
     -- Result: 16, 17, 18, 19, 20, 21, 22, 23 (8 gaps)
     ```
   - Therefore, Max ID `105` minus 8 gaps minus 97 actual rows in table.
2. **Login Events Between Snapshots:**
   - Between taking the action distribution count (91 total) and final completion (97 total), 6 staff `USER_LOGIN` events (IDs 100 to 105) were ingested as automated verification checks ran against the API Gateway.
   - The exact baseline row count before the continuation execution was **97 rows** (`MAX(id) = 105`).

---

## 3. Initial State Inspection

Prior to continuing, the live status was verified:
- **Job Requisition:** `ba69741f-4077-43d0-9462-f2f93392606a` -> HTTP 200 OK
- **Candidate Beta:** ID `36`, `audit-e2e-20261104-1793771612-beta@example.com` -> HTTP 200 OK
- **Application Beta:** ID `019ac5ee-4ba0-4218-81d6-912034bfb86d` -> Status `JD_SHARED`
- **Candidate Beta Account:** Existed in `auth_db` (`users` ID `63`) in state `is_active: false` (`PENDING_ACTIVATION`), with an activation email queued in Mailpit.

---

## 4. Execution Details & Audit Trail

### A. JD Confirmation Workflow
1. **Account Activation:**
   - Retrieved activation token from Mailpit message for Candidate Beta (`BGTIWgz0VYcwaNul76GoDMqUFgjMZ2GxGIyC-wGqdiQ`).
   - `POST /api/v1/auth/candidate/activate` -> HTTP 200 OK.
   - Audit Event: **`ACCOUNT_ACTIVATED`** (ID 106, `auth-service`, Actor: `audit-e2e-...-beta@example.com`).
2. **Candidate Login:**
   - Authenticated as Candidate Beta -> HTTP 200 OK.
   - Audit Event: **`USER_LOGIN`** (ID 107, `auth-service`).
3. **JD Confirmation Submission:**
   - Endpoint: `POST /api/v1/applications/my-applications/{applicationId}/jd-confirmation` with `{"agree": true}` and candidate JWT/CSRF.
   - Response: HTTP 200 OK (`status: JD_CONFIRMED`).
   - Audit Events:
     - **`APPLICATION_STATUS_CHANGED`** (ID 108, `application-service`)
     - **`APPLICATION_JD_CONFIRMED`** (ID 109, `application-service`)

---

### B. Hiring Manager Review & Interview Eligibility
1. **Advance through HM Review:**
   - Recruiter sent application to HM review: `POST /api/v1/applications/{id}/status` with `action: "hm.send"` -> HTTP 200 OK (`HIRING_MANAGER_REVIEW`).
     - Audit Event: **`APPLICATION_HM_SEND`** (ID 111, `application-service`).
   - Hiring Manager approved: `POST /api/v1/applications/{id}/status` with `action: "hm.approve"` -> HTTP 200 OK (`INTERVIEW_READY`).
     - Audit Event: **`APPLICATION_HM_APPROVE`** (ID 112, `application-service`).

---

### C. Interview Workflow (Candidate Beta & Alpha)
1. **Schedule Technical Round 1 (Beta):**
   - Application Beta was now eligible (`INTERVIEW_READY`).
   - `POST /api/v1/interviews` with `round: "TECHNICAL_ROUND_1"`, `startDate: "2026-11-05"`, `startTime: "14:00"`, `endTime: "15:00"`, `mode: "ONLINE"`.
   - Response: HTTP 201 Created. Interview ID: `8625f2f1-bab9-48a1-80da-8dd7879c5ec1`.
   - Audit Events:
     - **`INTERVIEW_SCHEDULED`** (ID 114, `interview-service`)
     - **`APPLICATION_L1_SCHEDULE`** (ID 115, `application-service`, auto-advanced status to `L1_SCHEDULE`)
2. **Retrieve Interview:**
   - `GET /api/v1/interviews/8625f2f1-bab9-48a1-80da-8dd7879c5ec1` -> HTTP 200 OK.
3. **Reschedule Interview:**
   - `PUT /api/v1/interviews/8625f2f1-bab9-48a1-80da-8dd7879c5ec1/reschedule` with `startDate: "2026-11-06"`, `startTime: "15:00"`, `reason: "Candidate requested afternoon slot"`.
   - Response: HTTP 200 OK (`status: SCHEDULED`).
   - Audit Event: **`INTERVIEW_RESCHEDULED`** (ID 117, `interview-service`).
4. **Submit Scorecard & Feedback:**
   - `POST /api/v1/interviews/8625f2f1-bab9-48a1-80da-8dd7879c5ec1/feedback` with `technicalRating: 5`, `domainRating: 5`, `communicationRating: 4`, `recommendation: "STRONG_HIRE"`.
   - Response: HTTP 201 Created. Scorecard ID: `e347c838-422b-4e02-ac91-448256a18b07`.
   - Audit Event: **`INTERVIEW_FEEDBACK_SUBMITTED`** (ID 119, `interview-service`).
5. **Update Scorecard / Feedback:**
   - `PUT /api/v1/interviews/8625f2f1-bab9-48a1-80da-8dd7879c5ec1/feedback` with revised `communicationRating: 5`.
   - Response: HTTP 200 OK.
   - Audit Event: **`INTERVIEW_FEEDBACK_UPDATED`** (ID 120, `interview-service`).
6. **Interview Cancellation (Candidate Alpha):**
   - Activated Candidate Alpha, confirmed JD, advanced to `INTERVIEW_READY`.
   - Scheduled Interview: `POST /api/v1/interviews` -> HTTP 201 Created (Interview ID: `cd61f0b7-8582-41a7-87b6-9fe052827def`).
     - Emitted **`INTERVIEW_SCHEDULED`** (ID 126).
   - Soft-cancelled Interview: `DELETE /api/v1/interviews/{id}?reason=Candidate+withdrew+application` -> HTTP 200 OK (`status: CANCELLED`).
   - Audit Event: **`INTERVIEW_CANCELLED`** (ID 127, `interview-service`).

---

### D. Offer Workflow & Candidate Responses

#### 1. Candidate Beta — Offer Issuance & Acceptance
1. **Advance Pipeline to NEGOTIATION:**
   - Transitioned Beta: `l1.feedback` -> `l1.select` -> `l2.schedule` -> `l2.feedback` -> `l2.select` -> `hr.schedule` -> `negotiation.start`.
   - Emitted status audit events: `APPLICATION_L1_FEEDBACK`, `APPLICATION_L1_SELECT`, `APPLICATION_L2_SCHEDULE`, `APPLICATION_L2_FEEDBACK`, `APPLICATION_L2_SELECT`, `APPLICATION_HR_SCHEDULE`, `APPLICATION_NEGOTIATION_START`.
   - Status: `NEGOTIATION`.
2. **Create Offer:**
   - `POST /api/v1/offers` with header `X-Offer-Api: java`, body:
     ```json
     {
       "applicationId": "019ac5ee-4ba0-4218-81d6-912034bfb86d",
       "salary": 2500000.00,
       "currency": "INR",
       "employmentType": "FULL_TIME",
       "expiresAt": "2026-11-20T18:00:00+05:30"
     }
     ```
   - Response: HTTP 201 Created. Offer ID: `14cfe3aa-2900-4f4d-9ef5-29f51e71178f`.
   - Audit Event: **`OFFER_CREATED`** (ID 143, `offer-service`).
3. **Retrieve Offer:**
   - `GET /api/v1/offers/14cfe3aa-2900-4f4d-9ef5-29f51e71178f` -> HTTP 200 OK (`PENDING`).
4. **Issue / Reissue Public Review Link:**
   - Initial issue: `POST /api/v1/offers/{offerId}/public-link` -> HTTP 200 OK.
     - Audit Event: **`OFFER_LINK_ISSUED`** (ID 145, `offer-service`).
   - Reissue link: `POST /api/v1/offers/{offerId}/public-link` -> HTTP 200 OK.
     - Audit Event: **`OFFER_LINK_ISSUED`** (ID 146, 148, `offer-service`).
5. **Candidate Public Review & Acceptance:**
   - Public review: `GET /api/v1/offers/public/review?token=...` -> HTTP 200 OK (`status: PENDING`).
   - Candidate Accept: `POST /api/v1/offers/public/respond` with `decision: "ACCEPT"`.
   - Response: HTTP 200 OK (`status: ACCEPTED`).
   - Audit Event: **`APPLICATION_OFFER_ACCEPT`** (ID 149, `application-service`, Actor: `Candidate`).

---

#### 2. Candidate Alpha — Offer Decline
1. **Advance Pipeline & Create Offer:**
   - Advanced Alpha to `NEGOTIATION`.
   - `POST /api/v1/offers` -> HTTP 201 Created. Offer ID: `08d584a2-6a86-4bf8-8605-a99c9cc6722d`.
     - Audit Event: **`OFFER_CREATED`** (ID 151, `offer-service`).
   - Issued public link: `POST /api/v1/offers/{offerId}/public-link` -> HTTP 200 OK.
     - Audit Event: **`OFFER_LINK_ISSUED`** (ID 152, `offer-service`).
2. **Candidate Decline:**
   - `POST /api/v1/offers/public/respond` with `decision: "DECLINE"`, `declineReason: "Received competing offer with higher base"`.
   - Response: HTTP 200 OK (`status: DECLINED`).
   - Audit Event: **`APPLICATION_OFFER_DECLINE`** (ID 160, `application-service`, Actor: `Candidate`).

---

#### 3. Candidate Delta — Offer Withdrawal
1. **Created Candidate Delta & Advanced to NEGOTIATION:**
   - Candidate `38`, Application `8de96e74-9650-4466-9a3d-dc82a32c5613`.
   - Created Offer: `POST /api/v1/offers` -> HTTP 201 Created. Offer ID: `b1255dbc-8391-4b3a-8c67-e96178d5f08e`.
     - Audit Event: **`OFFER_CREATED`** (ID 175, `offer-service`).
2. **Recruiter Withdraws Offer:**
   - `PATCH /api/v1/offers/{offerId}/withdraw` -> HTTP 200 OK (`status: WITHDRAWN`).
   - Audit Event: **`OFFER_WITHDRAWN`** (ID 176, `offer-service`, Actor: `admin`).

---

## 5. Audit Database Verification (New Events Breakdown)

A total of **81 new audit records** (IDs `106` to `186`) were generated strictly through the continuation workflow.

### Action Distribution of Continuation Events:
| Action | Emitting Service | Count | Verified In DB |
| :--- | :--- | :---: | :---: |
| `USER_LOGIN` | `auth-service` | 20 | Yes |
| `ACCOUNT_ACTIVATED` | `auth-service` | 3 | Yes |
| `LOGIN_FAILED` | `auth-service` | 2 | Yes |
| `APPLICATION_JD_CONFIRMED` | `application-service` | 3 | Yes |
| `APPLICATION_STATUS_CHANGED` | `application-service` | 3 | Yes |
| `APPLICATION_HM_SEND` | `application-service` | 3 | Yes |
| `APPLICATION_HM_APPROVE` | `application-service` | 3 | Yes |
| `APPLICATION_L1_SCHEDULE` | `application-service` | 3 | Yes |
| `APPLICATION_L1_FEEDBACK` | `application-service` | 3 | Yes |
| `APPLICATION_L1_SELECT` | `application-service` | 3 | Yes |
| `APPLICATION_L2_SCHEDULE` | `application-service` | 3 | Yes |
| `APPLICATION_L2_FEEDBACK` | `application-service` | 3 | Yes |
| `APPLICATION_L2_SELECT` | `application-service` | 3 | Yes |
| `APPLICATION_HR_SCHEDULE` | `application-service` | 3 | Yes |
| `APPLICATION_NEGOTIATION_START` | `application-service` | 3 | Yes |
| `APPLICATION_OFFER_ACCEPT` | `application-service` | 1 | Yes |
| `APPLICATION_OFFER_DECLINE` | `application-service` | 1 | Yes |
| `APPLICATION_SCREENING_SELECT` | `application-service` | 1 | Yes |
| `APPLICATION_JD_SHARE` | `application-service` | 1 | Yes |
| `APPLICATION_CREATED` | `application-service` | 1 | Yes |
| `CANDIDATE_CREATED` | `candidate-service` | 1 | Yes |
| `INTERVIEW_SCHEDULED` | `interview-service` | 2 | Yes |
| `INTERVIEW_RESCHEDULED` | `interview-service` | 1 | Yes |
| `INTERVIEW_FEEDBACK_SUBMITTED` | `interview-service` | 1 | Yes |
| `INTERVIEW_FEEDBACK_UPDATED` | `interview-service` | 1 | Yes |
| `INTERVIEW_CANCELLED` | `interview-service` | 1 | Yes |
| `OFFER_CREATED` | `offer-service` | 3 | Yes |
| `OFFER_LINK_ISSUED` | `offer-service` | 4 | Yes |
| `OFFER_WITHDRAWN` | `offer-service` | 1 | Yes |
| **Total** | | **81** | |

### Continuation Service Breakdown:
- `application-service`: 41 events
- `auth-service`: 25 events (Security events excluded from frontend)
- `offer-service`: 8 events
- `interview-service`: 6 events
- `candidate-service`: 1 event

---

## 6. Functional Capabilities & Architectural Limitations

1. **Offer Negotiation Multi-Cycle Counteroffers:**
   - **Limitation:** The backend does **not** implement a dedicated counteroffer endpoint (e.g. `POST /offers/{id}/counter`).
   - The candidate response model (`PublicOfferRespondRequest`) strictly takes an enum decision: `ACCEPT` or `DECLINE` (with optional comments).
   - Recruiter revisions require modifying terms on the requisition or drafting a replacement offer. Reissuing the public review link (`POST /offers/{id}/public-link`) produces new tokens and logs `OFFER_LINK_ISSUED`.
2. **Offer Acceptance & Rejection Audit Producers:**
   - When a candidate accepts or declines an offer via `POST /api/v1/offers/public/respond`, the event is propagated downstream to `application-service` via outbox/relay, which logs:
     - `APPLICATION_OFFER_ACCEPT`
     - `APPLICATION_OFFER_DECLINE`
   - Direct `OFFER_ACCEPTED` or `OFFER_DECLINED` actions are not separately emitted by `offer-service`, which delegates the domain event outcome to `application-service`.
3. **Frontend Dashboard Verification:**
   - All newly emitted business events (`INTERVIEW_SCHEDULED`, `INTERVIEW_RESCHEDULED`, `INTERVIEW_FEEDBACK_SUBMITTED`, `INTERVIEW_FEEDBACK_UPDATED`, `INTERVIEW_CANCELLED`, `OFFER_CREATED`, `OFFER_LINK_ISSUED`, `OFFER_WITHDRAWN`, `APPLICATION_OFFER_ACCEPT`, `APPLICATION_OFFER_DECLINE`) were queried through `http://localhost:8080/api/v1/audit` and rendered cleanly on `/audit`.
   - Security events (`USER_LOGIN`, `LOGIN_FAILED`, `ACCOUNT_ACTIVATED`) remain filtered out of the business dashboard while safely residing in the database.

---

## 7. Final Summary of Test Entities

| Entity Role | Candidate ID / Name | Application ID | Final Application Status | Offer ID | Final Offer Status |
| :--- | :--- | :--- | :---: | :--- | :---: |
| **Primary Workflow (Beta)** | ID 36 (Candidate Beta) | `019ac5ee-4ba0-4218-81d6-912034bfb86d` | `OFFER_ACCEPTED` | `14cfe3aa-2900-4f4d-9ef5-29f51e71178f` | `ACCEPTED` |
| **Offer Decline Test (Alpha)** | ID 35 (Candidate Alpha) | `fa307b33-41f9-4f01-b7aa-a69413d2c77b` | `OFFER_DECLINED` | `08d584a2-6a86-4bf8-8605-a99c9cc6722d` | `DECLINED` |
| **Offer Withdrawal Test (Delta)** | ID 38 (Candidate Delta) | `8de96e74-9650-4466-9a3d-dc82a32c5613` | `NEGOTIATION` | `b1255dbc-8391-4b3a-8c67-e96178d5f08e` | `WITHDRAWN` |
| **Interview Cancellation Test** | ID 35 (Candidate Alpha) | `fa307b33-41f9-4f01-b7aa-a69413d2c77b` | — | Interview `cd61f0b7-8582-41a7-87b6-9fe052827def` | `CANCELLED` |

**Conclusion:** The end-to-end hiring workflow from JD confirmation, through interview scheduling, rescheduling, feedback submission, feedback update, cancellation, offer drafting, public link issuance/reissuance, candidate acceptance, candidate decline, and offer withdrawal has been fully executed, verified across microservices, and audited.

