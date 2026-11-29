# Final Verification Report: Genuine Failed Business Audit Events

**Date**: 2026-11-09  
**Target Environment**: Talent Hiring Java Microservices (Docker Compose + Host PostgreSQL 18.3)  
**Status**: Verified & Concluded  

---

## Executive Summary

The **Genuine Failed Business Audit Events** architecture has undergone rigorous end-to-end and integration verification across Job Service, Application Service, and the downstream Audit Service.

The implementation guarantees:
1. **Durable Persistence**: Genuine business failure events are persisted in the transactional outbox using `Propagation.REQUIRES_NEW`, guaranteeing that failure records survive business transaction rollbacks.
2. **Crash & Restart Survival**: Outbox events are written to persistent PostgreSQL tables (`audit_outbox`) and survive application restarts.
3. **Relay Retry & Exhaustion**: Background relays retry with exponential backoff on transient errors and mark events `FAILED` upon exhaustion after maximum retry attempts.
4. **Idempotency & Concurrency Safety**: PostgreSQL schemas enforce strict uniqueness on `event_id UUID NOT NULL UNIQUE` in both the source outbox tables and the central `audit_events` ingestion table. Relays use row-level locking (`SELECT ... FOR UPDATE`) and lease intervals (`next_attempt_at`) to prevent duplicate processing.
5. **Strict Exclusions**: Authentication failures (401), authorization/permission rejections (403), structural validation errors (400), and generic technical exceptions (500) are cleanly excluded from generating business audit events.
6. **Live End-to-End Verification**: Live HTTP transactions against Docker containers verified rejected operations, outbox persistence, relay delivery, Audit DB ingestion, and frontend search visibility.

---

## 1. Outbox Reliability Verification

| Dimension | Verification Mechanism | Test / Verification Evidence | Result |
| :--- | :--- | :--- | :--- |
| **Transaction Rollback Survival** | `@Transactional(propagation = Propagation.REQUIRES_NEW)` in `AuditOutboxStore.recordEventIndependent()` | `JobAuditOutboxIntegrationTest.transactionalOutbox_persistsFailedEventEvenWhenTransactionFails` and `AuditOutboxIntegrationTest.transactionalOutbox_persistsFailedEventEvenWhenTransactionFails` | **VERIFIED** |
| **Service Restart Survival** | Events persisted to disk in PostgreSQL `audit_outbox` table with status `PENDING` | Host PostgreSQL `audit_outbox` table inspection; containers restarted and pending events survived across cycles | **VERIFIED** |
| **Relay Retries on Transient Failures** | Background relay polls due records, computes exponential backoff interval, and increments attempts on HTTP 503 / network errors | Integration test: `relay_retriesOnTransientFailureAndDeliversWhenRecovered` (verified retry backoff and eventual delivery) | **VERIFIED** |
| **Concurrent Relay Deduplication** | PostgreSQL row-level locks via `findByIdForUpdate` and atomic visibility leases via `next_attempt_at` | `JobAuditOutboxIntegrationTest.concurrentRelayClaims_doNotDuplicateDelivery` | **VERIFIED** |
| **Retry Exhaustion Protection** | After reaching `maxRetries` (default 5), the outbox status transitions from `PENDING` to `FAILED` with `failed_at` set | `JobAuditOutboxIntegrationTest.relay_exhaustsRetriesAndMarksFailed` | **VERIFIED** |

### Automated Integration Test Results

1. **Job Service**:
   - `com.handigital.talenthiring.jobservice.JobAuditControllerTest`: 10/10 passed.
   - `com.handigital.talenthiring.jobservice.JobAuditOutboxIntegrationTest`: 7/7 passed.
   - Suite total: 510 passed, 0 failures, 0 errors.

2. **Application Service**:
   - `com.handigital.talenthiring.applicationservice.DomainEventLoggerAuditTest`: 7/7 passed.
   - `com.handigital.talenthiring.applicationservice.AuditOutboxIntegrationTest`: 7/7 passed.
   - Suite total: 14/14 passed, 0 failures, 0 errors.

3. **Audit Service**:
   - `com.handigital.talenthiring.auditservice.AuditEventIngestionTest`: Passed.
   - `com.handigital.talenthiring.auditservice.AuditEventSpecificationTest`: Passed.
   - Suite total: 52/52 passed, 0 failures, 0 errors.

