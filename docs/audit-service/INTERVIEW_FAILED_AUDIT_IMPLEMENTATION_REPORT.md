# Interview Service: Genuine Failed Business Audit Events Implementation Report

## 1. Executive Summary

Genuine Failed Business Audit Events have been implemented, automated-tested, and verified live end-to-end for **Interview Service** (`interview-service`).

This implementation extends the transactional outbox audit architecture established across the platform to Interview Service without modifying any existing working services or shared infrastructure. All genuine domain rejection rules in Interview Service now record auditable failure events with `outcome = 'FAILED'`, while strictly isolating failure audit persistence from transaction rollbacks via `AuditOutboxStore.recordEventIndependent()` (`Propagation.REQUIRES_NEW`).

Candidate contact details and attendee email addresses are properly handled without exposing unnecessary PII in audit records.

---

## 2. Identified Genuine Business Failure Scenarios

In Interview Service, domain logic enforces schedule consistency, interview mode constraints, pipeline round matching, and cancellation lifecycles. Business operations reaching domain logic and rejected by genuine business rules include:

| Action | HTTP Status | Domain Exception | Business Rule & Trigger Scenario | Audit Event Details |
| :--- | :---: | :--- | :--- | :--- |
| `INTERVIEW_SCHEDULING_FAILED` | `400 Bad Request` | `InvalidScheduleException` | Scheduling rejected because `endTime` is not after `startTime` (chronological inversion). | Captures actor, application ID, start/end bounds, rejection reason ("The interview must end after it starts."). |
| `INTERVIEW_SCHEDULING_FAILED` | `400 Bad Request` | `InvalidInterviewRequestException` | Scheduling rejected because `mode == ONLINE` but physical `location` was specified, or `mode == OFFLINE` but `joinUrl` was specified. | Captures actor, requested mode, round, constraint violation reason. |
| `INTERVIEW_SCHEDULING_FAILED` | `400 Bad Request` | `InvalidInterviewRequestException` | Scheduling rejected because round does not match application pipeline status (e.g. attempting to schedule round for candidate in `SELECTED` or mismatching `L1`/`L2`/`HR`). | Captures application ID, round, application status, domain rejection reason. |
| `INTERVIEW_CANCELLATION_FAILED` | `409 Conflict` | `InvalidCancellationException` | Attempting to cancel an interview that is already `CANCELLED` or completed. | Captures interview entity ID, actor, rejection reason ("This interview is already cancelled."). |
| `INTERVIEW_RESCHEDULE_FAILED` | `400 Bad Request` / `409 Conflict` | `InvalidScheduleException` / `InvalidCancellationException` / `InvalidInterviewRequestException` | Reschedule rejected due to invalid timing, state mismatch, or illegal round rescheduling. | Captures interview ID, actor, reschedule rejection details. |

### Explicit Exclusions (Verified Zero Audit Records Generated)
- **Unauthenticated requests (HTTP 401)**: Filter-level rejection before reaching controllers or domain logic.
- **Unauthorized / Permission failures (HTTP 403)**: Spring Security `@PreAuthorize` method interceptors (e.g. lacking `interview.schedule` or `candidate.view`).
- **Structural / Schema validation errors (HTTP 400)**: Jakarta Validation (`@Valid`, `@NotNull`, `@NotBlank`, `@Size`, `@Pattern`) returning `MethodArgumentNotValidException` before domain processing.
- **Lookup Not Found (HTTP 404)**: Query/read lookups for nonexistent interview entities (`InterviewNotFoundException`).

---

## 3. Implementation Details

### A. InterviewController Instrumentation
- **Interview Scheduling (`create`)**:
  - Intercepts `InvalidScheduleException`, `InvalidInterviewRequestException`.
  - Calls `auditClient.emitFailure()` with action `INTERVIEW_SCHEDULING_FAILED`, outcome `FAILED`, module `INTERVIEW`, entityType `interview`, tenant ID, actor details, round context, and domain rejection reason.
  - Rethrows the exception to preserve HTTP 400 response contract.
- **Interview Cancellation (`cancel`)**:
  - Intercepts `InvalidCancellationException`, `InvalidInterviewRequestException`.
  - Calls `auditClient.emitFailure()` with action `INTERVIEW_CANCELLATION_FAILED`, outcome `FAILED`, entityId (interviewId), tenant ID, actor details, cancellation reason, and domain rejection reason.
  - Rethrows the exception (HTTP 409).
- **Interview Rescheduling (`reschedule`)**:
  - Intercepts `InvalidScheduleException`, `InvalidCancellationException`, `InvalidInterviewRequestException`.
  - Calls `auditClient.emitFailure()` with action `INTERVIEW_RESCHEDULE_FAILED`, outcome `FAILED`, entityId (interviewId), tenant ID, actor details, and domain rejection reason.
  - Rethrows the exception.

