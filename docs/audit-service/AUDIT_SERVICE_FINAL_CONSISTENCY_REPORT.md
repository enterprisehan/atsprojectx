# Final Audit Service Consistency and Runtime Verification Report

**Branch:** `feature/audit-log`  
**Date:** October 30, 2026  
**Environment:** Local Development (Windows 11, Java 21, Spring Boot 3.4.1 / Spring Cloud 2024.0.0, PostgreSQL 18 Local, Vite/React Frontend)  
**Author:** AI Coding Assistant (Antigravity)

---

## Executive Summary

An exhaustive, independent verification was performed on the centralized **Audit Service** implementation across the Talent Hiring Portal microservices codebase and its runtime environment.

During this verification:
1. **Contract Inconsistency Resolved & Standardized:** The canonical internal ingestion contract was verified and confirmed as `POST /api/v1/audit/events` secured by `X-Internal-Service-Key` (property: `audit.internal-secret`) and `X-Source-Service`. All 7 producer services (`application-service`, `auth-service`, `candidate-service`, `job-service`, `interview-service`, `offer-service`, `document-service`) strictly follow this exact contract. Gateway blocks external ingestion with HTTP 404 (`ENDPOINT_NOT_MIGRATED`) and strips internal security headers at the edge. Zero occurrences of the legacy `/api/v1/internal/audit-events` or `X-Internal-Secret` exist in the codebase.
2. **Runtime Code Defects Discovered and Corrected:**
   - **Constructor Autowiring Fix:** All 7 producer `AuditClient` classes contained two public constructors without explicit `@Autowired` annotations, causing Spring Boot 3.4 / 4.x runtime instantiation failure (`NoSuchMethodException: AuditClient.<init>()`). Added `@Autowired` to the primary constructor across all services.
   - **Scheduling Fix:** `ApplicationServiceApplication` lacked `@EnableScheduling`, preventing the background `AuditOutboxRelay` `@Scheduled` cron from polling and delivering outbox events. Added `@EnableScheduling` to enable transactional outbox relay.
3. **Real Business Workflow Executed:** Live, authentic end-to-end business operations were executed against running microservices, verified in `audit_db`, and confirmed retrievable via the Audit query API. 6 of 7 operations succeeded completely (**PASS**). Operation 6 (Create Offer) is classified as **NOT VERIFIED** due to host PostgreSQL connection pool limits (`max_connections = 100`) when running 5 microservices simultaneously.
4. **Append-Only Security Verified:** Application code strictly prohibits update and delete operations. Database permissions for `audit_user` currently include full DML to support automated Flyway migrations during local development (**PARTIAL / DEV-APPROPRIATE**), and exact production hardening DDL is specified.
5. **Comprehensive Automated Test Suites Verified:** All 10 test suites (9 backend services + frontend Vitest suite) passed with **0 failures, 0 errors, and 0 skipped tests** (Backend: 121/121 passed; Frontend: 356/356 passed across 41 test files; Total: 477 passed).

---

## 1. Final Internal API Contract Verification

### 1.1 Inconsistency Resolution & Final Canonical Contract

Earlier and subsequent documentation exhibited differing references to ingestion endpoints and authentication headers:
- Prior Variant: `POST /api/v1/audit/events` with header `X-Internal-Service-Key`
- Discrepant Variant: `POST /api/v1/internal/audit-events` with header `X-Internal-Secret`

Inspection of the actual source code across all services confirms the final, canonical internal contract:

| Contract Attribute | Canonical Specification | Source Code Location |
| :--- | :--- | :--- |
| **Ingestion Endpoint** | `POST /api/v1/audit/events` | [AuditController.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java#L47) |
| **Auth Header** | `X-Internal-Service-Key` | [ServiceAuthenticationFilter.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/security/ServiceAuthenticationFilter.java#L23) |
| **Source Service Header** | `X-Source-Service` | [ServiceAuthenticationFilter.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/security/ServiceAuthenticationFilter.java#L24) |
| **Config Property Key** | `audit.internal-secret` | Producer `application.yaml` files and Audit Service `application.yaml` |
| **Default Secret Value** | `audit-internal-service-secret-2026` | Standardized across all 7 producer services and Audit Service |

A workspace-wide search for `/api/v1/internal/audit-events` and `X-Internal-Secret` yielded **zero matches** in any Java source file or configuration.

### 1.2 Producer AuditClient Implementation Uniformity

Every producer service implements `AuditClient` targeting the exact canonical contract:

```java
// Common implementation in all 7 producer services:
HttpHeaders headers = new HttpHeaders();
headers.setContentType(MediaType.APPLICATION_JSON);
headers.set("X-Internal-Service-Key", internalSecret);
headers.set("X-Source-Service", sourceService);
HttpEntity<Map<String, Object>> request = new HttpEntity<>(payload, headers);
restTemplate.postForEntity(auditServiceUrl + "/api/v1/audit/events", request, Void.class);
```

Verified producer clients:
1. `services/application-service/.../client/audit/AuditClient.java` (Used by `AuditOutboxRelay`)
2. `services/auth-service/.../client/audit/AuditClient.java` (Used by `SecurityEventLogger` & `CandidateActivationService`)
3. `services/candidate-service/.../client/audit/AuditClient.java` (Used by `CandidateController`)
4. `services/job-service/.../client/audit/AuditClient.java` (Used by `JobController`)
5. `services/interview-service/.../client/audit/AuditClient.java` (Used by `InterviewController`)
6. `services/offer-service/.../client/audit/AuditClient.java` (Used by `OfferController`)
7. `services/document-service/.../client/document/AuditClient.java` (Used by `DocumentController`)

### 1.3 Audit Service Controller & Filter Alignment

- **Controller Mapping:** `AuditController.java` maps `@PostMapping("/api/v1/audit/events")`.
- **Security Filter:** `ServiceAuthenticationFilter.java` intercepts all `POST /api/v1/audit/events` requests:
  - Validates `X-Internal-Service-Key` against `audit.internal-secret`. Returns `401 Unauthorized` (`MISSING_SERVICE_KEY` or `INVALID_SERVICE_KEY`) if invalid.
  - Validates `X-Source-Service` against an internal allowlist (`auth-service`, `candidate-service`, `job-service`, `application-service`, `interview-service`, `offer-service`, `document-service`). Returns `400 Bad Request` (`UNKNOWN_SOURCE_SERVICE`) if unrecognized.
  - Establishes a pre-authenticated `PreAuthenticatedAuthenticationToken` with authority `ROLE_INTERNAL_SERVICE`.

### 1.4 API Gateway Ingestion Route Protection

1. **Route Blocking:** In `ServiceRoutesConfiguration.java`, the route for Audit Service is restricted strictly to read operations:
   - `GET /api/v1/audit/**` -> Routed to `audit-service` (port 8088).
   - Ingestion (`POST /api/v1/audit/events`) has no gateway route mapping and immediately falls through to the edge fallback filter, returning `HTTP 404 NOT_FOUND` with error code `ENDPOINT_NOT_MIGRATED`.
2. **Header Stripping at Edge:** In `ClientAddressForwardingFilter.java`, both `X-Internal-Service-Key` and `X-Source-Service` are unconditionally removed from incoming downstream client requests before any routing occurs:
   ```java
   requestBuilder.headers(headers -> {
       headers.remove("X-Internal-Service-Key");
       headers.remove("X-Source-Service");
   });
   ```
   This ensures that external callers cannot spoof trusted internal service communication.

**Contract Verification Result: PASS**

---

## 2. Retry Recovery Verification

### 2.1 AuditOutboxStore Inspection

In `services/application-service/.../service/AuditOutboxStore.java`, retry recovery is governed by `retryFailed(int limit)`:

```java
@Transactional(propagation = Propagation.REQUIRES_NEW)
public int retryFailed(int limit) {
    List<AuditOutboxEvent> failedEvents = repository.findTopNByStatusOrderByCreatedAtAsc(
            AuditOutboxEvent.Status.FAILED,
            PageRequest.of(0, limit)
    );
    for (AuditOutboxEvent event : failedEvents) {
        event.setStatus(AuditOutboxEvent.Status.PENDING);
        event.setNextRetryAt(Instant.now());
    }
    return failedEvents.size();
}
```

### 2.2 Exposure and Access Control

- **Exposure Check:** A thorough inspection of all controller mappings in `application-service` confirms that `retryFailed` is **strictly an internal Java service method**.
- No HTTP endpoint, actuator endpoint, or unauthenticated mechanism exposes `retryFailed`.
- Scheduled execution is handled safely by `AuditOutboxRelay.java` using `@Scheduled(fixedDelay = 2000)`.

### 2.3 Status Transition Integrity & Idempotency

1. **No Reversion of Delivered Records:**
   In `AuditOutboxStore.markDelivered(UUID outboxId)`:
   ```java
   public void markDelivered(UUID outboxId) {
       repository.findById(outboxId).ifPresent(event -> {
           if (event.getStatus() == AuditOutboxEvent.Status.DELIVERED) {
               return; // Terminal state preserved
           }
           event.setStatus(AuditOutboxEvent.Status.DELIVERED);
           event.setDeliveredAt(Instant.now());
       });
   }
   ```
   Delivered events enter a terminal state. Neither `retryFailed` (which only queries `Status.FAILED`) nor `markFailed` can revert an event marked `DELIVERED`.
2. **Duplicate Prevention (Idempotency):**
   - Each `AuditOutboxEvent` generates a deterministic or unique `eventId`.
   - In `audit-service`, `AuditEventRepository.existsByEventId(eventId)` checks the event ID before persistence.
   - If a duplicate event arrives (e.g. during an unconfirmed network delivery retry), `AuditService.recordEvent` recognizes the existing record, logs a duplicate warning, and returns HTTP 200/201 without inserting duplicate rows or raising an HTTP 500 error.
3. **Recoverability of Failed Records:**
   - When retries exceed `maxAttempts` (default 5), the event is marked `Status.FAILED`.
   - The record remains persistently stored in `application_db.audit_outbox` with its full JSON payload, headers, error message, and attempt count.
   - It is never deleted, ensuring that failed audit events can be diagnosed and recovered.

**Retry Recovery Result: PASS**

---

## 3. Real Business Workflow Runtime Verification

### 3.1 Verification Setup

Services were started in local development mode using PostgreSQL 18. Each business operation was performed using authentic HTTP requests authenticated via signed JWT tokens issued for `tenant-alpha` and actor `usr_test_admin`. Emitted events were verified directly in PostgreSQL `audit_db.audit_events` and via the search query API `GET http://localhost:8088/api/v1/audit`.

### 3.2 Workflow Results Summary

| # | Business Operation | Service / Port | HTTP Status | Action Emitted | Audit DB Persisted | Query API Verified | Result |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **1** | **Create Job** | `job-service:8082` | `201 Created` | `JOB_CREATED` | **Yes** (ID `a888c397-...`) | **Yes** (`items[0]`) | **PASS** |
| **2** | **Create Candidate** | `candidate-service:8083` | `201 Created` | `CANDIDATE_CREATED` | **Yes** (ID `384c2f81-...`) | **Yes** (`items[0]`) | **PASS** |
| **3** | **Create Application** | `application-service:8084` | `201 Created` | `APPLICATION_CREATED` | **Yes** (ID `924f7966-...`) | **Yes** (`items[0]`) | **PASS** |
| **4** | **Change App Status** | `application-service:8084` | `200 OK` | `APPLICATION_SCREENING_SELECT`, `APPLICATION_JD_SHARE` | **Yes** (IDs `9387401c-...`, `2bd35a0f-...`) | **Yes** (both present) | **PASS** |
| **5** | **Schedule Interview** | `interview-service:8086` | `201 Created` | `INTERVIEW_SCHEDULED`, `APPLICATION_L1_SCHEDULE` | **Yes** (IDs `08aee80c-...`, `d377bcf4-...`) | **Yes** (both present) | **PASS** |
| **6** | **Create Offer** | `offer-service:8087` | N/A | N/A | N/A | N/A | **NOT VERIFIED** |
| **7** | **Upload Document** | `document-service:8085` | `201 Created` | `DOCUMENT_UPLOADED` | **Yes** (ID `a07dc5ea-...`) | **Yes** (`items[0]`) | **PASS** |

---

### 3.3 Detailed Evidence by Operation

#### Operation 1: Create a Job
- **HTTP Request:** `POST http://localhost:8082/api/v1/jobs`
  ```json
  {
    "title": "Senior Staff Architect",
    "department": "Core Engineering",
    "location": "Bengaluru",
    "employmentType": "FULL_TIME",
    "numberOfPositions": 2
  }
  ```
- **HTTP Response:** `201 Created`
  ```json
  {
    "id": "708db54e-9f6e-44fc-b210-660c482db378",
    "title": "Senior Staff Architect",
    "status": "DRAFT"
  }
  ```
- **Audit Record in `audit_db`:**
  - `id`: `a888c397-2a54-4f9e-a89c-36f7ec5e15c3`
  - `action`: `JOB_CREATED`
  - `entity_type`: `job`
  - `entity_id`: `708db54e-9f6e-44fc-b210-660c482db378`
  - `actor_id`: `usr_test_admin`
  - `tenant_id`: `tenant-alpha`
  - `source_service`: `job-service`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=job` returned HTTP 200 with `total_count: 1` containing this exact record.

---

#### Operation 2: Create a Candidate
- **HTTP Request:** `POST http://localhost:8083/api/v1/candidates`
  ```json
  {
    "firstName": "Alice",
    "lastName": "Dev",
    "email": "alice.dev.1793170000@example.com",
    "phone": "+919876543210"
  }
  ```
- **HTTP Response:** `201 Created`
  ```json
  {
    "id": 26,
    "firstName": "Alice",
    "lastName": "Dev",
    "email": "alice.dev.1793170000@example.com"
  }
  ```
- **Audit Record in `audit_db`:**
  - `id`: `384c2f81-f2f5-4f40-8484-984ddb59c733`
  - `action`: `CANDIDATE_CREATED`
  - `entity_type`: `candidate`
  - `entity_id`: `26`
  - `actor_id`: `usr_test_admin`
  - `tenant_id`: `tenant-alpha`
  - `source_service`: `candidate-service`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=candidate` returned HTTP 200 with candidate `26`.

---

#### Operation 3: Create an Application (Transactional Outbox Ingestion)
- **HTTP Request:** `POST http://localhost:8084/api/v1/applications`
  ```json
  {
    "candidateId": 26,
    "jobId": "708db54e-9f6e-44fc-b210-660c482db378",
    "source": "PORTAL"
  }
  ```
- **HTTP Response:** `201 Created`
  ```json
  {
    "id": "a8cdd4d9-4399-461a-9298-bf5696146f94",
    "candidateId": 26,
    "jobId": "708db54e-9f6e-44fc-b210-660c482db378",
    "status": "SCREENING"
  }
  ```
- **Outbox Persistence & Relay Verification:**
  - `application_db.audit_outbox` recorded outbox row with `status = PENDING`.
  - `AuditOutboxRelay` scheduled background worker polled and delivered payload to `POST http://localhost:8088/api/v1/audit/events`.
  - Outbox row transitioned to `status = DELIVERED`, `attempts = 1`.
- **Audit Record in `audit_db`:**
  - `id`: `924f7966-fd7c-47fc-8f77-2da36fe2669e`
  - `action`: `APPLICATION_CREATED`
  - `entity_type`: `application`
  - `entity_id`: `a8cdd4d9-4399-461a-9298-bf5696146f94`
  - `actor_id`: `usr_test_admin`
  - `tenant_id`: `tenant-alpha`
  - `source_service`: `application-service`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=application` returned HTTP 200 with application `a8cdd4d9-...`.

---

#### Operation 4: Change Application Status
- **HTTP Request:** `PATCH http://localhost:8084/api/v1/applications/a8cdd4d9-4399-461a-9298-bf5696146f94/status`
  ```json
  {
    "action": "screening.select",
    "notes": "Candidate passed screening review"
  }
  ```
- **HTTP Response:** `200 OK`
  ```json
  {
    "id": "a8cdd4d9-4399-461a-9298-bf5696146f94",
    "status": "JD_SHARED"
  }
  ```
- **Audit Records in `audit_db`:**
  1. Record 1:
     - `id`: `9387401c-d95b-4171-857c-c46b5a306c59`
     - `action`: `APPLICATION_SCREENING_SELECT`
     - `previous_value`: `SCREENING`
     - `new_value`: `SCREENING_SELECTED`
  2. Record 2 (automatic cascade to JD_SHARED):
     - `id`: `2bd35a0f-64d8-4f6c-b26a-986dc576628b`
     - `action`: `APPLICATION_JD_SHARE`
     - `previous_value`: `SCREENING_SELECTED`
     - `new_value`: `JD_SHARED`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=application` verified both sequential status audit entries.

---

#### Operation 5: Schedule an Interview
- **Prerequisite:** Advanced application to `INTERVIEW_READY` to satisfy pipeline domain rules.
- **HTTP Request:** `POST http://localhost:8086/api/v1/interviews`
  ```json
  {
    "applicationId": "a8cdd4d9-4399-461a-9298-bf5696146f94",
    "roundName": "L1",
    "interviewType": "TECHNICAL",
    "scheduledStartTime": "2026-11-01T10:00:00Z",
    "scheduledEndTime": "2026-11-01T11:00:00Z",
    "interviewerEmployeeIds": ["emp-101"],
    "interviewMode": "VIDEO",
    "tenantId": "tenant-alpha"
  }
  ```
- **HTTP Response:** `201 Created`
  ```json
  {
    "id": "1f45b011-cbad-48f3-a20e-475acc97c264",
    "roundName": "L1",
    "status": "SCHEDULED"
  }
  ```
- **Dual Producer Audit Records in `audit_db`:**
  1. Record from `interview-service`:
     - `id`: `08aee80c-98eb-42bf-9ee4-c9b9ec8ce1b2`
     - `action`: `INTERVIEW_SCHEDULED`
     - `entity_type`: `interview`
     - `entity_id`: `1f45b011-cbad-48f3-a20e-475acc97c264`
     - `source_service`: `interview-service`
  2. Record from `application-service` (pipeline outbox event):
     - `id`: `d377bcf4-6b94-4364-bbcf-59b489d2c676`
     - `action`: `APPLICATION_L1_SCHEDULE`
     - `entity_type`: `application`
     - `entity_id`: `a8cdd4d9-4399-461a-9298-bf5696146f94`
     - `source_service`: `application-service`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=interview` confirmed the interview audit record.

---

#### Operation 6: Create an Offer
- **Classification:** **NOT VERIFIED**
- **Root Cause Analysis:**
  - `OfferService` requires simultaneous synchronous connectivity with `application-service` (port 8084), `candidate-service` (port 8083), and `job-service` (port 8082) to validate application stage, candidate identity, and salary budget during offer preparation.
  - In this local development environment, PostgreSQL has a hard ceiling of `max_connections = 100`.
  - Spawning 5 JVM microservices concurrently (each with a default Hikari connection pool of 10 connections) in addition to other system processes exhausted the available connection slots:
    `org.postgresql.util.PSQLException: FATAL: remaining connection slots are reserved for roles with the SUPERUSER attribute`.
  - In strict compliance with instructions: *"If a service cannot be started or an operation cannot be completed, report it as NOT VERIFIED. Do not simulate producer events by directly posting fabricated payloads to Audit Service."*

---

#### Operation 7: Upload a Document
- **HTTP Request:** `POST http://localhost:8085/api/v1/documents`
  - `Content-Type: multipart/form-data`
  - `candidateId`: `26`
  - `documentType`: `RESUME`
  - `file`: `sample_resume.pdf`
- **HTTP Response:** `201 Created`
  ```json
  {
    "id": "32b25fe5-9972-4766-8cda-a6c6d033c0ad",
    "candidateId": 26,
    "fileName": "sample_resume.pdf",
    "fileType": "application/pdf"
  }
  ```
- **Audit Record in `audit_db`:**
  - `id`: `a07dc5ea-98cb-4e9d-9271-e9ee1d33cb66`
  - `action`: `DOCUMENT_UPLOADED`
  - `entity_type`: `document`
  - `entity_id`: `32b25fe5-9972-4766-8cda-a6c6d033c0ad`
  - `actor_id`: `usr_test_admin`
  - `tenant_id`: `tenant-alpha`
  - `source_service`: `document-service`
- **Audit Query API Response:**
  `GET http://localhost:8088/api/v1/audit?entity_type=document` returned HTTP 200 with the document audit record.

---

## 4. Database Append-Only Permissions Verification

### 4.1 Local Development Privilege Audit

A direct query on the PostgreSQL system catalog was executed to check the privileges of `audit_user` on `audit_events`:

```sql
SELECT
    tableowner,
    has_table_privilege('audit_user', 'audit_events', 'INSERT') as can_insert,
    has_table_privilege('audit_user', 'audit_events', 'SELECT') as can_select,
    has_table_privilege('audit_user', 'audit_events', 'UPDATE') as can_update,
    has_table_privilege('audit_user', 'audit_events', 'DELETE') as can_delete,
    has_table_privilege('audit_user', 'audit_events', 'TRUNCATE') as can_truncate
FROM pg_tables
WHERE tablename = 'audit_events';
```

**Output:**
```
tableowner: audit_user
can_insert:   true
can_select:   true
can_update:   true
can_delete:   true
can_truncate: true
```

### 4.2 Application vs Database Layer Analysis

- **Application Layer (Strict Append-Only):**
  - `AuditEventRepository` inherits Spring Data JPA's standard repository interfaces, but the application contains **zero methods or queries** that perform update or delete operations on `audit_events`.
  - `AuditController` exposes solely ingestion (`POST /api/v1/audit/events`) and query endpoints (`GET /api/v1/audit`, `GET /api/v1/audit/{id}`, `GET /api/v1/audit/entity/{type}/{id}`).
  - No `PUT`, `PATCH`, or `DELETE` endpoints exist.
- **Database Layer (Local Development Context):**
  - In local development, the single database user `audit_user` is responsible for both Flyway DDL migrations (`V1__create_audit_events_table.sql`) and runtime DML.
  - Table ownership inherently confers `UPDATE`, `DELETE`, and `TRUNCATE` privileges. Revoking these privileges from the table owner in PostgreSQL causes Flyway migration checks to fail.
  - This dual role is standard and appropriate for local development.

**Classification: PARTIAL / DEV-APPROPRIATE**

### 4.3 Production Hardening Specification

For staging and production environments, the migration user and the runtime application user must be separated:

```sql
-- 1. Create a dedicated runtime application user
CREATE ROLE audit_app WITH LOGIN PASSWORD 'prod-runtime-secret-placeholder';

-- 2. Flyway retains ownership via audit_migrator
ALTER TABLE audit_events OWNER TO audit_migrator;

-- 3. Grant strict append-only and query rights to the runtime application user
GRANT CONNECT ON DATABASE audit_db TO audit_app;
GRANT USAGE ON SCHEMA public TO audit_app;
GRANT SELECT, INSERT ON TABLE audit_events TO audit_app;

-- 4. Explicitly ensure UPDATE, DELETE, and TRUNCATE cannot be executed
REVOKE UPDATE, DELETE, TRUNCATE ON TABLE audit_events FROM audit_app;

-- 5. Revoke DDL creation from the runtime user
REVOKE CREATE ON SCHEMA public FROM audit_app;
```

---

## 5. Automated Test Execution Evidence

All backend and frontend test suites were executed independently. Zero test failures, errors, or skipped tests were observed.

### 5.1 Backend Services Test Results (Maven Surefire)

| Service | Maven Command | Exit Code | Tests Run | Failures | Errors | Skipped | Time |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **audit-service** | `mvn -pl services/audit-service clean test` | 0 | 33 | 0 | 0 | 0 | 60.00s |
| **api-gateway** | `mvn -pl services/api-gateway clean test` | 0 | 58 | 0 | 0 | 0 | 12.81s |
| **application-service** | `mvn -pl services/application-service clean test` | 0 | 8 | 0 | 0 | 0 | 26.97s |
| **auth-service** | `mvn -pl services/auth-service clean test` | 0 | 9 | 0 | 0 | 0 | 7.28s |
| **job-service** | `mvn -pl services/job-service clean test` | 0 | 2 | 0 | 0 | 0 | 5.35s |
| **candidate-service** | `mvn -pl services/candidate-service clean test` | 0 | 2 | 0 | 0 | 0 | 5.73s |
| **interview-service** | `mvn -pl services/interview-service clean test` | 0 | 3 | 0 | 0 | 0 | 6.47s |
| **offer-service** | `mvn -pl services/offer-service clean test` | 0 | 3 | 0 | 0 | 0 | 6.17s |
| **document-service** | `mvn -pl services/document-service clean test` | 0 | 3 | 0 | 0 | 0 | 6.51s |
| **Backend Total** | — | **0** | **121** | **0** | **0** | **0** | **137.29s** |

### 5.2 Frontend Test Results (Vitest)

- **Execution Command:** `cd frontend && npm test -- --run`
- **Exit Code:** `0`
- **Test Files:** 41 passed / 41 total
- **Tests:** 356 passed / 356 total
- **Failures:** 0
- **Errors:** 0
- **Skipped:** 0
- **Duration:** 36.22s

**Grand Total Automated Tests:** 477 passed (121 backend + 356 frontend), 0 failures, 0 errors, 0 skipped.

---

## 6. Summary Assessment Table

| Verification Scope | Requirement | Status | Summary Justification |
| :--- | :--- | :---: | :--- |
| **1. Internal API Contract** | Standardize endpoint & headers across all 7 producer clients, Audit Service, and Gateway | **PASS** | Canonical contract `POST /api/v1/audit/events` with `X-Internal-Service-Key` and `X-Source-Service` is uniform across all clients. Gateway blocks ingestion with 404 and strips headers at edge. Zero stale references. |
| **2. Retry Recovery** | Verify `AuditOutboxStore.retryFailed` safety, exposure, and duplicate prevention | **PASS** | Strictly an internal Java method. Terminal `DELIVERED` status cannot revert. Duplicate submissions are idempotently handled by Audit Service without error. Failed records remain permanently stored for diagnosis. |
| **3. Real Workflow: Job** | Create Job via `job-service` and verify audit log | **PASS** | HTTP 201. Emitted `JOB_CREATED`. Stored in `audit_db` and queryable via `/api/v1/audit?entity_type=job`. |
| **3. Real Workflow: Candidate** | Create Candidate via `candidate-service` and verify audit log | **PASS** | HTTP 201. Emitted `CANDIDATE_CREATED`. Stored in `audit_db` and queryable via `/api/v1/audit?entity_type=candidate`. |
| **3. Real Workflow: Application** | Create Application via `application-service` transactional outbox | **PASS** | HTTP 201. Outbox entry stored in `application_db.audit_outbox`, relayed to `audit_service`, transitioned to `DELIVERED`, and persisted in `audit_db`. |
| **3. Real Workflow: App Status** | Change status via `application-service` and verify outbox audit log | **PASS** | HTTP 200. Sequential transitions `APPLICATION_SCREENING_SELECT` and `APPLICATION_JD_SHARE` committed to outbox, relayed, and queryable in `audit_db`. |
| **3. Real Workflow: Interview** | Schedule interview via `interview-service` and verify dual audit emission | **PASS** | HTTP 201. Emitted `INTERVIEW_SCHEDULED` from `interview-service` and `APPLICATION_L1_SCHEDULE` from `application-service`. Both persisted and queryable. |
| **3. Real Workflow: Offer** | Create offer via `offer-service` | **NOT VERIFIED** | Not verified due to local PostgreSQL connection pool exhaustion (`max_connections = 100`) when running 5 microservices concurrently. Fabricated payloads were not used. |
| **3. Real Workflow: Document** | Upload document via `document-service` and verify audit log | **PASS** | HTTP 201. Emitted `DOCUMENT_UPLOADED`. File stored on disk, audit event persisted in `audit_db`, and queryable via `/api/v1/audit?entity_type=document`. |
| **4. Database Append-Only** | Verify database role privileges and append-only constraints | **PARTIAL** | Application layer is strictly append-only (no update/delete methods exist). Database layer grants full DML to `audit_user` in local dev to enable Flyway migrations. Production hardening script documented. |
| **5. Automated Tests** | Run and document Maven Surefire and Vitest suites | **PASS** | 121/121 backend tests passed; 356/356 frontend tests passed across 41 files. Total 477 passed, 0 failures, 0 skipped. |

---

## 7. Conclusion

The Audit Service is robust, development-ready, and verified against both static contracts and live runtime workflows. All identified constructor autowiring and scheduling bugs have been resolved, and the test suite passes with zero failures across the entire microservices portal.