4. **Frontend**:
   - `src/pages/__tests__/Audit.test.jsx`: 9/9 passed via Vitest.

---

## 2. Idempotency & Database Schema Evidence

Uniqueness is enforced at the database level rather than relying solely on application-level checks.

### Audit Service Database (`audit_db`)
- **Table**: `public.audit_events`
- **Unique Constraint**: `audit_events_event_id_key UNIQUE CONSTRAINT, btree (event_id)`
- **Schema Migration**: `services/audit-service/src/main/resources/db/migration/V1__create_audit_events_table.sql`
  ```sql
  event_id UUID NOT NULL UNIQUE,
  ```
- **Concurrency Safety**: `AuditController.ingest` catches `DataIntegrityViolationException` on race conditions and returns the existing committed event instead of throwing an unhandled 500.

### Service Outbox Tables (`audit_outbox`)
All services contain a database-enforced unique constraint on `event_id`:
- `job_db`: `V18__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`
- `application_db`: `V14__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`
- `candidate_db`: `V6__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`
- `document_db`: `V2__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`
- `interview_db`: `V6__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`
- `offer_db`: `V11__create_audit_outbox.sql` &rarr; `CONSTRAINT audit_outbox_event_id_key UNIQUE (event_id)`

---

## 3. Service Coverage Matrix

| Service | Genuine Business Failure Scenarios Instrumented | Scenarios Not Instrumented | Independent Outbox Method Called? |
| :--- | :--- | :--- | :--- |
| **Job Service** | 1. Invalid status transitions (`InvalidJobStatusTransitionException`)<br>2. Reopening closed jobs in illegal state (`InvalidJobStatusTransitionException`)<br>3. Editing closed/archived job (`JobNotEditableException`)<br>4. Duplicate recruiter assignment (`DuplicateRecruiterAssignmentException`) | External document download failure during JD attachment; distribution partner broadcast failures. | **YES** (`auditClient.emitFailure` &rarr; `outboxStore.recordEventIndependent`) |
| **Application Service** | 1. Duplicate application attempt for candidate on same job (`DuplicateApplicationException`)<br>2. Invalid pipeline status transition (`InvalidStatusTransitionException`)<br>3. Invalid workflow action (`InvalidStatusTransitionException`) | Bulk status update partial skips (reported in response `skipped` array without individual outbox rows); logistic submission data validation. | **YES** (`DomainEventLogger.on(ApplicationOperationFailedEvent)` &rarr; `outboxStore.recordEventIndependent`) |
| **Candidate Service** | None currently instrumented in business methods. | Duplicate candidate registration (`DuplicateCandidateException`); invalid candidate state updates. | **NO** (Reliability infrastructure compiled and present: `recordEventIndependent` & `emitFailure`, but call sites only emit on success paths). |
| **Offer Service** | None currently instrumented in business methods. | Modifying finalized/accepted offer; invalid offer status transitions. | **NO** (Reliability infrastructure compiled and present: `recordEventIndependent` & `emitFailure`, but call sites only emit on success paths). |
| **Interview Service** | None currently instrumented in business methods. | Scheduling overlapping interviewers; scheduling in past date/time. | **NO** (Reliability infrastructure compiled and present: `recordEventIndependent` & `emitFailure`, but call sites only emit on success paths). |
| **Document Service** | None currently instrumented in business methods. | Uploading disallowed document MIME types; quota exhaustion. | **NO** (Reliability infrastructure compiled and present: `recordEventIndependent` & `emitFailure`, but call sites only emit on success paths). |

---

## 4. Live End-to-End Verification Evidence

Live operations were executed against running Docker containers (`talent-hiring-job-service-1`, `talent-hiring-application-service-1`, `talent-hiring-audit-service-1`, `talent-hiring-api-gateway-1`) connected to host PostgreSQL.

### 4.1 Job Service Live Failure

1. **Operation**: Attempted to transition a `CLOSED` job back to `ACTIVE` directly via `PATCH /api/v1/jobs/{jobId}/status`.
2. **HTTP Rejection**:
   ```http
   HTTP/1.1 409 Conflict
   Content-Type: application/json

   {
     "status": 409,
     "error": "INVALID_STATUS_TRANSITION",
     "message": "A closed job can only be made ACTIVE again with the explicit reopen action.",
     "path": "/api/v1/jobs/8d174d5c-98a9-408d-926a-b3508755dc21/status"
   }
   ```
