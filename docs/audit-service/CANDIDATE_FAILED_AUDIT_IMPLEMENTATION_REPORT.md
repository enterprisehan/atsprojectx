# Candidate Service: Genuine Failed Business Audit Events Implementation Report

## 1. Executive Summary

Genuine Failed Business Audit Events have been implemented, automated-tested, and verified live end-to-end for **Candidate Service** (`candidate-service`).

This implementation extends the transactional outbox audit architecture established for `job-service` and `application-service` without altering any existing working services or shared infrastructure. All genuine domain rejection rules in Candidate Service now record auditable failure events with `outcome = 'FAILED'`, while strictly isolating failure audit persistence from rollbacks via `AuditOutboxStore.recordEventIndependent()` (`Propagation.REQUIRES_NEW`).

Candidate email addresses in audit payloads and reasons are strictly masked (e.g., `c***2@example.com`) to prevent PII exposure in the audit log.

---

## 2. Identified Genuine Business Failure Scenarios

In Candidate Service, domain logic enforces business constraints on identity and recruiter ownership. Business operations reaching domain logic and rejected by genuine business rules include:

| Action | HTTP Status | Domain Exception | Business Rule & Trigger Scenario | PII Protection |
| :--- | :---: | :--- | :--- | :--- |
| `CANDIDATE_CREATION_FAILED` | `400 Bad Request` | `DuplicateCandidateException` | Candidate registration rejected because a candidate with the normalized email already exists for the tenant. | Masked email (`c***e@domain.com`) in reason and detail. |
| `CANDIDATE_UPDATE_FAILED` | `400 Bad Request` | `DuplicateCandidateException` | Candidate email/profile update rejected because the target email address is already claimed by another candidate. | Masked email (`c***e@domain.com`) in reason and detail; includes candidate entity ID. |
| `CANDIDATE_TRANSFER_FAILED` (Single) | `400 Bad Request` | `InvalidRecruiterTransferException` | Reassigning a single candidate to the identical recruiter who already manages them (`recruiter == currentRecruiter`). | Includes candidate entity ID and target recruiter; reason specifies domain rejection. |
| `CANDIDATE_TRANSFER_FAILED` (Bulk) | `400 Bad Request` | `InvalidRecruiterTransferException` | Bulk recruiter transfer where source and destination recruiters are identical (`fromRecruiter.equalsIgnoreCase(toRecruiter)`). | Captures `previousValue` (source recruiter) and `newValue` (target recruiter); reason specifies domain rejection. |

### Explicit Exclusions (Verified Zero Audit Records Generated)
- **Unauthenticated requests (HTTP 401)**: Filter-level rejection before reaching controllers or domain logic.
- **Unauthorized / Permission failures (HTTP 403)**: Spring Security `@PreAuthorize` method interceptors (e.g. lacking `candidate.create` or `candidate.edit`).
- **Structural / Schema validation errors (HTTP 400)**: Jakarta Validation (`@Valid`, `@NotBlank`, `@Size`) returning `MethodArgumentNotValidException` before domain processing.
- **Lookup Not Found (HTTP 404)**: Query/read lookups for nonexistent candidates.

---

## 3. Implementation Details

### A. CandidateController Instrumentation
- **Duplicate Registration (`create`)**:
  - Intercepts `DuplicateCandidateException`.
  - Calls `auditClient.emitFailure()` with action `CANDIDATE_CREATION_FAILED`, outcome `FAILED`, module `CANDIDATE`, entityType `candidate`, masked candidate email, tenant ID, and actor details.
  - Exception is rethrown to preserve HTTP 400 response contract.
- **Duplicate Email on Update (`update`)**:
  - Intercepts `DuplicateCandidateException`.
  - Calls `auditClient.emitFailure()` with action `CANDIDATE_UPDATE_FAILED`, outcome `FAILED`, entityId, masked candidate email, and actor details.
  - Exception is rethrown.
- **Single Recruiter Transfer (`transferCandidate`)**:
  - Intercepts `InvalidRecruiterTransferException`.
  - Calls `auditClient.emitFailure()` with action `CANDIDATE_TRANSFER_FAILED`, outcome `FAILED`, entityId, targetRecruiter, and actor details.
  - Exception is rethrown.
- **Email Masking**:
  - Implemented `maskEmail(String email)` helper preserving initial character, domain, and masking middle characters (e.g., `user.name@example.com` &rarr; `u***e@example.com`).

### B. CandidateRecruiterController Instrumentation
- Injected `AuditClient` into constructor.
- **Bulk Recruiter Transfer (`transferCandidates`)**:
  - Intercepts `InvalidRecruiterTransferException`.
  - Calls `auditClient.emitFailure()` with action `CANDIDATE_TRANSFER_FAILED`, outcome `FAILED`, `previousValue` (fromRecruiter), `newValue` (toRecruiter), rejection reason, and actor details.
  - Exception is rethrown.

### C. Outbox Reliability & Persistence
- `AuditClient.emitFailure()` delegates to `AuditOutboxStore.recordEventIndependent()`, which executes in a new isolated database transaction (`@Transactional(propagation = Propagation.REQUIRES_NEW)`).
- If the primary business transaction rolls back (or if the operation throws an exception), the audit outbox row remains safely committed in the service database (`candidate_db.audit_outbox`).
- `AuditOutboxRelay` asynchronously delivers pending outbox events to `audit-service` with exponential backoff and retry tracking.
- Schema idempotency on `audit_events.event_id` prevents duplicate ingestion.

---

## 4. Test Verification

