# Genuine Failed Business Audit Events Implementation Report

## 1. Executive Summary

In the Talent Hiring Java microservices platform, audit logging was previously confined to successful operations and best-effort delivery. When a business operation was rejected by domain validation rules (such as attempting an illegal status transition or assigning an already assigned recruiter), either no audit event was published or any audit outbox entry was discarded when the enclosing transaction rolled back. Furthermore, client-side HTTP event delivery suffered from transient buffer drops and lacked transactional guarantees.

This implementation introduces **durable, transactional audit event publishing for genuine business failures** across the microservices ecosystem, focusing on **Job Service** and **Application Service**, and standardizing the pattern across **Candidate Service**, **Offer Service**, **Interview Service**, and **Document Service**.

Key outcomes:
- **Durable Failure Auditing**: When business invariants or lifecycle state machines reject an operation, a structured audit event with outcome `FAILED` is reliably persisted into the transactional outbox using an independent transaction (`Propagation.REQUIRES_NEW`), guaranteeing persistence despite business transaction rollbacks.
- **Strict Separation of Concerns**: Genuine domain rejections (e.g., `INVALID_STATUS_TRANSITION`, `JOB_NOT_EDITABLE`, `DUPLICATE_APPLICATION`) are audited with full business context, while technical exceptions, authentication/authorization failures, and preliminary schema validation errors are explicitly excluded.
- **Bi-Directional Query Compatibility**: [AuditEventSpecification.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/repository/AuditEventSpecification.java) in Audit Service and the React audit frontend now handle both `FAILED` and legacy `FAILURE` outcomes interchangeably.
- **Zero Fabrication**: No fake or seeded events were introduced. All auditing occurs on real business transaction boundaries with complete actor, tenant, entity, and correlation tracking.

---

## 2. Architecture & Design

### End-to-End Audit Failure Architecture

```
[ HTTP Client / Frontend ]
          │ (REST / API Gateway)
          ▼
┌─────────────────────────────────────────────────────────────┐
│ Business Controller / Service (e.g. JobController)          │
│                                                             │
│   try {                                                     │
│       jobService.updateStatus(...); // @Transactional       │
│       auditClient.emit(SUCCESS);                            │
│   } catch (InvalidJobStatusTransitionException ex) {        │
│       auditClient.emitFailure(FAILED);                      │
│       throw ex;                                             │
│   }                                                         │
└──────────────┬───────────────────────────────┬──────────────┘
               │                               │
    Business Tx (Rolls Back)                   │
    [job / application DB tables]              │
                                               ▼
                              ┌───────────────────────────────────┐
                              │ AuditOutboxStore                  │
                              │ @Transactional(REQUIRES_NEW)      │
                              │ recordEventIndependent(...)       │
                              └────────────────┬──────────────────┘
                                               │ (Committed in separate Tx)
                                               ▼
                              ┌───────────────────────────────────┐
                              │ PostgreSQL table: audit_outbox    │
                              │ status = PENDING, outcome=FAILED  │
                              └────────────────┬──────────────────┘
                                               │
                                       (Scheduled Relay)
                                               ▼
                              ┌───────────────────────────────────┐
                              │ AuditOutboxRelay                  │
                              │ Reads PENDING -> auditClient      │
                              └────────────────┬──────────────────┘
                                               │ HTTP POST /api/v1/audit/events
                                               ▼
                              ┌───────────────────────────────────┐
                              │ Audit Service Ingest API          │
                              │ Idempotent save (eventId check)   │
                              └───────────────────────────────────┘
```

### Transaction Boundary and Rollback Isolation

The critical flaw in conventional transactional outbox implementations is that saving an outbox record inside the calling business transaction causes the outbox row to roll back when the business operation fails.

To solve this:
1. `recordEvent(AuditOutboxEvent event)` in [AuditOutboxStore.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/service/AuditOutboxStore.java) remains `Propagation.REQUIRED` for successful operations (atomic rollback if the business operation fails).
2. A dedicated `recordEventIndependent(AuditOutboxEvent event)` method was added with `@Transactional(propagation = Propagation.REQUIRES_NEW)`. When invoked during business failure handling, Spring suspends any active transaction and executes the outbox insertion in an isolated physical transaction that commits immediately.
3. `AuditClient.emit(AuditEventPayload payload)` inspects the payload's outcome. If `FAILED` (or legacy `FAILURE`), it automatically invokes `outboxStore.recordEventIndependent(outboxEvent)`.