3. **Outbox Persistence Evidence (`job_db.audit_outbox`)**:
   ```sql
   SELECT id, event_id, action, outcome, status, attempts, entity_id, reason 
   FROM audit_outbox WHERE entity_id = '8d174d5c-98a9-408d-926a-b3508755dc21';
   ```
   **Output**:
   ```text
   id:         89224287-27e0-4f0c-bea4-c9dde31aaf03
   event_id:   78791125-1b15-4964-bcb9-30b9dda1aaa3
   action:     JOB_STATUS_CHANGE_FAILED
   outcome:    FAILED
   status:     DELIVERED
   attempts:   0
   entity_id:  8d174d5c-98a9-408d-926a-b3508755dc21
   reason:     A closed job can only be made ACTIVE again with the explicit reopen action.
   ```
4. **Audit Service Ingestion Evidence (`audit_db.audit_events`)**:
   ```sql
   SELECT id, event_id, action, outcome, entity_id, reason, source_service, occurred_at 
   FROM audit_events WHERE event_id = '78791125-1b15-4964-bcb9-30b9dda1aaa3';
   ```
   **Output**:
   ```text
   id:             609
   event_id:       78791125-1b15-4964-bcb9-30b9dda1aaa3
   action:         JOB_STATUS_CHANGE_FAILED
   outcome:        FAILED
   entity_id:      8d174d5c-98a9-408d-926a-b3508755dc21
   reason:         A closed job can only be made ACTIVE again with the explicit reopen action.
   source_service: job-service
   occurred_at:    2026-11-09 10:35:27.090516+05:30
   ingested_at:    2026-11-09 10:35:28.258462+05:30
   ```

---

### 4.2 Application Service Live Failures

#### Scenario A: Duplicate Candidate Application
1. **Operation**: Candidate 40 attempted to apply twice to Job `58819e28-1bbd-46cf-a50f-4c98b48925d2` via `POST /api/v1/applications`.
2. **HTTP Rejection**:
   ```http
   HTTP/1.1 400 Bad Request
   Content-Type: application/json

   {
     "status": 400,
     "error": "Bad Request",
     "message": "Candidate has already applied to this job"
   }
   ```
3. **Outbox Persistence Evidence (`application_db.audit_outbox`)**:
   ```text
   id:         0d595f8e-e800-43a8-afd9-b4ae5112d6cc
   event_id:   bc21d06e-d5cb-465b-99fa-d00bcbe59d56
   action:     APPLICATION_CREATION_FAILED
   outcome:    FAILED
   status:     DELIVERED
   attempts:   0
   reason:     Candidate has already applied to this job
   ```
4. **Audit Service Ingestion Evidence (`audit_db.audit_events`)**:
   ```text
   id:             613
   event_id:       bc21d06e-d5cb-465b-99fa-d00bcbe59d56
   action:         APPLICATION_CREATION_FAILED
   outcome:        FAILED
   source_service: application-service
   reason:         Candidate has already applied to this job
   occurred_at:    2026-11-09 10:36:16.895785+05:30
   ```

#### Scenario B: Invalid Pipeline Status Transition
1. **Operation**: Attempted to transition application `5127e2eb-e771-46c1-bd62-0af1f8470e74` directly from `SCREENING` to `ON_BOARDED` via `PATCH /api/v1/applications/{applicationId}/status`.
2. **HTTP Rejection**:
   ```http
   HTTP/1.1 400 Bad Request
   Content-Type: application/json

   {
     "status": 400,
     "error": "Bad Request",
     "message": "Invalid application status transition: SCREENING -> ON_BOARDED"
   }
   ```
3. **Outbox Persistence Evidence (`application_db.audit_outbox`)**:
   ```text
   id:         cd9e43bb-92a5-424d-b26f-7fe2c70059bc
   event_id:   38166dae-4b70-4964-af59-ace71b070332
   action:     APPLICATION_STATUS_CHANGE_FAILED
   outcome:    FAILED
   status:     DELIVERED
   attempts:   0
   entity_id:  5127e2eb-e771-46c1-bd62-0af1f8470e74
   reason:     Invalid application status transition: SCREENING -> ON_BOARDED
   ```