### A. Automated Unit & Integration Tests (13/13 New Tests Passed)
1. **`CandidateAuditControllerTest`** (5 tests):
   - `createCandidate_whenDuplicate_emitsFailedAuditEventAndThrows`
   - `updateCandidate_whenDuplicate_emitsFailedAuditEventAndThrows`
   - `transferCandidate_whenInvalidRecruiter_emitsFailedAuditEventAndThrows`
   - `createCandidate_whenSuccess_emitsSuccessAuditEvent`
   - `updateCandidate_whenSuccess_emitsSuccessAuditEvent`
2. **`CandidateRecruiterAuditControllerTest`** (1 test):
   - `transferCandidates_whenSameRecruiter_emitsFailedAuditEventAndThrows`
3. **`CandidateAuditOutboxIntegrationTest`** (7 tests):
   - `recordEvent_persistsPendingOutboxEvent_whenTransactionCommits`
   - `recordEvent_rollsBackWithBusinessTransaction`
   - `recordEventIndependent_persistsFailedEventEvenWhenOuterTransactionRollsBack`
   - `relayPendingEvents_deliversDueEventsToAuditServiceAndMarksDelivered`
   - `relayPendingEvents_incrementsAttemptsAndSchedulesRetry_whenAuditServiceFails`
   - `relayPendingEvents_marksFailedAfterMaxAttempts`
   - `concurrentRelayAttempts_claimAndDeliverWithoutDuplicates`

**Candidate Service Full Test Suite Result**:
- Tests run: 621, Failures: 0, Errors: 0, Skipped: 0
- Status: **BUILD SUCCESS**

---

## 5. Live End-to-End Verification

Live verification was executed against running Docker microservices connected to host PostgreSQL:

### Execution Summary
- **Token Generation**: Valid RS256 JWT tokens generated dynamically using `/run/secrets/talent-hiring/auth_jwt_private_key.pem`.
- **Candidate Registration Failure**:
  - Created Candidate A (`candidate.live.1794202752@example.com`) &rarr; HTTP 201 Created.
  - Re-registered Candidate A with identical email &rarr; **HTTP 400 Bad Request** (`DuplicateCandidateException`).
  - Outbox row generated: `CANDIDATE_CREATION_FAILED`, `outcome='FAILED'`, `status='DELIVERED'`, reason: `Candidate already exists with email: c***2@example.com`.
- **Candidate Update Failure**:
  - Created Candidate B (`candidate2.live.1794202752@example.com`) &rarr; HTTP 201 Created (ID: 44).
  - Attempted update Candidate B email to Candidate A's email &rarr; **HTTP 400 Bad Request** (`DuplicateCandidateException`).
  - Outbox row generated: `CANDIDATE_UPDATE_FAILED`, `outcome='FAILED'`, `entity_id='44'`, `status='DELIVERED'`, reason: `Candidate already exists with email: c***2@example.com`.
- **Single Recruiter Transfer Failure**:
  - Attempted transfer Candidate A (ID 43) to current recruiter `admin` &rarr; **HTTP 400 Bad Request** (`InvalidRecruiterTransferException`).
  - Outbox row generated: `CANDIDATE_TRANSFER_FAILED`, `outcome='FAILED'`, `entity_id='43'`, `status='DELIVERED'`, reason: `Source and target recruiters must be different`.
- **Bulk Recruiter Transfer Failure**:
  - Attempted bulk transfer from `admin` to `admin` &rarr; **HTTP 400 Bad Request** (`InvalidRecruiterTransferException`).
  - Outbox row generated: `CANDIDATE_TRANSFER_FAILED`, `outcome='FAILED'`, `status='DELIVERED'`, reason: `Source and target recruiters must be different`.
- **Relay Delivery & Ingestion**:
  - All 4 failure events transitioned to `status = 'DELIVERED'` in `candidate_db.audit_outbox`.
  - Ingested records verified in `audit_db.audit_events` with matching `event_id` and `source_service = 'candidate-service'`.
- **Gateway & Frontend Query API**:
  - `GET http://localhost:8080/api/v1/audit?outcome=FAILED&source_service=candidate-service` returned **HTTP 200 OK** with all genuine failed events.
- **Exclusion Check**:
  - HTTP 401 Unauthenticated: Rejected, 0 audit events emitted.
  - HTTP 403 Forbidden: Rejected, 0 audit events emitted.
  - HTTP 400 Structural validation error: Rejected, 0 audit events emitted.

---

## 6. Files Modified and Added

1. **`services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java`**
   - Added imports for `DuplicateCandidateException` and `InvalidRecruiterTransferException`.
   - Instrumented `create`, `update`, and `transferCandidate` with try-catch blocks calling `auditClient.emitFailure()`.
   - Added PII email masking helper method.
2. **`services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateRecruiterController.java`**
   - Injected `AuditClient`.
   - Instrumented `transferCandidates` (bulk) with try-catch calling `auditClient.emitFailure()`.
3. **`services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/entity/AuditOutboxEvent.java`**
   - Added `setAttempts(int attempts)` setter for test state setup.
4. **`services/candidate-service/src/test/java/com/handigital/talenthiring/candidateservice/controller/CandidateAuditControllerTest.java`** (New)
   - Controller unit tests validating mock `emitFailure()` calls and payload verification.
5. **`services/candidate-service/src/test/java/com/handigital/talenthiring/candidateservice/controller/CandidateRecruiterAuditControllerTest.java`** (New)
   - Controller unit tests for bulk recruiter transfer failure audit.
6. **`services/candidate-service/src/test/java/com/handigital/talenthiring/candidateservice/integration/CandidateAuditOutboxIntegrationTest.java`** (New)
   - Transactional rollback, outbox retry, exhaustion, delivery, and concurrency integration tests.

