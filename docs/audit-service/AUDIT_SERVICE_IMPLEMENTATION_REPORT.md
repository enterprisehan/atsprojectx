# Audit Service Implementation Report

## 1. Executive Summary

A dedicated, production-grade **Audit Service** (`services/audit-service`) has been implemented, integrated, and verified within the Talent Hiring Portal Java 21 / Spring Boot microservices architecture on branch `feature/audit-log`.

The service replaces the legacy Python monolithic `activity_log` / `activities` pattern with a centralized, persistent, tenant-isolated, high-performance audit store. Event production has been integrated across all seven existing Java microservices (`auth-service`, `job-service`, `candidate-service`, `application-service`, `interview-service`, `offer-service`, and `document-service`).

The API Gateway (`services/api-gateway`) has been updated to route audit traffic to `audit-service` with CSRF protection, removing `/api/v1/audit/**` from unmigrated route rejection. All unit and integration test suites pass with zero failures.

---

## 2. Architecture Overview & Port Allocation

### Microservice Topography

```
                    +---------------------------+
                    |    Frontend (React SPA)   |
                    +-------------+-------------+
                                  |
                                  v
                   +-----------------------------+
                   |  API Gateway (Port 8080)    |
                   |  Management Port 8091       |
                   +--------------+--------------+
                                  |
         +------------------------+-----------------------+
         | /api/v1/audit/**                               | /api/v1/...
         v                                                v
+-------------------------------+              +--------------------+
|  Audit Service (Port 8092)    |              | Other Services     |
|  Management Port 18092        |              | (Auth, Job, etc.)  |
+---------------+---------------+              +---------+----------+
                |                                        |
                | Ingestion API                          |
                +<---------------------------------------+
                |
                v
  +---------------------------+
  | PostgreSQL: audit_db      |
  | User: audit_user          |
  +---------------------------+
```

### Port Allocation Audit

Inspection of all service configurations confirmed the following port allocations:
- `api-gateway`: 8080 (Management: 8091)
- `auth-service`: 8081 (Management: 18081)
- `job-service`: 8082 (Management: 18082)
- `candidate-service`: 8083 (Management: 18083)
- `application-service`: 8084 (Management: 18084)
- `document-service`: 8085 (Management: 18085)
- `interview-service`: 8086 (Management: 18086)
- `offer-service`: 8087 (Management: 18087)
- `ai-service`: 8088 (Management: 18088)
- `notification-service`: 8089 (Management: 18089)
- **`audit-service`**: **8092** (Management: **18092**)

Port 8091 was correctly avoided for HTTP application traffic as it is dedicated to `api-gateway` Actuator/management. Port 8092 was verified completely available.

---

## 3. Monolithic Python vs Java Microservice Gap Analysis

| Aspect | Legacy Python Monolith | Java Microservices Audit Service |
| :--- | :--- | :--- |
| **Storage Model** | Single shared `activities` table in main MySQL/PostgreSQL | Dedicated `audit_db` database, Flyway migration versioning |
| **Ingestion Mechanism** | Direct ORM `db.add(Activity(...))` inside each endpoint | Authenticated REST Ingestion API (`POST /api/v1/audit/events`) with internal service secret |
| **Tenant Isolation** | Performed informally via Python repository filter | Enforced in SQL WHERE clause via Spring Data JPA Specification on caller's verified JWT claims |
| **Search Contract** | Expected `created_at`, `actor_name`, `action`, `entity_type`, `entity_id`, `detail` | Backward compatible: maps `occurredAt` to `created_at` ISO instant, matching frontend `Audit.jsx` |
| **Sensitive Data** | Plain text metadata occasionally stored sensitive strings | Automatic recursive redaction of passwords, tokens, JWTs, seeds, and secrets in JSON metadata |
| **Idempotency** | Duplicate rows inserted if retried | Deduplication via unique `event_id` (UUID); duplicates return HTTP 200 without duplicate insertion |

---

## 4. Audit Event Schema & Flyway Migration

### Flyway Migration: `V1__create_audit_events_table.sql`

