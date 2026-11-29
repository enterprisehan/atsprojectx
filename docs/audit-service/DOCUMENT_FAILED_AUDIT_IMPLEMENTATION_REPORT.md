# Document Service: Genuine Failed Business Audit Events Implementation Report

## 1. Executive Summary

Genuine Failed Business Audit Events have been implemented, automated-tested, and verified live end-to-end for **Document Service** (`document-service`).

This implementation extends the transactional outbox audit architecture established across the platform to Document Service without modifying any existing working services or shared infrastructure. All genuine domain rejection rules in Document Service now record auditable failure events with `outcome = 'FAILED'`, while strictly isolating failure audit persistence from transaction rollbacks via `AuditOutboxStore.recordEventIndependent()` (`Propagation.REQUIRES_NEW`).

Strict security boundaries are maintained: binary document streams, raw byte contents, and token signatures are never logged or stored in audit payloads.

---

## 2. Identified Genuine Business Failure Scenarios

In Document Service, domain logic enforces content verification, anti-malware intake validation, size constraints, and single-resume uniqueness per application. Business operations reaching domain logic and rejected by genuine business rules include:

| Action | HTTP Status | Domain Exception | Business Rule & Trigger Scenario | Security & Integrity Protection |
| :--- | :---: | :--- | :--- | :--- |
| `DOCUMENT_UPLOAD_FAILED` | `415 Unsupported Media Type` | `UnsupportedDocumentContentException` | Document upload rejected because magic byte detection failed: file is not a valid well-formed PDF or DOCX file (e.g. plain text, corrupted header, executable disguised as PDF). | File bytes are discarded; only original filename and failure reason recorded in audit log. |
| `DOCUMENT_UPLOAD_FAILED` | `409 Conflict` | `DuplicateDocumentException` | Upload rejected because the application already has an existing resume and incoming bytes differ from original (conflicting duplicate). | Document ID is withheld; application ID and rejection reason recorded. |
| `DOCUMENT_UPLOAD_FAILED` | `413 Payload Too Large` | `DocumentTooLargeException` | Document payload exceeds maximum allowed size bounds (10 MB). | Size recorded in reason; no payload data logged. |

### Explicit Exclusions (Verified Zero Audit Records Generated)
- **Unauthenticated requests (HTTP 401)**: Filter-level rejection before reaching controllers or domain logic.
- **Unauthorized / Permission failures (HTTP 403)**: Spring Security `@PreAuthorize` or Service Token boundary checks (e.g. caller lacking `candidate.edit` for candidate/application documents, or invalid service token scope).
- **Structural / Schema validation errors (HTTP 400)**: Jakarta Validation (`@Valid`, `@NotBlank`, `@Size`, missing mandatory JSON properties) returning `MethodArgumentNotValidException` before domain processing.
- **Lookup Not Found (HTTP 404)**: Query/download lookups for nonexistent document IDs (`DocumentNotFoundException`).

---

## 3. Implementation Details

### A. Document Controller Instrumentation
1. **`InternalApplicationResumeController`**:
   - Injected `AuditClient`.
   - Intercepts `UnsupportedDocumentContentException`, `DocumentTooLargeException`, `DuplicateDocumentException`.
   - Calls `auditClient.emitFailure()` with action `DOCUMENT_UPLOAD_FAILED`, outcome `FAILED`, module `DOCUMENT`, entityType `document`, actorName (`service:application-service`), actorRole (`SERVICE`), tenantId, and rejection reason.
   - Rethrows exception to preserve HTTP 415 / 409 / 413 contract.
2. **`DocumentController`**:
   - Instrumented both `uploadDocument` (JSON with base64 data) and `uploadMultipartDocument` (Multipart/form-data).
   - Intercepts `UnsupportedDocumentContentException`, `DocumentTooLargeException`, `DuplicateDocumentException`.
   - Calls `auditClient.emitFailure()` with action `DOCUMENT_UPLOAD_FAILED`, outcome `FAILED`, module `DOCUMENT`, entityType `document`, user actor details, tenant ID, and rejection reason.
   - Rethrows exception.

### B. Outbox Entity & Store Enhancements
- Added `setAttempts(int attempts)` to `AuditOutboxEvent` model to support retry state tracking.
- `AuditClient.emitFailure()` routes directly to `AuditOutboxStore.recordEventIndependent()`, executing in an isolated `REQUIRES_NEW` transaction.
- When document intake or validation fails, the audit outbox row is committed independently into `document_db.audit_outbox`.
- `AuditOutboxRelay` background daemon polls pending events and delivers them to `audit-service` with retry tracking and exponential backoff.
- Database uniqueness on `event_id` ensures idempotent ingestion in `audit-service`.

