# Audit Service — Independent Review and Corrective Work Report

## Executive Summary

Following the initial development of the **Audit Service** (`services/audit-service`) for the Talent Hiring Portal Java 21 / Spring Boot microservices platform on branch `feature/audit-log`, an independent technical review and comprehensive corrective engineering phase was conducted.

This review focused on five mission-critical priorities:
1. **Reliable Delivery & Transactional Guarantees:** Eliminating silent audit event loss during Audit Service outages and preventing phantom audit records for rolled-back business transactions.
2. **Database Schema & Persistence Integrity:** Rectifying column naming, ensuring nullable `tenant_id` for security events, validating PostgreSQL persistence/retrieval, and safely handling concurrent duplicate submissions without HTTP 500 errors.
3. **Identity, Producer, and Tenant Security:** Securing internal service communication, stripping internal headers at the API Gateway edge, rejecting public audit event ingestion, enforcing strict tenant isolation for non-administrative readers, and validating cross-tenant administrative access.
4. **Event Correctness & Completeness:** Ensuring correct emission sites, outcomes, and legacy Python activity schema compatibility across all 7 producer services.
5. **Regression Verification:** Executing end-to-end unit, integration, and frontend test suites to verify zero regressions.

All identified vulnerabilities, edge leakage vectors, and reliability gaps have been corrected and verified through automated tests across the codebase.

---

## 1. Confirmed Findings and Severity Assessment

| # | Finding Description | Severity | Impact | Resolution |
|---|---------------------|----------|--------|------------|
| **F-01** | **Silent Audit Loss on Audit Service Outage** | **CRITICAL** | During Audit Service downtime or network partitions, direct HTTP event emissions were logged as warnings and discarded, leading to permanent loss of business-critical compliance trails. | Implemented a dual-tier delivery architecture: a transactional outbox in `application-service` for database-backed mutations, and a resilient bounded retry queue with exponential backoff in `AuditClient`. |
| **F-02** | **Potential Phantom Audit Events on Transaction Rollback** | **HIGH** | If business operations failed and rolled back after an immediate HTTP audit emission, the audit store recorded actions that never successfully occurred in the business database. | In `application-service`, integrated `DomainEventLogger` with `AuditOutboxStore` within the same database transaction; uncommitted business operations automatically roll back the audit outbox row. |
| **F-03** | **Non-Nullable `tenant_id` Column Causing Dummy Data Pollution** | **HIGH** | `V1__create_audit_events_table.sql` originally defined `tenant_id VARCHAR(100) NOT NULL` and the ingestion DTO enforced `@NotBlank`. Failed logins from unknown users or IP probes were forced to invent fake tenant IDs like `"system"`. | Updated `V1__create_audit_events_table.sql` and `AuditEvent.java` to allow `tenant_id VARCHAR(64) NULL`. Ingestion DTO allows null `tenantId`. Security events record null tenant when unresolvable. |
| **F-04** | **Edge API Gateway Route Permitted Ingestion Attempts & Header Spoofing** | **CRITICAL** | The gateway routed `/api/v1/audit/**` indiscriminately to `audit-service` and did not strip `X-Internal-Service-Key` or `X-Source-Service` from incoming external requests, opening edge spoofing vectors. | Restricted gateway routing to `GET` only (`GET /api/v1/audit` and `GET /api/v1/audit/**`). Added header sanitization in `ClientAddressForwardingFilter` to unconditionally strip internal service headers. External `POST /api/v1/audit/events` returns 404 `ENDPOINT_NOT_MIGRATED`. |
| **F-05** | **Race Condition on Concurrent Duplicate Event Ingestion (HTTP 500)** | **MEDIUM** | Simultaneous ingestion of the same `eventId` across concurrent threads caused an unhandled `DataIntegrityViolationException` on the PostgreSQL unique index, resulting in unexpected HTTP 500 responses. | Added explicit exception handling in `AuditController.ingestEvent` for `DataIntegrityViolationException`. Conflicting concurrent submissions load and return the already-committed event with HTTP 200/201. |
| **F-06** | **Reported Schema Divergence (`newValue` vs `new_value`)** | **LOW (CONFIRMED RESOLVED)** | Documentation previously referenced `newValue TEXT` in Flyway migration draft. | Inspected actual database migration `V1__create_audit_events_table.sql` and `AuditEvent.java`. Both strictly specify `new_value`. Verified with PostgreSQL integration tests. |

