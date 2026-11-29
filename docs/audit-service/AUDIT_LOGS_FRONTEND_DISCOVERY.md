# Audit Logs Dashboard — Frontend & Backend Discovery Report

**Repository:** `C:\test-67\talenthiring-java`  
**Phase:** Discovery & Integration-Readiness Analysis  
**Date:** 2026-11-03  
**Status:** Complete — Ready for Implementation Review  

---

## 1. Executive Summary

This report presents a comprehensive discovery and integration-readiness analysis for introducing an **Audit Logs Dashboard** inside the existing Talent Hiring React frontend (`frontend/src`).

The platform already possesses:
1. A dedicated Java 21 / Spring Boot **Audit Service** backed by PostgreSQL (`audit_db`, table `audit_events`).
2. An **API Gateway** proxying `/api/v1/audit` and `/api/v1/audit/**` (GET endpoints).
3. Robust multi-tenant isolation enforced in `AuditEventService` using claims from validated JWT authentication tokens.
4. Active microservice audit producers (`job-service`, `candidate-service`, `application-service`, `document-service`, `interview-service`, `offer-service`, `auth-service`).
5. An existing placeholder page in the frontend at `frontend/src/pages/Audit.jsx`, hooked to route `/audit` and gated by module `audit` / permission `audit.view`.

---

## 2. Frontend Architecture Analysis

### 2.1 Entry Point and Routing Configuration
- **Entry File:** [`frontend/src/main.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/main.jsx) wraps the application tree with `ThemeProvider`, `ToastProvider`, `ModalProvider`, `AuthProvider`, and `BrowserRouter`.
- **Router Configuration:** [`frontend/src/App.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/App.jsx) uses React Router v6 (`Routes`, `Route`, `Navigate`) with code-splitting via `React.lazy()` and `<Suspense fallback={<TableSkeleton />}>`.
- **Existing Route for Audit:**
  ```jsx
  <Route element={<RequireAuth><Shell /></RequireAuth>}>
    ...
    <Route path="/audit" element={<Audit />} />
    ...
  </Route>
  ```
  The route `/audit` already exists and renders `frontend/src/pages/Audit.jsx`.

### 2.2 Navigation & Sidebar Structure
- **Sidebar Definition:** [`frontend/src/components/layout/Sidebar.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/layout/Sidebar.jsx) renders items defined by [`buildGroupedNavItems()`](file:///c:/test-67/talenthiring-java/frontend/src/components/layout/navItems.js#L19).
- **Group Placement:** Audit belongs to the **`ADMINISTRATION`** section:
  ```javascript
  {
    title: "ADMINISTRATION",
    items: [
      has("users") ? { key: "recruiters", label: "Recruiters", icon: UserCheck } : null,
      has("users") ? { key: "roles", label: "Roles & Permissions", icon: ShieldCheck } : null,
      has("audit") ? { key: "audit", label: "Audit Log", icon: FileText } : null,
    ].filter(Boolean),
  }
  ```
- **Module Check:** The item is visible if the logged-in user possesses the `"audit"` module key (or admin role).

### 2.3 Authentication & Authorization
- **Context:** [`frontend/src/state/AuthContext.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/state/AuthContext.jsx)
  - Sessions are managed via HttpOnly cookie `auth_access` and refreshed via `/api/v1/auth/refresh`.
  - On app load, `AuthContext` requests `/api/v1/users/me`, populating:
    - `role` (canonical role name: `SYSTEM_ADMIN`, `HR_MANAGER`, `MANAGEMENT`, `RECRUITER`, `HIRING_MANAGER`, `INTERVIEW_PANELIST`, `CANDIDATE`).
    - `modules` (e.g., `["dashboard", "requirements", "candidates", "audit", ...]`).
    - `permissions` (e.g., `["audit.view", "job.manage", ...]`).
    - `has(perm)` helper method.