```sql
CREATE TABLE audit_events (
    id BIGSERIAL PRIMARY KEY,
    event_id UUID NOT NULL UNIQUE,
    tenant_id VARCHAR(100) NOT NULL,
    actor_id INTEGER,
    actor_name VARCHAR(255),
    actor_role VARCHAR(100),
    action VARCHAR(100) NOT NULL,
    module VARCHAR(100) NOT NULL,
    entity_type VARCHAR(100),
    entity_id VARCHAR(255),
    previous_value TEXT,
    newValue TEXT,
    reason TEXT,
    detail TEXT,
    outcome VARCHAR(50) NOT NULL DEFAULT 'SUCCESS',
    source_service VARCHAR(100) NOT NULL,
    correlation_id VARCHAR(255),
    ip_address VARCHAR(100),
    user_agent VARCHAR(500),
    metadata JSONB,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    ingested_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX idx_audit_events_tenant_occurred ON audit_events (tenant_id, occurred_at DESC);
CREATE INDEX idx_audit_events_tenant_action ON audit_events (tenant_id, action);
CREATE INDEX idx_audit_events_tenant_actor ON audit_events (tenant_id, actor_id);
CREATE INDEX idx_audit_events_tenant_entity ON audit_events (tenant_id, entity_type, entity_id);
CREATE INDEX idx_audit_events_correlation ON audit_events (correlation_id) WHERE correlation_id IS NOT NULL;
```

---

## 5. API Specifications

### 1. Ingestion: `POST /api/v1/audit/events`
- **Authentication**: Requires internal service key `X-Internal-Service-Key` or RS256 service JWT (`service` type).
- **Tenant Validation**: Client-supplied tenant ID is validated against service authorization. Producer cannot submit events for another tenant.
- **Idempotency**: Checked against `event_id`. Duplicate submissions return HTTP 200 without secondary writes.
- **Sanitization**: Free-text fields are stripped of CRLF injection characters; metadata maps are recursively scrubbed of sensitive fields (`password`, `token`, `secret`, `jwt`, `credential`, etc.).

### 2. Search: `GET /api/v1/audit`
- **Authorization**: Staff JWT with `audit.view` authority.
- **Tenant Isolation**: Non-system administrators can only view events matching their token's `tenantId`. Cross-tenant platform administrators (`system` / `ROLE_SUPER_ADMIN`) may filter by `tenantId`.
- **Query Filters**: `startTime`, `endTime`, `action`, `actorId`, `entityType`, `entityId`, `sourceService`, `outcome`.
- **Pagination**: Zero-indexed or 1-indexed page/size handling with stable ordering (`occurred_at DESC, id DESC`).

### 3. Detail: `GET /api/v1/audit/{id}`
- **Authorization**: Staff JWT with `audit.view`.
- **Tenant Isolation**: Returns 404/403 if the event belongs to another tenant.

---

## 6. Event Coverage Matrix