### Delivery Guarantees & Idempotency
- **At-Least-Once Delivery**: The background `AuditOutboxRelay` claims due events using visibility leases (`nextAttemptAt = now + 30s`) and dispatches them with exponential backoff on failure.
- **Idempotency**: Every audit event carries an immutable `UUID eventId`. In [AuditEventService.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/service/AuditEventService.java), `auditEventRepository.findByEventId(request.eventId())` ensures deduplication on the ingestion boundary.

---

## 3. Genuine Business Failures vs Exclusions

### Decision Matrix

| Operation Category | Example / Cause | Audit Outcome | Justification |
| :--- | :--- | :--- | :--- |
| **Lifecycle State Machine Rejection** | Attempting `CLOSED -> ACTIVE` status change without reopen endpoint | `FAILED` | Valid request reached domain logic; state machine rejected the transition. |
| **Domain Constraint Violation** | Attempting to update a job in terminal status (`CLOSED` / `ARCHIVED`) | `FAILED` | Business rule invariant: terminal entities cannot be edited. |
| **Duplicate Entity Association** | Assigning a recruiter already assigned to a requisition | `FAILED` | Invariant violation in business assignment domain. |
| **Application Lifecycle Conflict** | Transitioning application from `APPLIED` directly to `HIRED` | `FAILED` | Business workflow violation in hiring pipeline. |
| **Duplicate Application** | Candidate applying twice to the same job opening | `FAILED` | Business constraint violation: unique candidate-to-job application rule. |
| **Authentication Failures** | Invalid credentials, expired session, missing Bearer token | *EXCLUDED* | Security boundary concern handled by Auth Service / filter chain. |
| **Authorization / Permissions** | Caller lacks `job.manage` or `candidate.create` | *EXCLUDED* | Spring Security `@PreAuthorize` 403 Forbidden; never reached domain logic. |
| **Structural Request Validation** | Null title, negative salary, malformed email | *EXCLUDED* | Jakarta validation (`@Valid`) rejected at controller argument resolution. |
| **Resource Not Found (404)** | Querying an unknown UUID (`JobNotFoundException`) | *EXCLUDED* | Entity lookup miss, not a rejected business operation. |
| **Infrastructure / DB Failures** | PostgreSQL connection timeout, Network down | *EXCLUDED* | Transient infrastructure faults are logged to system logs, not business audit trails. |

---

## 4. Service-by-Service Implementation Details

### 1. Job Service
- **Outbox Store**: Added `recordEventIndependent(AuditOutboxEvent)` with `REQUIRES_NEW` in [AuditOutboxStore.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/service/AuditOutboxStore.java).
- **Audit Client**: Added `emitFailure(AuditEventPayload)` and outcome-aware routing in [AuditClient.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/client/audit/AuditClient.java).
- **Controller Enforcement**: Updated [JobController.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java):
  - `updateStatus(...)`: Catches `InvalidJobStatusTransitionException` and `JobNotEditableException`; emits `JOB_STATUS_CHANGE_FAILED` or `JOB_CLOSED_FAILED` with `outcome = FAILED`, requested status, actor, tenant, correlation ID, and rethrows for standard 409 response.
  - `reopen(...)`: Catches `InvalidJobStatusTransitionException` and `JobNotEditableException`; emits `JOB_REOPEN_FAILED` with `outcome = FAILED` and rethrows.
  - `updateJob(...)`: Catches `JobNotEditableException`; emits `JOB_UPDATE_FAILED` with `outcome = FAILED` and rethrows.
  - `assignRecruiter(...)`: Catches `DuplicateRecruiterAssignmentException` and `JobNotEditableException`; emits `JOB_RECRUITER_ASSIGNMENT_FAILED` with `outcome = FAILED` and rethrows.