- **Route Guard:** [`frontend/src/components/RequireAuth.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/RequireAuth.jsx) redirects unauthenticated users to `/login`, and restricts candidate accounts from staff routes.
- **Audit Access:**
  - Roles with default access to the `"audit"` module: `SYSTEM_ADMIN`, `HR_MANAGER`, `MANAGEMENT`.
  - Permission required by backend: `audit.view`.

### 2.4 Reusable UI Components & Design System
- **Component Library:** Tailwind CSS (v4) + Lucide React icons.
- **Table Component:** [`frontend/src/components/ui/DataTable.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/DataTable.jsx)
  - Built on `@tanstack/react-table` (v8).
  - Supports column toggling/visibility, column sorting, search/filter input, and both client-side and server-side pagination (`pageIndex`, `pageCount`, `onPageChange`, `totalItems`).
- **Primitives & Modals:**
  - Buttons: [`Button.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/Button.jsx) (variants: primary, outline, ghost; sizes: sm, md, lg).
  - Inputs & Dropdowns: [`Input.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/Input.jsx), [`form.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/form.jsx).
  - Badges: [`StatusBadge.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ats/StatusBadge.jsx) (color-coded pills).
  - Modals / Drawers: [`Modal.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/Modal.jsx).
  - Error and Skeleton states: [`ErrorBox`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/primitives.jsx#L20), [`TableSkeleton`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/Skeletons.jsx#L5).

### 2.5 Existing Placeholder Page Inspection
- File: [`frontend/src/pages/Audit.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx)
- Current implementation:
  - Fetches from `api.get("/audit?limit=200")`.
  - Notice that `/audit` lacks the API version prefix `/api/v1` if called directly without standard gateway mapping, but `api.js` prepends `/api/v1`, resolving to `/api/v1/audit?limit=200`.
  - Uses client-side pagination with limited columns (`When`, `Actor`, `Action`, `Entity`, `Detail`).
  - Lacks filtering (date range, action, module, actor, outcome), correlation ID inspection, server-side pagination, and detail drawers.

---

## 3. Audit Service Backend Analysis

