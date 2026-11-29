# Offer Service: Genuine Failed Business Audit Events Implementation Report

## 1. Executive Summary

Genuine Failed Business Audit Events have been implemented, automated-tested, and verified live end-to-end for **Offer Service** (`offer-service`).

This implementation extends the transactional outbox audit architecture established across the platform to Offer Service without modifying any existing working services or shared infrastructure. All genuine domain rejection rules in Offer Service now record auditable failure events with `outcome = 'FAILED'`, while strictly isolating failure audit persistence from transaction rollbacks via `AuditOutboxStore.recordEventIndependent()` (`Propagation.REQUIRES_NEW`).

No financial details, salary amounts, or sensitive candidate credentials are leaked inappropriately in audit logs.

---

## 2. Identified Genuine Business Failure Scenarios

In Offer Service, domain logic enforces lifecycle constraints on offer creation, responses, status transitions, and candidate eligibility. Business operations reaching domain logic and rejected by genuine business rules include:

| Action | HTTP Status | Domain Exception | Business Rule & Trigger Scenario | Audit Event Details |
| :--- | :---: | :--- | :--- | :--- |
| `OFFER_CREATION_FAILED` | `409 Conflict` | `ApplicationNotEligibleForOfferException` | Offer creation rejected because application is not in eligible status (`SELECTED` or `NEGOTIATION`). Triggered when application is in `APPLIED`, `SCREENING`, or interview stages. | Captures actor, tenant ID, application ID, target salary/currency, rejection reason. |
| `OFFER_CREATION_FAILED` | `409 Conflict` | `DuplicateOfferException` | Offer creation rejected because the application already has an active `PENDING` offer. | Captures application ID, actor, rejection reason ("Withdraw it before raising another"). |
| `OFFER_CREATION_FAILED` | `400 Bad Request` | `EmploymentTypeMismatchException` | Offer employment type does not match the job's employment type (unless `FREELANCER`). | Captures requested type, job type, rejection reason. |
| `OFFER_CREATION_FAILED` | `400 Bad Request` | `InvalidOfferRequestException` | Expiration date is not in the future or violates domain time bounds. | Captures actor, invalid request reason. |
| `OFFER_WITHDRAW_FAILED` | `409 Conflict` | `InvalidOfferTransitionException` | Attempting to withdraw an offer that is already in a terminal or non-withdrawable state (e.g. `WITHDRAWN`, `ACCEPTED`, `REJECTED`, `EXPIRED`). | Captures offer entity ID, current status, target status, actor, reason. |
| `OFFER_STATUS_CHANGE_FAILED` | `409 Conflict` | `OfferNotPendingException` / `OfferExpiredException` | Attempting to issue a public link or modify an offer that is not `PENDING` or has expired. | Captures offer entity ID, actor, status conflict reason. |
| `OFFER_ACCEPT_FAILED` / `OFFER_REJECT_FAILED` | `409 Conflict` | `OfferAlreadyRespondedException` / `OfferExpiredException` / `InvalidOfferDecisionException` | Candidate response rejected because offer was already responded to, expired, or invalid decision. | Captures application ID, candidate actor, rejection reason. |

### Explicit Exclusions (Verified Zero Audit Records Generated)
- **Unauthenticated requests (HTTP 401)**: Filter-level rejection before reaching controllers or domain logic.
- **Unauthorized / Permission failures (HTTP 403)**: Spring Security `@PreAuthorize` method interceptors (e.g. caller lacking `offer.manage` or `candidate.view`).
- **Structural / Schema validation errors (HTTP 400)**: Jakarta Validation (`@Valid`, `@NotNull`, `@Digits`, `@Pattern`) returning `MethodArgumentNotValidException` before domain processing.
- **Lookup Not Found (HTTP 404)**: Query/read lookups for nonexistent offer entities (`OfferNotFoundException`).

---

## 3. Implementation Details

### A. OfferController Instrumentation
- **Offer Creation (`create`)**:
  - Intercepts `ApplicationNotEligibleForOfferException`, `DuplicateOfferException`, `EmploymentTypeMismatchException`, `InvalidOfferRequestException`.
  - Calls `auditClient.emitFailure()` with action `OFFER_CREATION_FAILED`, outcome `FAILED`, module `OFFER`, entityType `offer`, tenant ID, actor details, salary/currency context, and domain rejection reason.
  - Rethrows the domain exception to preserve exact HTTP error envelope and status codes.
- **Offer Withdrawal (`withdraw`)**:
  - Intercepts `InvalidOfferTransitionException`, `OfferNotPendingException`, `OfferExpiredException`.
  - Calls `auditClient.emitFailure()` with action `OFFER_WITHDRAW_FAILED`, outcome `FAILED`, offerId, tenant ID, actor details, and rejection reason.
  - Rethrows the exception.
- **Issue Public Link (`issuePublicLink`)**:
  - Intercepts `OfferNotPendingException`, `OfferExpiredException`.
  - Calls `auditClient.emitFailure()` with action `OFFER_STATUS_CHANGE_FAILED`, outcome `FAILED`, offerId, and rejection reason.
  - Rethrows the exception.
- **Candidate Offer Response (`respondToMyOffer`)**:
  - Intercepts `OfferExpiredException`, `InvalidOfferDecisionException`, `InvalidOfferTransitionException`, `OfferAlreadyRespondedException`.
  - Calls `auditClient.emitFailure()` with action `OFFER_ACCEPT_FAILED` (if ACCEPT), `OFFER_REJECT_FAILED` (if REJECT), or `OFFER_STATUS_CHANGE_FAILED`, outcome `FAILED`, and candidate actor details.
  - Rethrows the exception.