### B. Outbox Entity & Store Enhancements
- Added `setAttempts(int attempts)` to `AuditOutboxEvent` entity to support retry state tracking.
- `AuditClient.emitFailure()` routes directly to `AuditOutboxStore.recordEventIndependent()`, executing in an isolated `REQUIRES_NEW` transaction.
- When an interview scheduling or cancellation operation fails, the audit outbox row is committed independently into `interview_db.audit_outbox`.
- `AuditOutboxRelay` background daemon polls pending events and delivers them to `audit-service` with retry tracking and exponential backoff.
- Database uniqueness on `event_id` ensures idempotent ingestion in `audit-service`.

---

## 4. Test Verification

### A. Automated Unit Tests (`InterviewAuditControllerTest`)
7 targeted controller unit tests verifying failure audit emissions and rethrown exceptions:
1. `createInterview_whenInvalidSchedule_emitsFailedAuditEventAndThrows`: Confirms `INTERVIEW_SCHEDULING_FAILED` when end time is before start time.
2. `createInterview_whenInvalidRequest_emitsFailedAuditEventAndThrows`: Confirms `INTERVIEW_SCHEDULING_FAILED` on invalid mode/location constraints.
3. `createInterview_whenSuccess_emitsSuccessAuditEvent`: Verifies successful interview scheduling emits `INTERVIEW_SCHEDULED`.
4. `cancelInterview_whenInvalidCancellation_emitsFailedAuditEventAndThrows`: Confirms `INTERVIEW_CANCELLATION_FAILED` on already cancelled interview.
5. `cancelInterview_whenSuccess_emitsSuccessAuditEvent`: Verifies successful cancellation emits `INTERVIEW_CANCELLED`.
6. `rescheduleInterview_whenInvalidSchedule_emitsFailedAuditEventAndThrows`: Confirms `INTERVIEW_RESCHEDULE_FAILED` on invalid reschedule timing.
7. `submitFeedback_whenSuccess_emitsSuccessAuditEvent`: Verifies feedback submission emits success event.

### B. Automated Outbox Integration Tests (`InterviewAuditOutboxIntegrationTest`)
7 comprehensive transactional outbox integration tests:
1. `recordEvent_persistsPendingOutboxEvent_whenTransactionCommits`: Verifies standard outbox commit.
2. `recordEvent_rollsBackWithBusinessTransaction`: Verifies standard outbox rollback on outer failure.
3. `recordEventIndependent_persistsFailedEventEvenWhenOuterTransactionRollsBack`: Verifies `REQUIRES_NEW` survival across transaction rollbacks.
4. `relayPendingEvents_deliversDueEventsToAuditServiceAndMarksDelivered`: Verifies relay HTTP delivery and status update to `DELIVERED`.
5. `relayPendingEvents_incrementsAttemptsAndSchedulesRetry_whenAuditServiceFails`: Verifies transient audit-service failure triggers exponential backoff retry.
6. `relayPendingEvents_marksFailedAfterMaxAttempts`: Verifies terminal failure preservation for dead-letter recovery.
7. `concurrentRelayAttempts_claimAndDeliverWithoutDuplicates`: Verifies concurrency-safe claiming preventing duplicate deliveries.

**Interview Service Full Test Suite Result**:
- Tests run: **577**, Failures: **0**, Errors: **0**, Skipped: **21**
- Status: **BUILD SUCCESS**

---

## 5. Live End-to-End Verification

Live verification was executed against running Docker microservices connected to host PostgreSQL:

### Execution Results
- **Prerequisites**: Application created and linked to candidate and job.
- **Invalid Chronological Schedule Rejection**:
  - `POST http://localhost:8080/api/v1/interviews` with `startTime: "15:00:00"`, `endTime: "14:00:00"`.
  - Response: **HTTP 400 Bad Request** (`INVALID_SCHEDULE`: `The interview must end after it starts.`).
  - Outbox row generated: `action='INTERVIEW_SCHEDULING_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Invalid Mode / Location Constraint Rejection**:
  - `POST http://localhost:8080/api/v1/interviews` with `mode: "ONLINE"` and `location: "Conference Room 402"`.
  - Response: **HTTP 400 Bad Request** (`INVALID_REQUEST_PARAMETER`: `location applies only to OFFLINE interviews; use joinUrl for the meeting link.`).
  - Outbox row generated: `action='INTERVIEW_SCHEDULING_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Application Set to `INTERVIEW_READY`**:
  - Valid Interview Created: **HTTP 201 Created** (`Interview ID: f9d15216-5bd9-47a5-8866-49d4ce2da1db`).
- **Valid Interview Cancellation**:
  - Cancelled interview via `DELETE /api/v1/interviews/{id}?reason=Interviewer+unavailable` &rarr; **HTTP 200 OK**.
- **Double Cancellation Rejection**:
  - Attempted second cancellation on already cancelled interview.
  - Response: **HTTP 409 Conflict** (`INVALID_CANCELLATION`: `This interview is already cancelled.`).
  - Outbox row generated: `action='INTERVIEW_CANCELLATION_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Central Audit Log Ingestion**:
  - Verified `audit_db.audit_events` ingested 5 events for `interview-service` with `outcome = 'FAILED'`.
  - Verified REST query: `GET /api/v1/audit?outcome=FAILED&source_service=interview-service` returned all genuine failed audit records.

