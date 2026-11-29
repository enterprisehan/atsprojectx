# Audit Logs Dashboard — Investigation, Correction & Enhancement Report

**Repository:** `C:\test-67\talenthiring-java`  
**Branch:** `feature/audit-log`  
**Date:** November 3, 2026  
**Status:** COMPLETE & VERIFIED  

---

## Executive Summary

The frontend Audit Logs Dashboard in the Talent Hiring platform was investigated, corrected, and enhanced to address three critical business requirements:
1. **Elimination of Security Events from Business Audit Trail:** Investigated and resolved the root cause of `REFRESH_TOKEN_ROTATED` appearing in the live browser application at `/audit`.
2. **Implementation of Application Flow View (Lifecycle Stages):** Created a visual end-to-end recruitment journey tracker capturing all 12 canonical hiring lifecycle stages, from job requisition creation to final offer resolution.
3. **Robust Service-Wise Filtering:** Enhanced multi-service filtering integrated with backend query parameters and live KPI calculation.

All 43 test suites and 369 unit tests passed cleanly with zero regressions. The updated bundle was built and deployed into the active Docker API Gateway container.

---

## 1. Investigation & Root Cause Analysis

### 1.1 The `REFRESH_TOKEN_ROTATED` Issue
During browser testing, `REFRESH_TOKEN_ROTATED` events were visible in the table despite previous sanitization rules.

#### Root Causes Identified:
1. **Container Asset Drift (Primary Driver):**
   - The Spring Cloud API Gateway container (`talent-hiring-api-gateway-1`) serves frontend static assets from `/app/frontend` via `GATEWAY_FRONTEND_LOCATION: file:/app/frontend/`.
   - The container held pre-baked assets from an earlier Docker build (`Audit-CGn98jOo.js`, 1,627 bytes), which was the legacy placeholder calling `api.get("/audit?limit=200")` directly without filtering.
   - When the user refreshed `http://localhost:8080/audit`, the gateway served the legacy bundle rather than the updated Windows host build.
2. **Regex Filter Boundary Coverage:**
   - The client-side filter regex previously anchored on start-of-string prefixes (`^(USER_LOGIN|...)`), which could let non-prefixed or hyphenated security events slip through under certain ingestion patterns.