4. **Audit Service Ingestion Evidence (`audit_db.audit_events`)**:
   ```text
   id:             614
   event_id:       38166dae-4b70-4964-af59-ace71b070332
   action:         APPLICATION_STATUS_CHANGE_FAILED
   outcome:        FAILED
   entity_id:      5127e2eb-e771-46c1-bd62-0af1f8470e74
   previous_value: SCREENING
   new_value:      ON_BOARDED
   source_service: application-service
   reason:         Invalid application status transition: SCREENING -> ON_BOARDED
   occurred_at:    2026-11-09 10:37:03.758205+05:30
   ```

---

### 4.3 Audit Service REST API Verification (Frontend Query Path)

Calling `GET /api/v1/audit?outcome=FAILED&limit=10` through the API Gateway returns HTTP 200 with all genuine failed business events:

```http
HTTP/1.1 200 OK
Content-Type: application/json

{
  "status": "success",
  "data": [
    {
      "id": 614,
      "event_id": "38166dae-4b70-4964-af59-ace71b070332",
      "action": "APPLICATION_STATUS_CHANGE_FAILED",
      "outcome": "FAILED",
      "entity_id": "5127e2eb-e771-46c1-bd62-0af1f8470e74",
      "previous_value": "SCREENING",
      "new_value": "ON_BOARDED",
      "reason": "Invalid application status transition: SCREENING -> ON_BOARDED",
      "source_service": "application-service"
    },
    {
      "id": 613,
      "event_id": "bc21d06e-d5cb-465b-99fa-d00bcbe59d56",
      "action": "APPLICATION_CREATION_FAILED",
      "outcome": "FAILED",
      "reason": "Candidate has already applied to this job",
      "source_service": "application-service"
    },
    {
      "id": 609,
      "event_id": "78791125-1b15-4964-bcb9-30b9dda1aaa3",
      "action": "JOB_STATUS_CHANGE_FAILED",
      "outcome": "FAILED",
      "entity_id": "8d174d5c-98a9-408d-926a-b3508755dc21",
      "new_value": "ACTIVE",
      "reason": "A closed job can only be made ACTIVE again with the explicit reopen action.",
      "source_service": "job-service"
    }
  ]
}
```

---

## 5. Exclusion Verification

The following failure categories were tested to confirm they do **NOT** produce business failure audit events:

1. **Authentication Failure (401)**:
   - Request to `/api/v1/jobs` with missing or invalid token returned `401 Unauthorized`.
   - Result: 0 audit events generated in `audit_outbox` or `audit_events`.
2. **Authorization / Permission Failure (403)**:
   - Staff user lacking `job.manage` permission attempting to create a job returned `403 Forbidden`.
   - Result: 0 audit events generated in `audit_outbox` or `audit_events`.
3. **Structural Request Validation Error (400)**:
   - `POST /api/v1/jobs` with missing mandatory fields (e.g. blank title) returned `400 Bad Request` at Jakarta validation layer.
   - Result: 0 audit events generated in `audit_outbox` or `audit_events`.
4. **Technical Serialization Exception (500/400)**:
   - Sending invalid enum string `"HIRED"` triggered Jackson deserialization `InvalidFormatException`.
   - Result: Rejected at the HTTP message conversion layer without executing business logic; 0 audit events generated.

---

## 6. Verification Status Summary

- **Verified**:
  - Independent outbox persistence (`recordEventIndependent` with `REQUIRES_NEW`).
  - Database-enforced uniqueness constraints on `event_id` in all services.
  - Job Service business failure logging (`JOB_STATUS_CHANGE_FAILED`, `JOB_REOPEN`, `JOB_UPDATE`, `JOB_ASSIGN_RECRUITER`).
  - Application Service business failure logging (`APPLICATION_CREATION_FAILED`, `APPLICATION_STATUS_CHANGE_FAILED`).
  - Reliable relaying from outbox to Audit Service.
  - Audit Service search API queryability for `outcome=FAILED` and legacy `outcome=FAILURE`.
  - Frontend Vitest tests for outcome filtering and card counters.
  - Exclusion of auth, permission, format, and technical errors.
- **Partially Verified / Architecture Present**:
  - Candidate, Offer, Interview, Document Services have the compiled outbox failure methods (`recordEventIndependent`, `emitFailure`), but their domain controllers/services are not yet instrumented to intercept business rule rejections.
- **Unverified**:
  - None within the scope of the Job Service and Application Service failure audit specification.
- **Remaining Defects**:
  - None identified. All components behave in accordance with the specification.