### B. Outbox Entity & Store Enhancements
- Added `setAttempts(int attempts)` to `AuditOutboxEvent` entity to support retry state tracking.
- `AuditClient.emitFailure()` routes directly to `AuditOutboxStore.recordEventIndependent()`, executing in an isolated `REQUIRES_NEW` transaction.
- When an offer operation is rejected or fails mid-transaction, the audit outbox row is committed independently into `offer_db.audit_outbox`.
- `AuditOutboxRelay` background daemon polls pending events and delivers them to `audit-service` with retry tracking and exponential backoff.
- Database uniqueness on `event_id` ensures idempotent ingestion in `audit-service`.

---

## 4. Test Verification

### A. Automated Unit Tests (`OfferAuditControllerTest`)
9 targeted controller unit tests verifying failure audit emissions and rethrown exceptions:
1. `createOffer_whenApplicationNotEligible_emitsFailedAuditEventAndThrows`: Confirms `OFFER_CREATION_FAILED` on ineligible application.
2. `createOffer_whenDuplicateOffer_emitsFailedAuditEventAndThrows`: Confirms `OFFER_CREATION_FAILED` on duplicate pending offer.
3. `createOffer_whenEmploymentTypeMismatch_emitsFailedAuditEventAndThrows`: Confirms `OFFER_CREATION_FAILED` on mismatched employment type.
4. `createOffer_whenInvalidOfferRequest_emitsFailedAuditEventAndThrows`: Confirms `OFFER_CREATION_FAILED` on non-future expiry.
5. `createOffer_whenSuccess_emitsSuccessAuditEvent`: Verifies successful offer creation emits `OFFER_CREATED`.
6. `withdrawOffer_whenInvalidTransition_emitsFailedAuditEventAndThrows`: Confirms `OFFER_WITHDRAW_FAILED` on invalid transition.
7. `withdrawOffer_whenSuccess_emitsSuccessAuditEvent`: Verifies successful withdrawal emits `OFFER_WITHDRAWN`.
8. `issuePublicLink_whenOfferNotPending_emitsFailedAuditEventAndThrows`: Confirms `OFFER_STATUS_CHANGE_FAILED` when not pending.
9. `respondToMyOffer_whenAlreadyResponded_emitsFailedAuditEventAndThrows`: Confirms `OFFER_ACCEPT_FAILED` when responding twice.

### B. Automated Outbox Integration Tests (`OfferAuditOutboxIntegrationTest`)
7 comprehensive transactional outbox integration tests:
1. `recordEvent_persistsPendingOutboxEvent_whenTransactionCommits`: Verifies standard outbox commit.
2. `recordEvent_rollsBackWithBusinessTransaction`: Verifies standard outbox rollback on outer failure.
3. `recordEventIndependent_persistsFailedEventEvenWhenOuterTransactionRollsBack`: Verifies `REQUIRES_NEW` survival across transaction rollbacks.
4. `relayPendingEvents_deliversDueEventsToAuditServiceAndMarksDelivered`: Verifies relay HTTP delivery and status update to `DELIVERED`.
5. `relayPendingEvents_incrementsAttemptsAndSchedulesRetry_whenAuditServiceFails`: Verifies transient audit-service failure triggers exponential backoff retry.
6. `relayPendingEvents_marksFailedAfterMaxAttempts`: Verifies terminal failure preservation for dead-letter recovery.
7. `concurrentRelayAttempts_claimAndDeliverWithoutDuplicates`: Verifies concurrency-safe claiming preventing duplicate deliveries.

**Offer Service Full Test Suite Result**:
- Tests run: **919**, Failures: **0**, Errors: **0**, Skipped: **0**
- Status: **BUILD SUCCESS**

---

## 5. Live End-to-End Verification

Live verification was executed against running Docker microservices connected to host PostgreSQL:

### Execution Results
- **Prerequisites**: Created Job (`Senior Cloud Architect`) and Candidate, and Application.
- **Ineligible Application Rejection**:
  - Application in status `SCREENING`.
  - Attempted offer creation via `POST http://localhost:8080/api/v1/offers` with `X-Offer-Api: java`.
  - Response: **HTTP 409 Conflict** (`APPLICATION_NOT_ELIGIBLE`: `Application ... is in status SCREENING; an offer can only be raised for an application in NEGOTIATION or SELECTED.`).
  - Outbox row generated: `action='OFFER_CREATION_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Application Advanced to `SELECTED`**:
  - Valid Offer Created: **HTTP 201 Created** (`Offer ID: 0a955d53-b4d4-4bb6-84ea-9e0e6dea77a0`).
- **Duplicate Offer Rejection**:
  - Attempted second offer for same application.
  - Response: **HTTP 409 Conflict** (`DUPLICATE_OFFER`: `Application ... already has a pending offer. Withdraw it before raising another.`).
  - Outbox row generated: `action='OFFER_CREATION_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Valid Offer Withdrawal**:
  - Withdrew offer via `PATCH /api/v1/offers/{id}/withdraw` &rarr; **HTTP 200 OK**.
- **Invalid Transition Rejection**:
  - Attempted double withdrawal on already withdrawn offer.
  - Response: **HTTP 409 Conflict** (`INVALID_OFFER_TRANSITION`: `An offer in status WITHDRAWN cannot be moved to WITHDRAWN.`).
  - Outbox row generated: `action='OFFER_WITHDRAW_FAILED'`, `outcome='FAILED'`, status: `DELIVERED`.
- **Central Audit Log Ingestion**:
  - Verified `audit_db.audit_events` ingested 5 events for `offer-service` with `outcome = 'FAILED'`.
  - Verified REST query: `GET /api/v1/audit?outcome=FAILED&source_service=offer-service` returned all genuine failed audit records.