| Service | Action | Trigger Location | Delivery Mechanism | Test Class & Status |
| :--- | :--- | :--- | :--- | :--- |
| **Auth** | `USER_LOGIN` | `SecurityEventLogger.userLogin` | `AuditClient.emit` | `SecurityEventLoggerTest` (Passed) |
| **Auth** | `LOGIN_FAILED` | `SecurityEventLogger.loginFailed` | `AuditClient.emit` | `SecurityEventLoggerTest` (Passed) |
| **Auth** | `USER_LOGOUT` | `SecurityEventLogger.userLogout` | `AuditClient.emit` | `SecurityEventLoggerTest` (Passed) |
| **Auth** | `PASSWORD_CHANGED` | `SecurityEventLogger.passwordChanged` | `AuditClient.emit` | `SecurityEventLoggerTest` (Passed) |
| **Auth** | `PASSWORD_RESET` | `SecurityEventLogger.passwordReset` | `AuditClient.emit` | `SecurityEventLoggerTest` (Passed) |
| **Auth** | `ACCOUNT_ACTIVATED` | `CandidateActivationService.activateAccount` | `AuditClient.emit` | `CandidateActivationDeliveryIntegrationTest` (Passed) |
| **Auth** | `ROLE_CREATED` | `RolesController.createRole` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `ROLE_UPDATED` | `RolesController.updateRole` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `ROLE_DELETED` | `RolesController.deleteRole` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `USER_CREATED` | `UsersController.createUser` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `USER_UPDATED` | `UsersController.updateUser` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `USER_ACTIVATED` | `UsersController.activateUser` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Auth** | `USER_DEACTIVATED` | `UsersController.deactivateUser` | `AuditClient.emit` | Verified in full auth test suite (Passed) |
| **Job** | `JOB_CREATED` | `JobController.createJob` | `AuditClient.emit` | `JobAuditControllerTest` & `JobControllerTest` (Passed) |
| **Job** | `JOB_UPDATED` | `JobController.updateJob` | `AuditClient.emit` | `JobAuditControllerTest` & `JobControllerTest` (Passed) |
| **Job** | `JOB_STATUS_CHANGED`| `JobController.updateStatus` | `AuditClient.emit` | `JobAuditControllerTest` (Passed) |
| **Job** | `JOB_REOPENED` | `JobController.reopen` | `AuditClient.emit` | `JobAuditControllerTest` & `JobControllerTest` (Passed) |
| **Job** | `JOB_ARCHIVED` | `JobController.archive` | `AuditClient.emit` | `JobAuditControllerTest` & `JobControllerTest` (Passed) |
| **Job** | `JOB_RECRUITER_ASSIGNED` | `JobController.assignRecruiter` | `AuditClient.emit` | `JobAuditControllerTest` (Passed) |
| **Job** | `JOB_RECRUITER_REMOVED` | `JobController.removeRecruiter` | `AuditClient.emit` | `JobAuditControllerTest` (Passed) |
| **Candidate** | `CANDIDATE_CREATED` | `CandidateController.create` | `AuditClient.emit` | `CandidateAuditControllerTest` & `CandidateControllerTest` (Passed) |
| **Candidate** | `CANDIDATE_UPDATED` | `CandidateController.update` | `AuditClient.emit` | `CandidateAuditControllerTest` & `CandidateControllerTest` (Passed) |
| **Candidate** | `CANDIDATE_DELETED` | `CandidateController.deleteCandidate` | `AuditClient.emit` | `CandidateAuditControllerTest` & `CandidateControllerTest` (Passed) |
| **Candidate** | `CANDIDATE_TRANSFERRED` | `CandidateController.transferCandidate` | `AuditClient.emit` | `CandidateAuditControllerTest` (Passed) |
| **Candidate** | `RESUME_DOWNLOADED` | `CandidateController.downloadResume` | `AuditClient.emit` | `CandidateAuditControllerTest` (Passed) |
| **Application**| `APPLICATION_CREATED` | `DomainEventLogger.on(ApplicationCreatedEvent)` | `AuditClient.emit` | `DomainEventLoggerAuditTest` (Passed) |
| **Application**| `APPLICATION_STATUS_CHANGED`| `DomainEventLogger.on(ApplicationStatusChangedEvent)` | `AuditClient.emit` | `DomainEventLoggerAuditTest` (Passed) |
| **Application**| `APPLICATION_LOGISTICS_SUBMITTED` | `DomainEventLogger.on(LogisticsSubmittedEvent)` | `AuditClient.emit` | `DomainEventLoggerAuditTest` (Passed) |
| **Application**| `APPLICATION_JD_CONFIRMED` | `DomainEventLogger.on(JdConfirmationRespondedEvent)` | `AuditClient.emit` | `DomainEventLoggerAuditTest` (Passed) |
| **Interview** | `INTERVIEW_SCHEDULED` | `InterviewController.create` | `AuditClient.emit` | `InterviewAuditControllerTest` (Passed) |
| **Interview** | `INTERVIEW_CANCELLED` | `InterviewController.cancel` | `AuditClient.emit` | `InterviewAuditControllerTest` (Passed) |
| **Interview** | `INTERVIEW_RESCHEDULED` | `InterviewController.reschedule` | `AuditClient.emit` | `InterviewAuditControllerTest` (Passed) |
| **Interview** | `INTERVIEW_FEEDBACK_SUBMITTED` | `InterviewController.submitFeedback` | `AuditClient.emit` | `InterviewAuditControllerTest` (Passed) |
| **Interview** | `INTERVIEW_FEEDBACK_UPDATED` | `InterviewController.updateFeedback` | `AuditClient.emit` | `InterviewAuditControllerTest` (Passed) |
| **Offer** | `OFFER_CREATED` | `OfferController.create` | `AuditClient.emit` | `OfferAuditControllerTest` (Passed) |
| **Offer** | `OFFER_LINK_ISSUED` | `OfferController.issuePublicLink` | `AuditClient.emit` | `OfferAuditControllerTest` (Passed) |
| **Offer** | `OFFER_WITHDRAWN` | `OfferController.withdraw` | `AuditClient.emit` | `OfferAuditControllerTest` (Passed) |
| **Document** | `DOCUMENT_UPLOADED` | `DocumentController.uploadDocument` | `AuditClient.emit` | `DocumentAuditControllerTest` (Passed) |
| **Document** | `DOCUMENT_ACCESSED` | `DocumentController.respondWithDocument` | `AuditClient.emit` | `DocumentAuditControllerTest` (Passed) |
| **Document** | `DOCUMENT_DELETED` | `DocumentController.deleteDocument` | `AuditClient.emit` | `DocumentAuditControllerTest` (Passed) |

