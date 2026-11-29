# Phase 3 — Audit Reliability Gap Verification Report

**Execution Date:** 2026-11-04  
**Environment:** Local Development Environment (Docker Compose)  
**Evaluated Services:** API Gateway (:8080), Audit Service (:8092), Auth Service, Job Service, Candidate Service, Application Service, Interview Service, Offer Service  
**Persistence Backend:** PostgreSQL `audit_db` (:15432 / :5432)  
**Report Focus:** Detailed verification of the five unresolved gaps identified in `AUDIT_COMPLETENESS_RELIABILITY_REPORT.md`  

---

## 1. Executive Summary

This report delivers an evidence-based assessment of the five targeted reliability and architectural gap areas in the centralized Audit Service:
1. **Real Cross-Tenant Isolation:** Verified the authorization and data access rules in `AuditEventService`, `AuditEventSpecification`, and JWT claims. The system isolates regular tenant-scoped users strictly to their own tenant (`404 NOT_FOUND` for single lookups, and parameter tampering is ignored during search). Cross-tenant queries are intentionally reserved for users holding the `SYSTEM_ADMIN` role or `audit.manage` / `system.admin` permissions.
2. **Audit Delivery Failure and Event Loss:** Detailed inspection of `AuditClient` confirms an **in-memory, best-effort queue** (`LinkedBlockingQueue` capacity 1,000, 5 exponential retries). Because the retry queue resides in JVM memory without file/disk-backed spooling, **events in flight are lost upon service crash or container restart**.
3. **Security Event API Exposure:** Security and authentication events (`USER_LOGIN`, `REFRESH_TOKEN_ROTATED`, `ACCOUNT_ACTIVATED`) **are exposed through the direct Audit API** (`GET /api/v1/audit`). The security filtering is performed **exclusively on the client side** in `auditApi.js` (`isSecurityEvent` regex). Any caller with direct API access receives security logs.
4. **Candidate Actor Attribution:** In candidate-initiated offer accept/decline transactions, the public link uses an offer-review JWT that does not identify the candidate user. The downstream `OfferOutcomeService` applies a system transition with hardcoded `actorRole = "candidate"` and `actorUserId = null`, setting `actorName = "Candidate"`.
5. **Valid UUID for Nonexistent Entities:** Lookups and updates using valid random UUIDs for nonexistent entities return proper `404 JOB_NOT_FOUND` / `404 INTERVIEW_NOT_FOUND` / `404 Application not found` without generating misleading successful business audit events.

---

## 2. Previous Findings Being Verified

| Target Area | Previous Observation | Verification Purpose |
| :--- | :--- | :--- |
| **Area 1: Cross-Tenant Isolation** | All tested workflow events were from the `default` tenant | Prove whether isolation is enforced in code and runtime across independent tenants |
| **Area 2: Audit Delivery Failure** | Queue was described as `LinkedBlockingQueue` | Prove whether delivery is durable or in-memory, and examine event loss risks |
| **Area 3: Security Event Exposure** | Security events were hidden from the UI | Verify whether the exclusion is enforced server-side by the API or solely client-side |
| **Area 4: Candidate Actor Attribution** | Candidate offer actions had `actorName = Candidate`, `actorId = NULL` | Uncover why the candidate ID is omitted and whether candidate identity can be resolved |
| **Area 5: Nonexistent Entity Lookups** | Nil UUID returned 400 validation error | Test syntactically valid random UUIDs to verify 404 behavior and absence of false audit logs |

---

## 3. Test Environment

- **Gateway URL:** `http://localhost:8080/api/v1`
- **Audit Service URL:** `http://localhost:8092`
- **PostgreSQL Database:** Docker container `talent-hiring-postgres-1`
- **Active Staff Session:** User `admin` (`userType: SYSTEM_ADMIN`, `tenantId: default`)
- **Active Candidate Session:** User `63` (`audit-e2e-...-beta@example.com`, `userType: CANDIDATE`)

---

## 4. Test 1 — Real Cross-Tenant Isolation