#### Actions Taken:
- **Strengthened Security Filter Regex:** Updated `isSecurityEvent` in [auditApi.js](file:///c:/test-67/talenthiring-java/frontend/src/lib/auditApi.js) to:
  ```javascript
  const SECURITY_ACTION_REGEX =
    /(LOGIN|LOGOUT|PASSWORD|OTP|REFRESH_TOKEN|TOKEN_|TOKEN$|AUTH_|SESSION_)/i;
  ```
  This guarantees that all variations of login, logout, password modification, OTP, refresh token rotation/revocation/expiration, session lifecycle, and auth service internals are excluded from the business audit view, while keeping business workflow actions (`JOB_CREATED`, `CANDIDATE_CREATED`, `APPLICATION_SUBMITTED`, `OFFER_LINK_ISSUED`, etc.) intact.
- **Container Synchronization:** Executed `npm run build` and copied all freshly compiled static assets (`dist/assets/Audit-XJh_Enf0.js`, `dist/index.html`) directly into `talent-hiring-api-gateway-1:/app/frontend/`.
- **Database Non-Modification:** Verified that zero audit records were altered or deleted in PostgreSQL `audit_events` in `audit_db`.

---

## 2. Application Flow View Implementation

A dedicated interactive tab was added to the Audit Dashboard: **Application Flow View** ([ApplicationFlowView.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/ApplicationFlowView.jsx)).

### 2.1 The 12 Canonical Lifecycle Stages
The view maps recruitment events chronologically across the platform's microservices:

| Stage # | Stage Name | Action Matched | Responsible Service | Description |
| :---: | :--- | :--- | :--- | :--- |
| **1** | Job Created | `JOB_CREATED` | `job-service` | Requisition created with title, department, requirements, and team. |
| **2** | Job Published | `JOB_PUBLISHED`, `JOB_OPENED` | `job-service` | Job opened and published to external portals and internal pools. |
| **3** | Candidate Created | `CANDIDATE_CREATED` | `candidate-service` | Candidate profile registered with contact details, resume, and skills. |
| **4** | Application Submitted | `APPLICATION_SUBMITTED`, `ApplicationCreated` | `application-service` | Application linked between candidate and job requisition. |
| **5** | Application Reviewed | `APPLICATION_REVIEWED`, `APPLICATION_HM_REVIEWED` | `application-service` | Recruiter or Hiring Manager reviewed qualifications and resume. |
| **6** | Application Shortlisted / Rejected | `APPLICATION_SHORTLISTED`, `APPLICATION_REJECTED` | `application-service` | Candidate advanced to interview pipeline or rejected at screening. |
| **7** | Interview Scheduled | `INTERVIEW_SCHEDULED` | `interview-service` | Round scheduled with interviewers, meeting link, and candidate invite. |
| **8** | Interview Rescheduled / Cancelled | `INTERVIEW_RESCHEDULED`, `INTERVIEW_CANCELLED` | `interview-service` | Timing adjustment or cancellation of scheduled interview round. |
| **9** | Interview Feedback Submitted | `INTERVIEW_FEEDBACK_SUBMITTED` | `interview-service` | Interviewer submitted scorecard with technical and behavioral evaluation. |
| **10** | Offer Created | `OFFER_CREATED` | `offer-service` | Offer compensation details, start date, and terms drafted. |
| **11** | Offer Link Issued | `OFFER_LINK_ISSUED` | `offer-service` | Secure one-time candidate review link generated and sent for acceptance. |
| **12** | Offer Withdrawn / Finalized | `OFFER_WITHDRAWN`, `OFFER_ACCEPTED`, `OFFER_DECLINED` | `offer-service` | Offer accepted, declined by candidate, or officially withdrawn. |

### 2.2 Features of the Flow View
- **Multi-Group Workflow Selector:** Groups events by correlation ID journey (`corr-flow-*`), entity ID (`JOB: job-101`, `APPLICATION: app-202`), or platform activity.
- **Stage Completion Badges:** Visual cards indicating `Completed` (emerald badge with checkmark, actor, timestamp, action) vs. `Pending` (neutral placeholder).
- **Interactive Inspection:** Clicking any completed stage card or chronological timeline item opens the **Audit Detail Drawer** to inspect full metadata, correlation ID, previous/new value diffs, and actor information.
- **Chronological Flow History:** A timeline showing exact event progression from oldest to newest with actor, entity ID, and service badges.

---

## 3. Service-Wise Filtering Enhancements

- **Source Service Query Integration:** The service selector in [AuditFilterBar.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/AuditFilterBar.jsx) (`All Services`, `Job Service`, `Candidate Service`, `Application Service`, `Interview Service`, `Offer Service`, `Document Service`) directly maps to `source_service` on backend `GET /audit`.
- **KPI Overview Recalculation:** [AuditOverviewCards.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/AuditOverviewCards.jsx) recalculates:
  - Active Batch Events
  - Successful Actions
  - Unique System Actors
  - Participating Services
- **Seamless Reset:** Applying or clearing service filters immediately resets pagination back to Page 1.

---

## 4. Verification & Testing

### 4.1 Vitest Unit & Integration Suites
Ran the full frontend test suite:
```bash
cmd /c "cd /d C:\test-67\talenthiring-java\frontend && npm test -- --run"
```
**Results:**
- **Test Files:** 43 passed (43 total)
- **Tests:** 369 passed (369 total)
- **Duration:** 46.97s
- **Zero regressions** across all existing auth, candidate, interview, offer, and dashboard tests.

### 4.2 Production Build & Gateway Verification
- Ran `npm run build`: Vite compiled 2,299 modules successfully into `dist/assets/Audit-XJh_Enf0.js` (39.54 kB) and `dist/assets/index-C4kmAdYg.js`.
- Deployed files to `talent-hiring-api-gateway-1:/app/frontend/`.
- Verified live HTTP response from `http://localhost:8080/audit` returning `HTTP 200 OK` and serving the latest asset hashes.

---

## 5. Scope & Policy Compliance Confirmation

- **No backend files modified:** Backend Java, Spring Boot configurations, and database migrations were not modified.
- **No audit records modified or deleted:** PostgreSQL table `audit_events` in `audit_db` remains 100% intact.
- **No logging/monitoring alterations:** Docker Compose, Grafana dashboards, Loki configs, and Alloy pipelines were preserved as-is.
- **No Git commits:** Working copy modifications remain unstaged in accordance with project constraints.