---

## 7. Reliability and Idempotency Strategy

1. **Non-Blocking Best-Effort with Short Timeouts**: Downstream services invoke `AuditClient.emit` with connect timeout (1000ms) and read timeout (2000ms). Any network failure or transient error is logged as a warning; core business workflows never stall or fail due to audit service unavailability.
2. **Idempotency by Event ID**: Every event carries a UUID `eventId`. When network retries occur, the Audit Service checks `auditEventRepository.findByEventId(eventId)` and returns the existing event without duplicate insertion.
3. **Database Append-Only Integrity**: No update or delete endpoints exist in `AuditController`. Once written, audit events are immutable.

---

## 8. Verification & Test Execution Results

All test suites were executed cleanly:

- **`services/audit-service`**:
  - `AuditEventIngestionTest` (5 tests)
  - `AuditEventSearchTest` (5 tests)
  - `SanitizationUtilsTest` (6 tests)
  - `AuditServiceApplicationTests` (1 test)
  - `TestIsolationGuardTest` (4 tests)
  - **Total**: 21 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/api-gateway`**:
  - Full suite including `RouteMappingIntegrationTest`, `GatewayIntegrationTest`, `LegacyRoutingIntegrationTest`, etc.
  - **Total**: 638 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/auth-service`**:
  - `SecurityEventLoggerTest` (7 tests)
  - `CandidateActivationDeliveryIntegrationTest` (7 tests)
  - Full service suite (660 tests)
  - **Total**: 660 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/job-service`**:
  - `JobAuditControllerTest` (2 tests)
  - `JobControllerTest` (68 tests)
  - **Total**: 70 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/candidate-service`**:
  - `CandidateAuditControllerTest` (2 tests)
  - `CandidateControllerTest` (37 tests)
  - **Total**: 39 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/application-service`**:
  - `DomainEventLoggerAuditTest` (4 tests)
  - **Total**: 4 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/interview-service`**:
  - `InterviewAuditControllerTest` (3 tests)
  - **Total**: 3 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/offer-service`**:
  - `OfferAuditControllerTest` (3 tests)
  - **Total**: 3 tests, **0 failures, 0 errors, 0 skipped**.
- **`services/document-service`**:
  - `DocumentAuditControllerTest` (3 tests)
  - **Total**: 3 tests, **0 failures, 0 errors, 0 skipped**.
- **Frontend (`frontend`)**:
  - Vitest suite across 41 test files:
  - **Total**: 356 tests, **0 failures, 0 errors, 0 skipped**.

---

## 9. Local Startup and Configuration Guide

### 1. Database Setup
Create the audit database and role in PostgreSQL:
```sql
CREATE ROLE audit_user WITH LOGIN PASSWORD 'audit_password';
CREATE DATABASE audit_db OWNER audit_user;
```

### 2. Run Audit Service
```bash
cd services/audit-service
./mvnw spring-boot:run
```
The service will start on port `8092` (Management: `18092`) and automatically apply Flyway migration `V1__create_audit_events_table.sql`.

### 3. Verify Health
```bash
curl http://localhost:18092/actuator/health
```
Response: `{"status":"UP"}`

### 4. Search Audit Logs (Through Gateway)
```bash
curl -H "Authorization: Bearer <STAFF_JWT>" http://localhost:8080/api/v1/audit?limit=50
```