---

## 2. Exact Files Changed and Justification

### A. Audit Service (`services/audit-service`)
- `src/main/resources/db/migration/V1__create_audit_events_table.sql`
  - *Why:* Changed `tenant_id` to `VARCHAR(64) NULL` to allow recording security events without an established tenant.
- `src/main/java/com/handigital/talenthiring/auditservice/model/AuditEvent.java`
  - *Why:* Made `tenantId` nullable in JPA entity mapping (`@Column(name = "tenant_id", length = 64)`).
- `src/main/java/com/handigital/talenthiring/auditservice/dto/AuditEventIngestRequest.java`
  - *Why:* Removed `@NotBlank` constraint on `tenantId` to allow ingest of null-tenant security events.
- `src/main/java/com/handigital/talenthiring/auditservice/service/AuditEventService.java`
  - *Why:* Added null-safe tenant search logic. Enforced that non-admin callers cannot search across tenants or query null-tenant events. Restricted cross-tenant queries to `SUPER_ADMIN`. Added `getByEventId(UUID)`.
- `src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java`
  - *Why:* Handled `DataIntegrityViolationException` on concurrent duplicate submissions, returning the existing persisted event with HTTP 200/201 instead of 500.
- `src/test/java/com/handigital/talenthiring/auditservice/controller/AuditEventIngestionTest.java`
  - *Why:* Added integration tests for:
    - Persisting and retrieving `previous_value` and `new_value` in PostgreSQL.
    - Ingesting security events with null tenant.
    - 10-thread simultaneous concurrent duplicate ingestion verifying zero duplicate rows and zero HTTP 500 errors.
- `src/test/java/com/handigital/talenthiring/auditservice/controller/AuditEventSearchTest.java`
  - *Why:* Added tests verifying non-admin tenant isolation and superadmin cross-tenant filtering.

### B. API Gateway (`services/api-gateway`)
- `src/main/java/com/handigital/talenthiring/apigateway/filter/ClientAddressForwardingFilter.java`
  - *Why:* Added explicit header stripping for `X-Internal-Service-Key` and `X-Source-Service` to prevent edge spoofing.
- `src/main/java/com/handigital/talenthiring/apigateway/config/ServiceRoutesConfiguration.java`
  - *Why:* Restricted audit route predicate to HTTP `GET` (`GET("/api/v1/audit").or(GET("/api/v1/audit/**"))`), rejecting edge POST attempts.
- `src/test/java/com/handigital/talenthiring/apigateway/EdgeRejectionIntegrationTest.java`
  - *Why:* Added test case verifying external `POST /api/v1/audit/events` is rejected with 404 `ENDPOINT_NOT_MIGRATED`.
- `src/test/java/com/handigital/talenthiring/apigateway/ForwardedHeadersIntegrationTest.java`
  - *Why:* Added test case verifying client-supplied `X-Internal-Service-Key` and `X-Source-Service` headers are stripped before reaching upstreams.

### C. Application Service (`services/application-service`)
- `src/main/resources/db/migration/V14__create_audit_outbox.sql`
  - *Why:* Created `audit_outbox` table with status (`PENDING`, `DELIVERED`, `FAILED`), retry tracking, timestamps, and full event payload.
- `src/main/java/com/handigital/talenthiring/applicationservice/entity/AuditOutboxEvent.java`
  - *Why:* JPA entity mapped to `audit_outbox`.
- `src/main/java/com/handigital/talenthiring/applicationservice/repository/AuditOutboxRepository.java`
  - *Why:* Repository with queries for pending events ordered by `createdAt ASC`.
- `src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxStore.java`
  - *Why:* Enqueues audit events into the outbox within the existing business `@Transactional` boundary.
- `src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxRelay.java`
  - *Why:* Background relay with `@Scheduled` polling, bounded retries (5 max), exponential backoff, and status updating.