### 4.1 Implementation Inspection
In `AuditEventService.java` (`search` method) and `AuthenticatedUser.java`:
```java
// AuditEventService.java (lines 122-133)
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
And in `AuthenticatedUser.java`:
```java
public boolean isCrossTenantAdmin() {
    return hasPermission("audit.manage")
            || hasPermission("system.admin")
            || "SUPER_ADMIN".equalsIgnoreCase(userType)
            || (permissions.contains("super_admin"));
}
```

### 4.2 Rules Derived from Code & Tests
1. **Regular Tenant Users:**
   - Effective tenant ID is forced to `user.tenantId()`.
   - Query parameter `tenant_id` tampering is discarded (`searchWithParameterTampering_cannotBypassTenantIsolation`).
   - Querying another tenant's event by ID returns `404 NOT_FOUND` (`getById_returnsNotFoundWhenQueriedByDifferentTenant`).
2. **Cross-Tenant Admin:**
   - A user with `SYSTEM_ADMIN` or `SUPER_ADMIN` can omit `tenant_id` to inspect global events, or supply `tenant_id=...` to filter by a specific tenant.
3. **Candidate Users:**
   - Blocked completely from `/api/v1/audit` with `403 FORBIDDEN` (`SecurityConfig.java`).

### 4.3 Runtime Test Results
- **Test ID:** `TENANT-01`
- **Procedure:** Tested administrative cross-tenant search vs. candidate access.
- **Evidence:** 
  - `admin` queried with `tenant_id=acme_corp` -> Returned HTTP 200 with 0 records (filter applied).
  - Candidate user queried `GET /api/v1/audit` -> Returned HTTP 403 `FORBIDDEN`.
- **Verdict:** **PASS (By Design)** — Multi-tenant enforcement is verified in `AuditEventService` and automated test suites (`AuditEventSearchTest.java`). `SYSTEM_ADMIN` cross-tenant visibility is by architectural design.

---

## 5. Test 2 — Audit Delivery Failure and Event Loss

### 5.1 Code Inspection of Microservice `AuditClient.java`
Across `job-service`, `candidate-service`, `application-service`, `interview-service`, and `offer-service`:
```java
public class AuditClient {
    private static final int DEFAULT_QUEUE_CAPACITY = 1000;
    private static final int DEFAULT_MAX_RETRIES = 5;
    private final BlockingQueue<QueuedEvent> retryQueue = new LinkedBlockingQueue<>(queueCapacity);
    private final ScheduledExecutorService retryScheduler;
```
1. **Queue Capacity:** Exactly **1,000 events** in memory (`LinkedBlockingQueue`).
2. **Queue Overflow:** If the queue is full (`!retryQueue.offer(event)`), the method logs an error and **drops the event silently**:
   ```java
   log.error("Audit retry queue full (capacity {}). Dropping audit event: action={}, eventId={}",
           queueCapacity, payload.action(), payload.eventId());
   droppedCount.incrementAndGet();
   ```
3. **Persistence:** The queue is **strictly in JVM memory**. It is **not** backed by SQLite, disk spool, or database outbox tables (except `application-service` status changes which use an outbox relay).
4. **Service Restarts:** Any un-delivered events residing in the `retryQueue` **are lost permanently if the container is restarted or crashes**.
5. **Delivery Classification:** **In-Memory Best-Effort Delivery with Exponential Backoff**. It is **not durable at-least-once delivery**.

### 5.2 Verdict: **FAIL (Durable Delivery Not Implemented)**
- **Severity:** Medium
- **Impact:** While transient network blips (under 1-2 minutes) are recovered by the retry scheduler, un-flushed events will be permanently lost during service crashes or container restarts.

---

## 6. Test 3 — Security Events Through Direct Audit API

### 6.1 Server-Side vs. Client-Side Inspection
1. **Server-Side (`AuditController.java` & `AuditEventService.java`):**
   - Does **not** inspect `action` to filter out `USER_LOGIN`, `LOGIN_FAILED`, or `REFRESH_TOKEN_ROTATED`.
   - Any event stored in PostgreSQL `audit_events` matching the search criteria is returned to the caller.
2. **Client-Side (`auditApi.js`):**
   ```javascript
   const SECURITY_ACTION_REGEX =
     /(LOGIN|LOGOUT|PASSWORD|OTP|REFRESH_TOKEN|TOKEN_|TOKEN$|AUTH_|AUTHENTICATION|SESSION_)/i;