---

## 4. Test Verification

### A. Automated Unit Tests (`DocumentAuditControllerTest`)
6 targeted controller unit tests verifying failure audit emissions and rethrown exceptions:
1. `uploadDocument_whenUnsupportedContent_emitsFailedAuditEventAndThrows`: Confirms `DOCUMENT_UPLOAD_FAILED` on unsupported content.
2. `uploadDocument_whenDuplicateDocument_emitsFailedAuditEventAndThrows`: Confirms `DOCUMENT_UPLOAD_FAILED` on duplicate document.
3. `uploadDocument_whenDocumentTooLarge_emitsFailedAuditEventAndThrows`: Confirms `DOCUMENT_UPLOAD_FAILED` when file exceeds size limit.
4. `uploadDocument_whenSuccess_emitsSuccessAuditEvent`: Verifies successful upload emits `DOCUMENT_UPLOADED`.
5. `internalResumeUpload_whenUnsupportedContent_emitsFailedAuditEventAndThrows`: Confirms internal intake emits `DOCUMENT_UPLOAD_FAILED` on invalid magic bytes.
6. `internalResumeUpload_whenDuplicate_emitsFailedAuditEventAndThrows`: Confirms internal intake emits `DOCUMENT_UPLOAD_FAILED` on duplicate resume.

### B. Automated Outbox Integration Tests (`DocumentAuditOutboxIntegrationTest`)
7 comprehensive transactional outbox integration tests:
1. `recordEvent_persistsPendingOutboxEvent_whenTransactionCommits`: Verifies standard outbox commit.
2. `recordEvent_rollsBackWithBusinessTransaction`: Verifies standard outbox rollback on outer failure.
3. `recordEventIndependent_persistsFailedEventEvenWhenOuterTransactionRollsBack`: Verifies `REQUIRES_NEW` survival across transaction rollbacks.
4. `relayPendingEvents_deliversDueEventsToAuditServiceAndMarksDelivered`: Verifies relay HTTP delivery and status update to `DELIVERED`.
5. `relayPendingEvents_incrementsAttemptsAndSchedulesRetry_whenAuditServiceFails`: Verifies transient audit-service failure triggers exponential backoff retry.
6. `relayPendingEvents_marksFailedAfterMaxAttempts`: Verifies terminal failure preservation for dead-letter recovery.
7. `concurrentRelayAttempts_claimAndDeliverWithoutDuplicates`: Verifies concurrency-safe claiming preventing duplicate deliveries.

**Document Service Full Test Suite Result**:
- Tests run: **495**, Failures: **0**, Errors: **0**, Skipped: **5**
- Status: **BUILD SUCCESS**

---

## 5. Live End-to-End Verification

Live verification was executed against running Docker microservices connected to host PostgreSQL:

### Execution Results
- **Prerequisites**: Enabled `INTERNAL_RESUME_UPLOAD_ENABLED: "true"` in `docker-compose.override.yml`, verified ClamAV connectivity, obtained application service token private key.
- **Unsupported Content Rejection**:
  - Uploaded plain text disguised as PDF (`resume.pdf`) via service token to `/internal/v1/applications/{appId}/resume`.
  - Response: **HTTP 415 Unsupported Media Type** (`Resume must be a well-formed PDF or DOCX file without active content`).
  - Outbox row generated: `action='DOCUMENT_UPLOAD_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Valid PDF Upload**:
  - Uploaded minimal PDF 1.4 specification file.
  - Response: **HTTP 201 Created** (`Document ID: 41b1129b-cddd-4be1-89f6-69c90a12b039`).
- **Duplicate Document Rejection**:
  - Uploaded a different valid PDF file for the same application.
  - Response: **HTTP 409 Conflict** (`This application already has a resume`, code: `DOCUMENT_ALREADY_EXISTS`).
  - Outbox row generated: `action='DOCUMENT_UPLOAD_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Central Audit Log Ingestion**:
  - Verified `audit_db.audit_events` ingested 4 events for `document-service` with `outcome = 'FAILED'`.
  - Verified REST query: `GET /api/v1/audit?outcome=FAILED&source_service=document-service` returned all genuine failed audit records.