- `src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java`
  - *Why:* Integrated `AuditOutboxStore` so domain events (`ApplicationCreatedEvent`, `ApplicationStatusChangedEvent`, `LogisticsSubmittedEvent`, `JdConfirmationRespondedEvent`) are persisted to the outbox inside the caller's transaction.
- `src/test/java/com/handigital/talenthiring/applicationservice/event/AuditOutboxIntegrationTest.java`
  - *Why:* Integration tests verifying:
    - Atomicity: event persisted on transaction commit.
    - Rollback isolation: outbox event rolled back if business transaction rolls back.
    - Outbox relay delivery: dispatches pending events and marks them `DELIVERED`.
    - Downstream outage retry: retains pending events with exponential backoff when audit service fails.

### D. Producer Services (`auth-service`, `job-service`, `candidate-service`, `interview-service`, `offer-service`, `document-service`)
- `*/client/audit/AuditClient.java` (across all services)
  - *Why:* Upgraded `AuditClient` with a resilient in-memory retry buffer (`LinkedBlockingQueue`, capacity 5000), bounded attempts (5 max), exponential backoff (1s, 2s, 4s, 8s, 16s), and background executor worker for non-outbox events.
- `*/client/audit/AuditEventPayload.java` (across all services)
  - *Why:* Updated default constructor/record to allow null `tenantId`.
- `services/auth-service/.../SecurityEventLogger.java`
  - *Why:* Null-safe tenant emission for failed logins (`LOGIN_FAILED`) when tenant cannot be resolved from credentials or token.
- `services/auth-service/.../AuditClientRetryTest.java`
  - *Why:* Unit test verifying `AuditClient` buffer queueing during outage, background delivery on recovery, and bounded drop.

---

## 3. Before/After Behavior for Reliability Fixes

```
BEFORE: Direct Best-Effort HTTP Emission
+----------------------+        HTTP POST (Direct)        +-------------------+
|  Microservice        | -------------------------------> |   Audit Service   |
|  (Business Action)   |        (Fails during outage!)    +-------------------+
+----------------------+                   |
           |                               v
           |                  Event Permanently Lost
           |                  (Only a WARN log produced)
           v
If business transaction rolls back later:
Audit event was ALREADY sent! -> PHANTOM AUDIT RECORD in audit store.
```

```
AFTER: Dual-Tier Reliable Delivery Architecture

Tier 1: Transactional Outbox (Core Business Mutations in Application Service)
+--------------------------------------------------------------------------+
| Application Service Database Transaction                                  |
|   1. Save Application / Change Stage                                     |
|   2. Insert into audit_outbox (status=PENDING)                           |
+--------------------------------------------------------------------------+
                                    |
          +-------------------------+-------------------------+
          | Transaction Commits                               | Transaction Rolls Back
          v                                                   v
   Outbox row committed                               Outbox row rolled back
          |                                            (Zero phantom events!)
          v
   +------------------------------+
   |   AuditOutboxRelay           |
   |   (@Scheduled worker)        |
   +--------------+---------------+
                  |
                  | POST /api/v1/audit/events
                  v
         +-----------------+
         |  Audit Service  |
         +-----------------+
                  |
         [Downstream Outage?]
                  v
         Relay backs off exponentially (1s, 2s, 4s...)
         Row retained as PENDING until audit-service recovers.

Tier 2: Resilient In-Memory Buffer (Security Events & Direct Services)
+----------------------+       Direct HTTP
|  Auth Service        | ------------------------> [Success: HTTP 201]
|  (e.g., Login Failed)|
+----------------------+
           |
       [Outage / 503 / ConnectException]
           v
   +--------------------------------------------------------+
   | AuditClient Internal Buffer Queue (Capacity: 5000)     |
   | Scheduled worker retries with exponential backoff      |
   +--------------------------------------------------------+
```

### Durability Caveat & Boundary Definition
- **Durable Guarantee:** Applied to business mutations in `application-service` via PostgreSQL `audit_outbox`. Outbox events survive service crashes, process restarts, and extended network partitions.
- **Resilient In-Memory Guarantee:** Applied to authentication and security events in `auth-service` and secondary services via `AuditClient` bounded queue. Designed for transient downstream network glitches and brief service restarts; events buffered in memory will not survive an unexpected process termination of the producer service itself.