### 3.1 REST API Endpoints & Controllers
Controller: [`AuditController.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java) (`@RequestMapping("/api/v1/audit")`)

| Endpoint | HTTP Method | Authority Required | Purpose |
| :--- | :--- | :--- | :--- |
| `/api/v1/audit/events` | `POST` | `SCOPE_audit.events:write` | Ingestion endpoint for trusted microservices. |
| `/api/v1/audit` | `GET` | `audit.view` | Search & list audit events with criteria. |
| `/api/v1/audit/{id}` | `GET` | `audit.view` | Retrieve single audit event detail by ID or UUID. |

### 3.2 Existing Filtering, Pagination & Querying Capabilities
In [`AuditController.search()`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java#L63):
- Supported Request Parameters (both camelCase and snake_case supported):
  - `action`: String (exact match, case-insensitive)
  - `actor`: String (matches either `actorName` via LIKE `%...%` or `actorId` via equality)
  - `entityType` / `entity_type`: String (exact match, case-insensitive)
  - `entityId` / `entity_id`: String (exact match)
  - `sourceService` / `source_service`: String (exact match, case-insensitive)
  - `outcome`: String (exact match, case-insensitive, e.g. `SUCCESS`, `FAILED`)
  - `tenantId` / `tenant_id`: String (cross-tenant admins only; standard users are overridden to their JWT tenant)
  - `from`: ISO Instant timestamp (`occurred_at >= from`)
  - `to`: ISO Instant timestamp (`occurred_at <= to`)
  - `limit`: int (defaults to 50, maximum capped at 200)
  - `offset`: int (defaults to 0, converted to page index `offset / limit`)
- **Sorting:** Hardcoded in `AuditEventService`:
  ```java
  Sort.by(Sort.Direction.DESC, "occurredAt", "id")
  ```
- **Response Format:** Returns a JSON envelope:
  ```json
  {
    "status": "success",
    "message": null,
    "data": [ ...list of AuditEventResponse... ]
  }
  ```
  *(Note: Notice that `search()` returns `List<AuditEventResponse>` inside `ApiResponse.ok(results)`. It does NOT currently return total count or total pages in the payload envelope).*

### 3.3 Database Schema & Persistence
- Table: `audit_events` (created via Flyway [`V1__create_audit_events_table.sql`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/resources/db/migration/V1__create_audit_events_table.sql))
- Verified Table Columns:
  1. `id`: `BIGSERIAL PRIMARY KEY` (internal sequential ID)
  2. `event_id`: `UUID NOT NULL UNIQUE` (globally unique event identifier)
  3. `tenant_id`: `VARCHAR(64)` (multi-tenant isolation key)
  4. `actor_id`: `INTEGER NULL` (user ID of person or service initiating action)
  5. `actor_name`: `VARCHAR(150) NULL` (display name of the actor)
  6. `actor_role`: `VARCHAR(64) NULL` (role of the actor, e.g., `RECRUITER`, `HR_MANAGER`)
  7. `action`: `VARCHAR(64) NOT NULL` (business action name, e.g., `JOB_CREATED`)
  8. `module`: `VARCHAR(64) NOT NULL` (business domain module, e.g., `JOB`, `CANDIDATE`)
  9. `entity_type`: `VARCHAR(64) NOT NULL` (target entity type, e.g., `job`, `candidate`)
  10. `entity_id`: `VARCHAR(128) NULL` (identifier of the entity)
  11. `previous_value`: `TEXT NULL` (state prior to mutation)
  12. `new_value`: `TEXT NULL` (state post-mutation)
  13. `reason`: `TEXT NULL` (reason provided by user, e.g., for rejection or cancellation)
  14. `detail`: `TEXT NULL` (human-readable summary description)
  15. `outcome`: `VARCHAR(32) NOT NULL DEFAULT 'SUCCESS'`
  16. `source_service`: `VARCHAR(64) NOT NULL` (emitting service, e.g., `job-service`)
  17. `correlation_id`: `VARCHAR(128) NULL` (distributed trace correlation ID)
  18. `ip_address`: `VARCHAR(45) NULL` (client IP address)
  19. `user_agent`: `VARCHAR(500) NULL` (browser/client user-agent)
  20. `metadata`: `JSONB NULL` (structured key-value attributes)
  21. `occurred_at`: `TIMESTAMPTZ NOT NULL` (timestamp when business event happened)
  22. `ingested_at`: `TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP` (timestamp when stored)
- Existing DB Indexes:
  - `idx_audit_events_tenant_occurred` (`tenant_id`, `occurred_at DESC`)
  - `idx_audit_events_entity` (`tenant_id`, `entity_type`, `entity_id`, `occurred_at DESC`)
  - `idx_audit_events_actor` (`tenant_id`, `actor_id`, `occurred_at DESC`)
  - `idx_audit_events_action` (`tenant_id`, `action`, `occurred_at DESC`)
  - `idx_audit_events_source` (`tenant_id`, `source_service`, `occurred_at DESC`)

---

## 4. API Gateway & Authentication Analysis

### 4.1 Gateway Routing Configuration
In [`ServiceRoutesConfiguration.java`](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/config/ServiceRoutesConfiguration.java#L85-L86):
```java
.and(proxy("audit", new Upstream.Fixed(services.audit()), Csrf.GATEWAY,
        GET("/api/v1/audit").or(GET("/api/v1/audit/**"))))
```
- **Forwarded Paths:** `GET /api/v1/audit` and `GET /api/v1/audit/**` are actively routed to `audit-service:8092`.
- **Blocked Paths:** Non-GET methods (e.g. `POST /api/v1/audit/events`) are NOT exposed through the public gateway route, keeping event ingestion internal to cluster services.
- **Cookie & Header Forwarding:** The API Gateway forwards the incoming `auth_access` cookie, `Authorization` header, and client context headers directly to `audit-service`.

### 4.2 Tenant Isolation Enforcement
In [`AuditEventService.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/service/AuditEventService.java#L122-L133):
```java
String effectiveTenantId;
if (user.isCrossTenantAdmin()) {
    effectiveTenantId = (criteria.tenantId() != null && !criteria.tenantId().isBlank())
            ? criteria.tenantId().trim()
            : null;
} else {
    effectiveTenantId = user.tenantId();
    if (effectiveTenantId == null || effectiveTenantId.isBlank()) {
        throw new AuditAccessDeniedException("Tenant ID is required for audit search");
    }
}
```
- **Security Guarantee:**
  - For standard tenant users (recruiters, HR managers, management), `effectiveTenantId` is **forced** to `user.tenantId()` from the verified JWT claims. Any `tenantId` parameter passed in the query string is strictly ignored.
  - Cross-tenant admins (`isCrossTenantAdmin()` checking `audit.manage`, `system.admin`, or `SUPER_ADMIN`) can explicitly query across tenants or specify a target tenant.
  - Single event lookup ([`getById`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/service/AuditEventService.java#L185-L190)) verifies that `event.getTenantId().equals(user.tenantId())` before returning data. Non-matching events result in `404 NOT_FOUND` to prevent tenant existence probing.

---

## 5. Audit Events & Payload Analysis

### 5.1 Emitting Services and Action Catalog
Across all microservices, the following business actions are actively emitted:

| Microservice | Module | Action Name | Entity Type | Typical Details |
| :--- | :--- | :--- | :--- | :--- |
| **`job-service`** | `JOB` | `JOB_CREATED` | `job` | Job title, department |
| | `JOB` | `JOB_UPDATED` | `job` | Modified requisition fields |
| | `JOB` | `JOB_STATUS_CHANGED` | `job` | Transition (e.g., OPEN to CLOSED) |
| | `JOB` | `JOB_RECRUITER_ASSIGNED` | `job` | Recruiter assignment |
| | `JOB` | `JOB_RECRUITER_REMOVED` | `job` | Recruiter unassignment |
| | `JOB` | `JOB_PUBLISHED` | `job` | Distribution channels |
| | `JOB` | `JOB_DISTRIBUTION_WITHDRAWN` | `job` | Channel withdrawal |
| **`candidate-service`** | `CANDIDATE` | `CANDIDATE_CREATED` | `candidate` | Name, email |
| | `CANDIDATE` | `CANDIDATE_UPDATED` | `candidate` | Updated candidate profile |
| | `CANDIDATE` | `CANDIDATE_TRANSFERRED` | `candidate` | Transferred to new recruiter/dept |
| | `CANDIDATE` | `CANDIDATE_DELETED` | `candidate` | Deletion record |
| | `CANDIDATE` | `RESUME_DOWNLOADED` | `candidate` | Candidate resume access |
| **`application-service`** | `APPLICATION` | `APPLICATION_SUBMITTED` | `application` | Job requisition application |
| | `APPLICATION` | `APPLICATION_STATUS_CHANGED` | `application` | Stage transition |
| | `APPLICATION` | `APPLICATION_SHORTLISTED` | `application` | Recruiter screening outcome |
| | `APPLICATION` | `APPLICATION_REJECTED` | `application` | Disqualification reason |
| | `APPLICATION` | `APPLICATION_HM_REVIEWED` | `application` | Hiring manager feedback/decision |
| **`interview-service`** | `INTERVIEW` | `INTERVIEW_SCHEDULED` | `interview` | Round type, date, panelists |
| | `INTERVIEW` | `INTERVIEW_RESCHEDULED` | `interview` | New schedule date/time |
| | `INTERVIEW` | `INTERVIEW_CANCELLED` | `interview` | Cancellation reason |
| | `INTERVIEW` | `INTERVIEW_FEEDBACK_SUBMITTED` | `interview` | Score, recommendation |
| | `INTERVIEW` | `INTERVIEW_FEEDBACK_UPDATED` | `interview` | Edited feedback score |
| **`offer-service`** | `OFFER` | `OFFER_CREATED` | `offer` | Offer letter terms |
| | `OFFER` | `OFFER_LINK_ISSUED` | `offer` | Candidate link generation |
| | `OFFER` | `OFFER_WITHDRAWN` | `offer` | Offer withdrawal reason |
| **`document-service`** | `DOCUMENT` | `DOCUMENT_UPLOADED` | `document` | Filename, category, size |
| | `DOCUMENT` | `DOCUMENT_ACCESSED` | `document` | Document view/download audit |
| | `DOCUMENT` | `DOCUMENT_DELETED` | `document` | Document removal |

### 5.2 Fields Safe to Display vs. Sensitive Data Restrictions
- **Safe to Display in UI:**
  - `occurred_at` / `created_at` (formatted local date & time)
  - `action` (e.g., `JOB_CREATED`, `INTERVIEW_SCHEDULED`)
  - `module` / `source_service` (e.g., `JOB`, `INTERVIEW`, `OFFER`)
  - `entity_type` and `entity_id` (e.g., `job #101`, `candidate #42`)
  - `actor_name` and `actor_role` (e.g., `Jane Doe (RECRUITER)`)
  - `outcome` (`SUCCESS`, `FAILED`)
  - `detail` (sanitized human-readable summary)
  - `reason` (rejection or cancellation rationale)
  - `correlation_id` (for cross-service investigation and tracing)
- **Sensitive Fields to Restrict / Mask in UI:**
  - `ip_address` & `user_agent`: Show only in expandable details, never in main table overview.
  - `metadata`: Render as a formatted key-value / JSON tree viewer with automatic redaction of keys matching `password`, `token`, `secret`, `cookie`, `session`, `credential`.
  - `previous_value` / `new_value`: Display in structured diff or inspection drawer with PII masking.
- **Strictly Excluded (Scope Restriction):**
  - Security events like `USER_LOGIN`, `LOGIN_FAILED`, password changes, or OTP requests do not belong in this business audit viewer.

---

## 6. Proposed Frontend Dashboard Feasibility

### A. Audit Overview (Feasibility: PARTIAL)
- **Requirement:** Total audit events, activity grouped by module/service, recent activity timeline.
- **Current Status:**
  - `audit-service` has no dedicated aggregation endpoint (`/api/v1/audit/stats` or `/api/v1/audit/overview`).
  - Total count cannot be determined without either querying a separate count or having the list endpoint return total matching rows.
  - The frontend can compute summary stats client-side over the fetched batch (e.g., distribution of actions/modules over the most recent 50–200 events).
  - *Recommendation:* Support lightweight client-side summary cards for the active batch in Phase 1, and consider a backend aggregate count query in Phase 2 if server-wide stats are required.

### B. Audit Logs Table (Feasibility: FULL)
- **Columns Supported:**
  1. **Date & Time:** `occurred_at` (formatted via `fmtDateTime`)
  2. **Service / Module:** `module` / `source_service`
  3. **Action:** `action` (styled using `StatusBadge`)
  4. **Entity:** `entity_type` + `entity_id`
  5. **Actor:** `actor_name` + `actor_role`
  6. **Outcome:** `outcome` (green for `SUCCESS`, red/amber for `FAILED`)
  7. **Detail:** `detail`
  8. **Correlation ID:** `correlation_id` (truncated with copy-to-clipboard button)

### C. Filters and Search (Feasibility: FULL for core fields, PARTIAL for free-text)
- **Supported by Backend Criteria:**
  - Date Range (`from`, `to`)
  - Action (`action`)
  - Service / Module (`source_service`)
  - Entity Type (`entity_type`)
  - Entity ID (`entity_id`)
  - Actor (`actor` - matches name substring or actor ID)
  - Outcome (`outcome`)
- **Not Supported by Backend Criteria:**
  - Free-text query searching arbitrary words in `detail`, `reason`, or `metadata` (only `actorName` has LIKE search; other fields are equality matchers).
  - Search by `correlation_id` is not currently in `AuditEventSearchCriteria` (though `correlation_id` is indexed and stored in the database).

### D. Pagination & Sorting (Feasibility: PARTIAL)
- **Supported:**
  - Server-side `limit` and `offset` are fully supported by `AuditController.search()`.
  - Default limit is 50, maximum is 200.
- **Gap:**
  - The endpoint returns `List<AuditEventResponse>` directly in the `ApiResponse` payload. It does not return total count (`totalElements`, `totalPages`), so the table pagination cannot know the absolute last page without fetching or having a metadata wrapper.
  - Sorting is fixed server-side to `occurredAt DESC, id DESC`. Dynamic column sorting cannot be handled server-side without backend updates.

### E. Audit Event Details (Feasibility: FULL)
- Endpoint `GET /api/v1/audit/{id}` already exists and accepts both Long primary key `id` and UUID `event_id`.
- The frontend can open a slide-over drawer / modal displaying:
  - Event ID, Tenant ID, Correlation ID
  - Full Actor information (ID, Name, Role)
  - Action, Module, Entity details
  - Detail text and Reason
  - Previous Value vs. New Value diff view
  - Sanitized Metadata JSON viewer
  - Client context: IP Address, User Agent, Ingested Timestamp

---

## 7. API Gap Analysis

| Requirement | Existing API Support | Endpoint | Missing Work / Gaps |
| :--- | :--- | :--- | :--- |
| **List audit events** | Already implemented | `GET /api/v1/audit` | Fully functional. |
| **Pagination (Limit/Offset)** | Already implemented | `GET /api/v1/audit?limit=50&offset=0` | Functional, but does not return total item count. |
| **Date range filtering** | Already implemented | `GET /api/v1/audit?from=...&to=...` | ISO-8601 instant parameters supported. |
| **Service/Module filtering** | Already implemented | `GET /api/v1/audit?source_service=...` | Supported for emitting services. |
| **Action filtering** | Already implemented | `GET /api/v1/audit?action=...` | Supported for exact action names. |
| **Entity filtering** | Already implemented | `GET /api/v1/audit?entity_type=...&entity_id=...` | Supported for type and ID. |
| **Actor filtering** | Already implemented | `GET /api/v1/audit?actor=...` | Substring match on name, exact on ID. |
| **Outcome filtering** | Already implemented | `GET /api/v1/audit?outcome=...` | Exact match on `SUCCESS` / `FAILED`. |
| **Correlation ID search** | Partially implemented | Stored in DB & returned in DTO | `correlation_id` query param not wired into `AuditEventSearchCriteria` or `AuditEventSpecification`. |
| **Audit event details** | Already implemented | `GET /api/v1/audit/{id}` | Supported by Long ID and UUID with tenant guard. |
| **Overview statistics** | Not implemented | None | No summary/metrics endpoint in `audit-service`. |
| **Total record count for pagination** | Not implemented | None | `search()` returns `List<T>`, omitting total elements. |

---

## 8. Recommended Implementation Plan

### 8.1 Proposed Component Structure
```text
frontend/src/
├── pages/
│   └── Audit.jsx                   # Main Audit Dashboard page
├── components/
│   └── audit/
│       ├── AuditOverviewCards.jsx   # Top metric cards (Event count, Active Modules, Success rate)
│       ├── AuditFilterBar.jsx       # Date picker, Module, Action, Actor, Entity inputs
│       ├── AuditTable.jsx           # Configured DataTable with column formatting and badges
│       ├── AuditDetailDrawer.jsx    # Slide-over inspection drawer for selected event
│       └── AuditMetadataViewer.jsx  # Structured JSON / key-value viewer with redaction
├── lib/
│   └── auditApi.js                 # API service functions wrapping fetch calls
```

### 8.2 Frontend API Service Layer (`auditApi.js`)
Create a dedicated API client module `frontend/src/lib/auditApi.js`:
- `getAuditEvents(params)`: Maps UI filter state to query string parameters (`/api/v1/audit`).
- `getAuditEventById(id)`: Retrieves complete event detail (`/api/v1/audit/${id}`).
- Handles standard error wrapping and CSRF compliance.

### 8.3 Recommended Implementation Phases

#### Phase 1: Pure Frontend Implementation (Zero Backend Changes)
1. **Redesign `frontend/src/pages/Audit.jsx`**:
   - Replace the legacy 70-line table with a full-featured dashboard.
   - Implement `AuditFilterBar` with controlled inputs for Module, Action, Entity Type, Actor, and Date Range.
   - Provide client-side summary statistics based on the retrieved event window (e.g. Total in view, Breakdown by module, Outcome ratio).
   - Integrate `AuditDetailDrawer` using `Modal` or slide-over drawer to view full payload, previous/new values, and metadata on row click.
   - Implement offset-based pagination ("Next" / "Previous" page navigation using `limit` and `offset`).
2. **Add Unit & Integration Tests**:
   - `frontend/src/pages/__tests__/Audit.test.jsx` testing rendering, filter changes, row click opening drawer, and error handling.

#### Phase 2: Optional Backend Enhancements (Subject to Future Approval)
1. Add `correlationId` filter to `AuditEventSearchCriteria` and `AuditEventSpecification`.
2. Wrap `ApiResponse<List<AuditEventResponse>>` with pagination metadata (`totalElements`, `totalPages`, `currentPage`) in `AuditController.search()`.
3. Add a dedicated `/api/v1/audit/stats` endpoint for system-wide counts and aggregates if tenant-wide KPIs are needed.

---

## 9. Risks and Verification Checklist

| Risk / Question | Assessment | Mitigation |
| :--- | :--- | :--- |
| **Cross-Tenant Leakage** | LOW risk | Backend `AuditEventService.search()` strictly forces `effectiveTenantId = user.tenantId()` from verified JWT claims. |
| **PII / Secret Exposure** | LOW risk | Password, tokens, and binary contents are already excluded by sanitization utils in ingestion. Frontend detail viewer adds client-side redaction rules. |
| **Large Response Payloads** | LOW risk | Backend caps `limit` at 200 (defaults to 50), preventing massive unpaged JSON downloads. |
| **Missing Total Elements Count** | MEDIUM risk | The UI pagination cannot show "Page 1 of 50" initially; it should show "Page X" with "Next" disabled when retrieved items < `limit`. |

---

## 10. Inspection Summary

The following files were inspected to establish these findings:
1. **Frontend:**
   - [`frontend/src/App.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/App.jsx)
   - [`frontend/src/pages/Audit.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx)
   - [`frontend/src/components/layout/Sidebar.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/layout/Sidebar.jsx) & [`navItems.js`](file:///c:/test-67/talenthiring-java/frontend/src/components/layout/navItems.js)
   - [`frontend/src/components/ui/DataTable.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/components/ui/DataTable.jsx)
   - [`frontend/src/state/AuthContext.jsx`](file:///c:/test-67/talenthiring-java/frontend/src/state/AuthContext.jsx)
   - [`frontend/src/lib/api.js`](file:///c:/test-67/talenthiring-java/frontend/src/lib/api.js)
2. **Audit Service Backend:**
   - [`AuditController.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java)
   - [`AuditEventService.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/service/AuditEventService.java)
   - [`AuditEvent.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/entity/AuditEvent.java)
   - [`AuditEventResponse.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/dto/AuditEventResponse.java)
   - [`AuditEventSearchCriteria.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/dto/AuditEventSearchCriteria.java)
   - [`AuditEventSpecification.java`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/repository/AuditEventSpecification.java)
   - [`V1__create_audit_events_table.sql`](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/resources/db/migration/V1__create_audit_events_table.sql)
3. **API Gateway:**
   - [`application.yaml`](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/resources/application.yaml)
   - [`ServiceRoutesConfiguration.java`](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/config/ServiceRoutesConfiguration.java)
4. **Auth & Permissions:**
   - [`Perm.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/permissions/Perm.java)
   - [`Modules.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/permissions/Modules.java)
   - [`DefaultRoles.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/permissions/DefaultRoles.java)
5. **Microservice Producers:**
   - `AuditClient.java` & controllers in `job-service`, `candidate-service`, `application-service`, `document-service`, `interview-service`, and `offer-service`.