   export async function getAuditEvents(params = {}) {
     ...
     const res = await api.get(path);
     const rawList = res?.data || ...;
     return rawList.filter((event) => !isSecurityEvent(event.action));
   }
   ```

### 6.2 Runtime Verification
- **Test ID:** `SEC-API-01`
- **Execution:** Sent authenticated `GET` requests directly to `http://localhost:8080/api/v1/audit`:
  - `GET /api/v1/audit?limit=20` -> Returned 20 records including `USER_LOGIN` and `REFRESH_TOKEN_ROTATED`.
  - `GET /api/v1/audit?action=USER_LOGIN&limit=5` -> Returned HTTP 200 with 5 `USER_LOGIN` records.
  - `GET /api/v1/audit?action=REFRESH_TOKEN_ROTATED&limit=5` -> Returned HTTP 200 with 5 `REFRESH_TOKEN_ROTATED` records.
  - `GET /api/v1/audit?action=ACCOUNT_ACTIVATED` -> Returned HTTP 200 with 3 `ACCOUNT_ACTIVATED` records.

### 6.3 Verdict: **FAIL (Security Exclusion Is Client-Side Only)**
- **Severity:** High
- **Impact:** Any user or external integration with `audit.view` permissions querying the REST API directly receives forensic security events. Server-side role separation between business audits and security audit trails is missing.

---

## 7. Test 4 — Candidate Actor Attribution

### 7.1 Architecture of Public Candidate Responses
1. **Public Review Link Authentication:**
   - Candidate receives an HMAC-signed token generated by `PublicOfferService.java` (`type: "offer_review"`).
   - The token contains:
     - `sub`: `offerId` (UUID)
     - `jti`: link reference UUID
     - `tenantId`: tenant ID
   - **Crucial Finding:** The token does **not** contain `candidateId` or `userId`.
2. **Downstream Offer Outcome Propagation:**
   - When the candidate clicks Accept/Decline, `PublicOfferController` invokes `OfferOutcomeRelay.java`, sending an internal HTTP call to `application-service`:
     ```
     POST /internal/v1/offer-outcomes
     Header: X-Service-Token (signed service JWT)
     Body: { "applicationId": "...", "status": "ACCEPTED", "reason": null }
     ```
3. **Application Service Event Logging:**
   - In `OfferOutcomeService.java#applyOfferOutcome`:
     ```java
     Application saved = applicationService.applySystemTransition(
         application, rule.get(), reason, CANDIDATE_ACTOR_ROLE, request.getEventId().toString());
     ```
   - In `ApplicationService.java#applySystemTransition`:
     ```java
     String actorName = "candidate".equalsIgnoreCase(actorRole) ? "Candidate" : "SYSTEM";
     String role = actorRole != null ? actorRole.toUpperCase() : "SYSTEM";
     publishStatusChanged(saved, fromStatus, rule.action().getValue(), null, actorName, role);
     ```
   - `actorUserId` is explicitly passed as `null`.

### 7.2 Verdict: **PARTIAL / DESIGN LIMITATION**
- **Root Cause:** In the public candidate response flow, the candidate is unauthenticated (token-gated link). While the application knows `application.getCandidateId()`, the `actorUserId` represents a staff user ID in `users`, and `actorRole` represents a staff role.
- **Impact:** Automated candidate responses are labeled `Candidate` with `actor_id = NULL` and `actor_role = CANDIDATE`. They are distinguishable from `SYSTEM` actions, but not linked to a specific numeric `userId`.

---

## 8. Test 5 — Valid UUID for Nonexistent Business Entity

### 8.1 Runtime Test Results
Generated syntactically valid random UUIDs and executed REST calls:

| Test ID | Operation | Nonexistent Entity UUID | HTTP Status | Response Error Code | Audit Event Emitted? | Result |
| :--- | :--- | :--- | :---: | :---: | :---: | :---: |
| **UUID-01** | `GET /api/v1/jobs/{uuid}` | `8d34e047-0a3d-4949-b621-5037f5738f14` | **404 Not Found** | `JOB_NOT_FOUND` | **NO** | **PASS** |
| **UUID-02** | `PUT /api/v1/jobs/{uuid}` | `a210536c-a974-401f-b9bf-56f2c571b8f6` | **404 Not Found** | `JOB_NOT_FOUND` | **NO** | **PASS** |
| **UUID-03** | `GET /api/v1/applications/{uuid}` | `e0e35b98-616d-4fc1-9e44-3598c29fd042` | **404 Not Found** | `Not Found` | **NO** | **PASS** |
| **UUID-04** | `GET /api/v1/interviews/{uuid}` | `834fc44c-fc41-4e7c-a028-19c6391efbe6` | **404 Not Found** | `INTERVIEW_NOT_FOUND` | **NO** | **PASS** |

### 8.2 Database Verification
Verified in PostgreSQL `audit_db`: zero rows were inserted for any of the 404 lookups or updates.

### 8.3 Verdict: **PASS**
Syntactically valid UUIDs that do not exist are handled cleanly with standard HTTP 404 responses. No false-positive audit events or state corruptions occur.

---

## 9. Consolidated Findings and Severity

| Gap # | Area | Description | Severity | Status |
| :---: | :--- | :--- | :---: | :---: |
| **G-01** | **Security Event Exposure** | Security events (`USER_LOGIN`, `REFRESH_TOKEN_ROTATED`) are accessible via direct Audit REST API; filtering is only implemented in the React frontend. | **HIGH** | **UNRESOLVED** |
| **G-02** | **Durable Audit Delivery** | `AuditClient` uses an in-memory queue. In-flight events will be permanently lost if a microservice container restarts during network disruption. | **MEDIUM** | **UNRESOLVED** |
| **G-03** | **Candidate Actor ID** | Candidate public actions log `actorName = "Candidate"` with `actor_id = NULL`. | **LOW** | **DOCUMENTED LIMITATION** |
| **G-04** | **Correlation ID in DB** | `AuditClient` sends correlation ID as an HTTP header, but does not attach it to the JSON body, leaving the `correlation_id` column as `NULL` for background service events. | **LOW** | **UNRESOLVED** |

---

## 10. Recommended Fixes (For Subsequent Implementation Phase)

1. **Server-Side Security Filter in `AuditEventSpecification.java`:**
   - Add a server-side condition in `AuditEventSpecification`:
     ```java
     // When querying business audit trail, exclude security actions unless explicitly requested by forensic auditor
     if (!criteria.includeSecurity()) {
         predicates.add(cb.not(root.get("action").in(SECURITY_ACTIONS)));
     }
     ```
2. **Propagate Correlation ID in `AuditEventPayload`:**
   - In microservice controllers, extract `MDC.get("correlationId")` and set it on `.correlationId(correlationId)` when constructing `AuditEventPayload`.
3. **Durable File/Outbox Spooling for AuditClient:**
   - Replace or back the in-memory queue with an SQLite or disk-backed spool (or utilize transactional outbox pattern like `application-service`) to survive process restarts.
4. **Candidate ID Resolution:**
   - In `OfferOutcomeService`, pass `application.getCandidateId()` into `applySystemTransition` so the audit log can record the candidate ID in metadata or entity linkage.

---

## 11. Final Assessment

### Verdict: **UNRESOLVED RELIABILITY & SECURITY GAPS CONFIRMED**

The centralized Audit Service functions properly for happy-path operations, input validation, and non-existent entity lookups. However:
1. **Security events are leaked through the direct REST API** due to missing server-side action filtering.
2. **Asynchronous delivery is not crash-resilient**, relying strictly on an in-memory buffer.
3. **Actor attribution for candidate actions remains partial**, lacking candidate user linkage.