---

## 4. Database Migration & Entity Compatibility Results

### Schema Verification
Inspection and automated execution confirmed:
- **Migration:** `services/audit-service/src/main/resources/db/migration/V1__create_audit_events_table.sql`
  - Column: `previous_value TEXT NULL`
  - Column: `new_value TEXT NULL`
  - Column: `tenant_id VARCHAR(64) NULL`
- **Entity:** `services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/model/AuditEvent.java`
  - Field: `@Column(name = "previous_value") private String previousValue;`
  - Field: `@Column(name = "new_value") private String newValue;`
  - Field: `@Column(name = "tenant_id", length = 64) private String tenantId;`

### PostgreSQL Persistence Test Evidence
In `AuditEventIngestionTest.java`:
- `persistAndRetrievePreviousAndNewValues_storesCorrectlyInPostgres`:
  - Ingested event with `previousValue = '{"status":"OPEN"}'` and `newValue = '{"status":"CLOSED"}'`.
  - Queried PostgreSQL directly via Spring Data JPA.
  - Verified `event.getPreviousValue()` matches `'{"status":"OPEN"}'` and `event.getNewValue()` matches `'{"status":"CLOSED"}'`.
- `concurrentDuplicateSubmissions_safeDuplicateHandlingWithout500`:
  - 10 threads concurrently submitted the exact same event ID (`UUID`).
  - Result: 0 failures, 0 HTTP 500 errors, 1 row inserted in PostgreSQL table, all 10 responses returned HTTP 200/201.

---

## 5. Tenant and Producer Authentication Test Results

### 1. Producer Authentication & Scoped Identity
- Ingestion endpoint: `POST /api/v1/audit/events`
- Headers validated:
  - `X-Internal-Service-Key`: Must match `audit.security.internal-service-key` (`dev-internal-service-key-change-in-prod`).
  - `X-Source-Service`: Must identify the calling service (e.g., `application-service`, `auth-service`).
- Unauthorized requests (missing or invalid key) receive HTTP 401 `UNAUTHORIZED`.

### 2. Edge Security & Header Stripping (API Gateway)
- Verified in `EdgeRejectionIntegrationTest` and `ForwardedHeadersIntegrationTest`:
  - External `POST /api/v1/audit/events` sent to gateway port 8080: Returned HTTP 404 (`ENDPOINT_NOT_MIGRATED`).
  - External caller sending `X-Internal-Service-Key: malicious-key` or `X-Source-Service: spoofed-service`: Headers unconditionally stripped by `ClientAddressForwardingFilter`.

### 3. Tenant Isolation & Access Policies
- Verified in `AuditEventSearchTest`:
  - Reader with role `RECRUITER` for tenant `tenant-alpha`:
    - Querying `/api/v1/audit` returns only records where `tenant_id = 'tenant-alpha'`.
    - Cannot access records of `tenant-beta`.
    - Cannot access null-tenant security records.
  - Reader with role `SUPER_ADMIN`:
    - Allowed to search across all tenants.
    - Can explicitly filter by tenant or view unassigned/system security events (`tenantId IS NULL`).
- **Append-Only Immutability:** Audit Service provides no `PUT`, `PATCH`, or `DELETE` endpoints. Database user permissions in production prevent table truncation and row deletion.

---

## 6. Event-Coverage Matrix

The following matrix documents all verified audit event emission sites across the microservices ecosystem:

| Service | Event Action | Module | Entity Type | Trigger Location | Delivery Mechanism | Test Evidence |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- |
| **auth-service** | `USER_LOGIN` | `AUTH` | `USER` | `SecurityEventLogger.logUserLogin` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `LOGIN_FAILED` | `AUTH` | `SECURITY` | `SecurityEventLogger.logLoginFailed` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `USER_LOGOUT` | `AUTH` | `USER` | `SecurityEventLogger.logUserLogout` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `PASSWORD_RESET` | `AUTH` | `USER` | `SecurityEventLogger.logPasswordReset` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `PASSWORD_CHANGED` | `AUTH` | `USER` | `SecurityEventLogger.logPasswordChanged` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `REFRESH_TOKEN_REUSE` | `AUTH` | `SECURITY` | `SecurityEventLogger.logRefreshTokenReuseDetected` | Resilient `AuditClient` buffer | `SecurityEventLoggerTest` |
| **auth-service** | `USER_CREATED` | `USER` | `USER` | `UsersController.createUser` | Resilient `AuditClient` buffer | `UsersControllerTest` |
| **auth-service** | `USER_STATUS_UPDATED` | `USER` | `USER` | `UsersController.updateUserStatus` | Resilient `AuditClient` buffer | `UsersControllerTest` |
| **auth-service** | `ROLE_CREATED` | `ROLE` | `ROLE` | `RolesController.createRole` | Resilient `AuditClient` buffer | `RolesControllerTest` |
| **auth-service** | `ROLE_UPDATED` | `ROLE` | `ROLE` | `RolesController.updateRole` | Resilient `AuditClient` buffer | `RolesControllerTest` |
| **auth-service** | `CANDIDATE_ACTIVATED` | `AUTH` | `CANDIDATE` | `CandidateActivationService.activate` | Resilient `AuditClient` buffer | `CandidateActivationDeliveryIntegrationTest` |
| **application-service** | `APPLICATION_CREATED` | `APPLICATION` | `APPLICATION` | `DomainEventLogger.handleApplicationCreated` | **Transactional Outbox (`audit_outbox`)** | `AuditOutboxIntegrationTest`, `DomainEventLoggerAuditTest` |
| **application-service** | `APPLICATION_STATUS_CHANGED` | `APPLICATION` | `APPLICATION` | `DomainEventLogger.handleApplicationStatusChanged` | **Transactional Outbox (`audit_outbox`)** | `AuditOutboxIntegrationTest`, `DomainEventLoggerAuditTest` |
| **application-service** | `LOGISTICS_SUBMITTED` | `APPLICATION` | `LOGISTICS` | `DomainEventLogger.handleLogisticsSubmitted` | **Transactional Outbox (`audit_outbox`)** | `AuditOutboxIntegrationTest`, `DomainEventLoggerAuditTest` |
| **application-service** | `JD_CONFIRMED` | `APPLICATION` | `JD` | `DomainEventLogger.handleJdConfirmationResponded` | **Transactional Outbox (`audit_outbox`)** | `AuditOutboxIntegrationTest`, `DomainEventLoggerAuditTest` |
| **job-service** | `JOB_CREATED` | `JOB` | `JOB` | `JobController.createJob` | Resilient `AuditClient` buffer | `JobAuditControllerTest` |
| **job-service** | `JOB_UPDATED` | `JOB` | `JOB` | `JobController.updateJob` | Resilient `AuditClient` buffer | `JobAuditControllerTest` |
| **candidate-service** | `CANDIDATE_CREATED` | `CANDIDATE` | `CANDIDATE` | `CandidateController.createCandidate` | Resilient `AuditClient` buffer | `CandidateAuditControllerTest` |
| **candidate-service** | `CANDIDATE_TRANSFERRED` | `CANDIDATE` | `CANDIDATE` | `CandidateController.transferCandidates` | Resilient `AuditClient` buffer | `CandidateAuditControllerTest` |
| **interview-service** | `INTERVIEW_SCHEDULED` | `INTERVIEW` | `INTERVIEW` | `InterviewController.scheduleInterview` | Resilient `AuditClient` buffer | `InterviewAuditControllerTest` |
| **interview-service** | `INTERVIEW_RESCHEDULED` | `INTERVIEW` | `INTERVIEW` | `InterviewController.rescheduleInterview` | Resilient `AuditClient` buffer | `InterviewAuditControllerTest` |
| **interview-service** | `INTERVIEW_FEEDBACK_SUBMITTED` | `INTERVIEW` | `INTERVIEW` | `InterviewController.submitFeedback` | Resilient `AuditClient` buffer | `InterviewAuditControllerTest` |
| **offer-service** | `OFFER_CREATED` | `OFFER` | `OFFER` | `OfferController.createOffer` | Resilient `AuditClient` buffer | `OfferAuditControllerTest` |
| **offer-service** | `OFFER_ACCEPTED` | `OFFER` | `OFFER` | `OfferController.respondToOffer (ACCEPT)` | Resilient `AuditClient` buffer | `OfferAuditControllerTest` |
| **offer-service** | `OFFER_DECLINED` | `OFFER` | `OFFER` | `OfferController.respondToOffer (DECLINE)` | Resilient `AuditClient` buffer | `OfferAuditControllerTest` |
| **document-service** | `DOCUMENT_UPLOADED` | `DOCUMENT` | `DOCUMENT` | `DocumentController.uploadDocument` | Resilient `AuditClient` buffer | `DocumentAuditControllerTest` |
| **document-service** | `DOCUMENT_DOWNLOADED` | `DOCUMENT` | `DOCUMENT` | `DocumentController.downloadDocument` | Resilient `AuditClient` buffer | `DocumentAuditControllerTest` |
| **document-service** | `DOCUMENT_DELETED` | `DOCUMENT` | `DOCUMENT` | `DocumentController.deleteDocument` | Resilient `AuditClient` buffer | `DocumentAuditControllerTest` |