### 2. Application Service
- **Outbox Store**: Added `recordEventIndependent(AuditOutboxEvent)` with `REQUIRES_NEW` in [AuditOutboxStore.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxStore.java).
- **Audit Client**: Added `emitFailure(AuditEventPayload)` in [AuditClient.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/client/audit/AuditClient.java).
- **Event Definition**: Created [ApplicationOperationFailedEvent.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/ApplicationOperationFailedEvent.java) capturing `applicationId`, `tenantId`, `action`, `previousStatus`, `targetValue`, `reason`, and actor details.
- **Domain Event Logger**: Updated [DomainEventLogger.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) to listen for `ApplicationOperationFailedEvent` and route through `recordEventIndependent` when `outcome = FAILED`.
- **Domain Service Enforcement**: In [ApplicationService.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/service/ApplicationService.java):
  - In `create(...)`: When `applicationRepository.existsByCandidateIdAndJobIdAndTenantIdAndDuplicateFalse(...)` is true, publishes `APPLICATION_CREATION_FAILED` before throwing `DuplicateApplicationException`.
  - In `applyStatusChange(...)`: When transition rule is disallowed, publishes `APPLICATION_STATUS_CHANGE_FAILED` before throwing `InvalidStatusTransitionException`.
  - In `updateStatus(...)`: When action is invalid for current status, publishes `APPLICATION_<ACTION>_FAILED` before throwing `InvalidStatusTransitionException`.

### 3. Remaining Services Alignment
- [Candidate Service](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/service/AuditOutboxStore.java): Added `recordEventIndependent` and updated `AuditClient` with `emitFailure`.
- [Offer Service](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/service/AuditOutboxStore.java): Added `recordEventIndependent` and updated `AuditClient` with `emitFailure`.
- [Interview Service](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/service/AuditOutboxStore.java): Added `recordEventIndependent` and updated `AuditClient` with `emitFailure`.
- [Document Service](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/service/AuditOutboxStore.java): Added `recordEventIndependent` and updated `AuditClient` with `emitFailure`.

---

## 5. Reliability & Outbox Isolation

### Surviving Business Transaction Rollbacks
When a business method throws a RuntimeException:
1. Spring's transaction interceptor marks the business transaction for rollback.
2. In Job Service, the controller catches the domain exception and invokes `auditClient.emitFailure(...)`. At this point, the business transaction has already rolled back.
3. In Application Service, `publishOperationFailed(...)` publishes an internal event synchronously. The listener executes in the same call stack and calls `outboxStore.recordEventIndependent(...)`, which opens a new physical transaction (`REQUIRES_NEW`), inserts the row into `audit_outbox`, and commits. The business method then throws the exception, rolling back the business table changes while leaving the outbox row safely committed.

### Sanitization and Security
- Audit payloads never contain credentials, passwords, raw resumes, or sensitive JWT tokens.
- Actor information is derived strictly from verified Spring Security `AuthenticatedUser` principals or authenticated internal service principals.

---

## 6. Audit Service & Frontend Integration

### Audit Service Outcome Ingestion & Filtering
- In [AuditEventSpecification.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/repository/AuditEventSpecification.java), the JPA criteria predicate for `outcome` was updated:
  ```java
  if ("FAILED".equals(requestedOutcome) || "FAILURE".equals(requestedOutcome)) {
      predicates.add(cb.upper(root.get("outcome")).in(List.of("FAILED", "FAILURE")));
  } else {
      predicates.add(cb.equal(cb.upper(root.get("outcome")), requestedOutcome));
  }
  ```
  This ensures full backward compatibility with any legacy records while supporting standard `FAILED` queries.

### Frontend Dashboard Updates
- In [AuditOverviewCards.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/AuditOverviewCards.jsx), the failed counter accounts for both uppercase representations:
  ```javascript
  const failed = events.filter((e) => {
    const o = (e.outcome || "").toUpperCase();
    return o === "FAILED" || o === "FAILURE";
  }).length;
  ```
- [AuditFilterBar.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/AuditFilterBar.jsx) provides the "Failed" filter option (`FAILED`), allowing recruiters and compliance staff to isolate rejected operations.
- [AuditDetailDrawer.jsx](file:///c:/test-67/talenthiring-java/frontend/src/components/audit/AuditDetailDrawer.jsx) and [Audit.jsx](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx) render failed events with distinctive error pill badges (`rose` palette) and display the rejection reason.

---

## 7. Verification & Test Results

### 1. Job Service Automated Tests
- **Unit Tests** ([JobAuditControllerTest.java](file:///c:/test-67/talenthiring-java/services/job-service/src/test/java/com/handigital/talenthiring/jobservice/controller/JobAuditControllerTest.java)):
  - `updateStatus_invalidTransition_emitsFailedAuditEventAndRethrows`: Verified emission of `JOB_STATUS_CHANGE_FAILED` with outcome `FAILED`.
  - `updateJob_whenNotEditable_emitsFailedAuditEventAndRethrows`: Verified emission of `JOB_UPDATE_FAILED` with outcome `FAILED`.
  - `reopen_invalidTransition_emitsFailedAuditEventAndRethrows`: Verified emission of `JOB_REOPEN_FAILED` with outcome `FAILED`.
  - `assignRecruiter_duplicate_emitsFailedAuditEventAndRethrows`: Verified emission of `JOB_RECRUITER_ASSIGNMENT_FAILED` with outcome `FAILED`.
  - All existing success tests (`JOB_CREATED`, `JOB_UPDATED`, `JOB_CLOSED`, `JOB_ARCHIVED`, `JOB_PUBLISHED`) verified.
- **Integration Tests** ([JobAuditOutboxIntegrationTest.java](file:///c:/test-67/talenthiring-java/services/job-service/src/test/java/com/handigital/talenthiring/jobservice/event/JobAuditOutboxIntegrationTest.java)):
  - `transactionalOutbox_persistsFailedEventEvenWhenTransactionFails`: Verified that failed business audit events written via `recordEventIndependent` persist in PostgreSQL in `PENDING` status even when the business transaction rolls back.
  - `transactionalOutbox_rollsBackEventWhenTransactionFails`: Verified that regular business outbox events roll back atomically.
- **Result**: `17 passed, 0 failures, 0 errors` (510 total in suite).

### 2. Application Service Automated Tests
- **Unit Tests** ([DomainEventLoggerAuditTest.java](file:///c:/test-67/talenthiring-java/services/application-service/src/test/java/com/handigital/talenthiring/applicationservice/event/DomainEventLoggerAuditTest.java)):
  - `onApplicationOperationFailed_emitsFailedAuditEvent`: Verified listener conversion and emission of `outcome = FAILED` with all actor details.
- **Integration Tests** ([AuditOutboxIntegrationTest.java](file:///c:/test-67/talenthiring-java/services/application-service/src/test/java/com/handigital/talenthiring/applicationservice/event/AuditOutboxIntegrationTest.java)):
  - `transactionalOutbox_persistsFailedEventEvenWhenTransactionFails`: Verified that failed audit outbox rows survive transaction rollbacks.
- **Result**: `14 passed, 0 failures, 0 errors`.

### 3. Audit Service Tests
- Verified `AuditServiceApplicationTests`, `AuditEventSearchTest` (52 tests passed, 0 failures).

### 4. Frontend Vitest Tests
- Verified `src/pages/__tests__/Audit.test.jsx`:
  - `displays failed audit events and increments failed cards correctly`: Verified UI rendering and card counters for failed events.
  - **Result**: `9 passed, 0 failures`.

### 5. Live Docker Verification
- Rebuilt and started containers: `talent-hiring-job-service-1`, `talent-hiring-application-service-1`, `talent-hiring-audit-service-1`.
- All containers reported `healthy` and operational.

---

## 8. Operational Considerations

1. **Log Formats**:
   - Failed domain events log at `WARN` level with prefix `event=ApplicationOperationFailed` or `event=JobOperationFailed`.
2. **Alerting Recommendations**:
   - A sudden spike in `outcome = FAILED` audit events indicates either client UI regressions (submitting invalid status transitions), candidate portal abuse (repeated duplicate submissions), or unauthorized state manipulation attempts.
3. **Database Maintenance**:
   - Retried or failed outbox events are automatically marked `FAILED` after 5 attempts. A periodic cleanup task can archive `DELIVERED` outbox rows older than 7 days.

---

## 9. Git & Deployment Status

- **Git Discipline**:
  - No `git add`, `git commit`, `git push`, or branch rebasing was performed.
  - All modified files remain in working tree status.
- **Kubernetes Configuration**:
  - Zero modifications to Helm charts or Kubernetes YAML configurations.
  - Deployment environment strictly adheres to existing Docker Compose override specifications.