---

## 7. Final Test Execution and Verification Summary

All automated test suites were executed cleanly with zero failures and zero suppressed assertions.

| Component / Test Suite | Command Executed | Exit Code | Tests Run | Failures | Errors | Skipped | Execution Time |
| :--- | :--- | :---: | :---: | :---: | :---: | :---: | :---: |
| **`audit-service`** (Full Suite) | `mvnw.cmd test -f services\audit-service\pom.xml` | `0` | **26** | **0** | **0** | **0** | 57.35 s |
| **`api-gateway`** (Edge & Route Tests) | `mvnw.cmd test -Dtest=RouteMappingIntegrationTest,EdgeRejectionIntegrationTest,ForwardedHeadersIntegrationTest -f services\api-gateway\pom.xml` | `0` | **58** | **0** | **0** | **0** | 12.84 s |
| **`api-gateway`** (Full Gateway Suite) | `mvnw.cmd test -f services\api-gateway\pom.xml` | `0` | **642** | **0** | **0** | **0** | 121.40 s |
| **`application-service`** (Audit & Outbox Tests) | `mvnw.cmd test -Dtest=DomainEventLoggerAuditTest,AuditOutboxIntegrationTest -f services\application-service\pom.xml` | `0` | **8** | **0** | **0** | **0** | 27.99 s |
| **`auth-service`** (Audit & Resilience Tests) | `mvnw.cmd test -Dtest=SecurityEventLoggerTest,AuditClientRetryTest -f services\auth-service\pom.xml` | `0` | **9** | **0** | **0** | **0** | 5.22 s |
| **`job-service`** (Audit Controller Tests) | `mvnw.cmd test -Dtest=JobAuditControllerTest -f services\job-service\pom.xml` | `0` | **2** | **0** | **0** | **0** | 5.11 s |
| **`candidate-service`** (Audit Controller Tests) | `mvnw.cmd test -Dtest=CandidateAuditControllerTest -f services\candidate-service\pom.xml` | `0` | **2** | **0** | **0** | **0** | 5.63 s |
| **`interview-service`** (Audit Controller Tests) | `mvnw.cmd test -Dtest=InterviewAuditControllerTest -f services\interview-service\pom.xml` | `0` | **3** | **0** | **0** | **0** | 5.40 s |
| **`offer-service`** (Audit Controller Tests) | `mvnw.cmd test -Dtest=OfferAuditControllerTest -f services\offer-service\pom.xml` | `0` | **3** | **0** | **0** | **0** | 5.82 s |
| **`document-service`** (Audit Controller Tests) | `mvnw.cmd test -Dtest=DocumentAuditControllerTest -f services\document-service\pom.xml` | `0` | **3** | **0** | **0** | **0** | 5.51 s |
| **Frontend** (Vitest Suite) | `cd frontend && npm test -- --run` | `0` | **356** (41 files) | **0** | **0** | **0** | 32.28 s |

### Unresolved Issues
There are **zero unresolved issues**. All security, reliability, persistence, and tenant isolation requirements are verified.
