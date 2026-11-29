# Failed Business Audit Events: Operational Runbook

## 1. Overview & Service Database Reference

This runbook provides actionable, safety-first procedures for Site Reliability Engineers (SREs), system operators, and developers to monitor, troubleshoot, and recover audit outbox events across the Talent Hiring microservices platform.

### Database Connection & Outbox Schema Reference
| Microservice | Database Name | User | Default Port | Outbox Table | Partial Due Index |
| :--- | :--- | :--- | :---: | :--- | :--- |
| **Job Service** | `job_db` | `job_user` | `5432` | `public.audit_outbox` | `idx_job_audit_outbox_due` |
| **Application Service** | `application_db` | `application_user` | `5432` | `public.audit_outbox` | `idx_audit_outbox_due` |
| **Candidate Service** | `candidate_db` | `candidate_user` | `5432` | `public.audit_outbox` | `idx_candidate_audit_outbox_due` |
| **Offer Service** | `offer_db` | `offer_user` | `5432` | `public.audit_outbox` | `idx_offer_audit_outbox_due` |
| **Interview Service** | `interview_db` | `interview_user` | `5432` | `public.audit_outbox` | `idx_interview_audit_outbox_due` |
| **Document Service** | `document_db` | `document_user` | `5432` | `public.audit_outbox` | `idx_document_audit_outbox_due` |
| **Audit Service (Central)** | `audit_db` | `audit_user` | `5432` | `public.audit_events` | `audit_events_event_id_key` (UNIQUE) |

> [!IMPORTANT]
> **Verified Database Identifiers & Semantics**:
> - Table name: **`audit_outbox`** across all six microservices.
> - Retry timestamp column: **`next_attempt_at`** (The name `next_retry_at` does not exist in any database or entity).
> - Attempt counter column: **`attempts`** operates as a **scheduled retry counter**:
>   - Initial value: `0`.
>   - Successful first dispatch: remains `0`.
>   - Scheduled retries (failures 1 to 4): incremented to `1`, `2`, `3`, and `4`.
>   - Terminal failure (5th failure): marked `status = 'FAILED'` while `attempts` **remains `4`**.

---

## 2. Read-Only Diagnostic SQL Procedures

### SOP-01: Inspecting Outbox Queue Depth & Status Breakdown
Execute against any service database to evaluate current queue distribution:

```sql
-- [READ-ONLY] Check distribution across lifecycle states
SELECT status, count(*) AS event_count
FROM audit_outbox
GROUP BY status;
```

---

### SOP-02: Identifying Eligible Pending Events
Identifies events ready for immediate dispatch by the background relay worker:

```sql
-- [READ-ONLY] Pending events due for immediate pickup
SELECT 
    id, 
    event_id, 
    action, 
    outcome, 
    attempts, 
    next_attempt_at, 
    occurred_at,
    ROUND(EXTRACT(EPOCH FROM (NOW() - occurred_at))::numeric, 2) AS age_seconds
FROM audit_outbox
WHERE status = 'PENDING'
  AND next_attempt_at <= NOW()
ORDER BY next_attempt_at ASC
LIMIT 25;
```

---

### SOP-03: Identifying Pending Events with a Future Dispatch Time
Identifies events that cannot be picked up immediately. This includes:
1. Events in exponential backoff delay following a transient HTTP failure.
2. Events under an active 30-second visibility lease during relay processing.

```sql
-- [READ-ONLY] Pending events with a future dispatch schedule
SELECT 
    id, 
    event_id, 
    action, 
    outcome, 
    attempts, 
    next_attempt_at, 
    ROUND(EXTRACT(EPOCH FROM (next_attempt_at - NOW()))::numeric, 2) AS delay_remaining_seconds,
    last_error
FROM audit_outbox
WHERE status = 'PENDING'
  AND next_attempt_at > NOW()
ORDER BY next_attempt_at ASC;
```

> [!NOTE]
> The database schema does not feature an `IN_FLIGHT` column. A future `next_attempt_at` represents either a worker visibility lease (active for up to 30 seconds) or a backoff delay timer.

---

### SOP-04: Identifying Overdue or Stuck Pending Events
Events that have remained in `PENDING` status for more than 5 minutes indicate relay stalls, database lock contention, or continuous network timeouts:

```sql
-- [READ-ONLY] Find pending events overdue by > 5 minutes
SELECT 
    id, 
    event_id, 
    action, 
    outcome, 
    attempts, 
    last_error, 
    occurred_at,
    NOW() - occurred_at AS pending_duration
FROM audit_outbox
WHERE status = 'PENDING'
  AND occurred_at < NOW() - INTERVAL '5 minutes'
ORDER BY occurred_at ASC;
```

---

### SOP-05: Identifying Permanently Failed Events (Dead-Letters)
Events transition to `status = 'FAILED'` after exhausting 5 failed delivery attempts (`attempts = 4`, `failed_at IS NOT NULL`). These records are never retried automatically and require human review.

```sql
-- [READ-ONLY] List all dead-lettered audit events
SELECT 
    id, 
    event_id, 
    action, 
    outcome, 
    entity_type, 
    entity_id, 
    actor_name, 
    attempts, 
    last_error, 
    occurred_at, 
    failed_at
FROM audit_outbox
WHERE status = 'FAILED'
ORDER BY failed_at DESC;
```

```sql
-- [READ-ONLY] Inspect detailed payload of a single failed event
-- Redaction Notice: Inspect last_error and detail carefully to avoid leaking PII
SELECT 
    id,
    event_id,
    tenant_id,
    action,
    module,
    entity_type,
    entity_id,
    actor_name,
    actor_role,
    outcome,
    reason,
    detail,
    previous_value,
    new_value,
    correlation_id,
    last_error,
    occurred_at,
    failed_at
FROM audit_outbox
WHERE id = '<OUTBOX_UUID>';
```

---

### SOP-06: Verifying Delivery in the Central Audit Database
To verify whether an outbox event was committed centrally in `audit_db`:

```sql
-- [READ-ONLY] Connect to audit_db (user: audit_user)
SELECT 
    id, 
    event_id, 
    source_service, 
    action, 
    outcome, 
    entity_type, 
    entity_id, 
    actor_name, 
    reason, 
    occurred_at, 
    created_at
FROM audit_events
WHERE event_id = '<EVENT_UUID>';
```

```sql
-- [READ-ONLY] Verify central ingestion deduplication constraint
SELECT indexname, indexdef 
FROM pg_indexes 
WHERE tablename = 'audit_events' AND indexname LIKE '%event_id%';
```

---

### SOP-07: Investigating Relay Errors in Logs (Grafana Loki)
Relay execution warnings and connection failures are captured by Grafana Alloy and streamed to Loki.

#### Loki LogQL Search
Search by indexed label `serviceName` and level `WARN` or `ERROR`:
```logql
{serviceName="job-service", level=~"WARN|ERROR"} |= "Failed to relay audit outbox event"
```

#### Trace via Distributed Correlation ID
Locate all log lines associated with an event using its `correlation_id` across all microservices:
```logql
{serviceName=~"job-service|application-service|candidate-service|offer-service|interview-service|document-service|audit-service"} |= "<CORRELATION_ID>"
```

#### Common Error Signatures & Actionable Steps
| Log Signature | Root Cause | Operator Action |
| :--- | :--- | :--- |
| `Failed to connect to audit-service:8092` | `audit-service` container is down or unreachable. | Check container status: `docker ps --filter "name=audit-service"`. |
| `503 Service Unavailable` | `audit-service` or `audit_db` overloaded. | Check database connections on port 5432 (`audit_db`). |
| `401 Unauthorized` / `403 Forbidden` | Service secret header mismatch. | Verify `audit.internal-secret` configuration in calling service and `audit-service`. |
| `Read timed out` | Central ingestion write latency. | Inspect database CPU, disk I/O, and active locks in `audit_db`. |

---

## 3. Controlled Dead-Letter Recovery Procedure

> [!CAUTION]
> **Strict Operational Guardrails**:
> - **Indiscriminate bulk replay is strictly prohibited**. Never execute unconstrained updates such as `UPDATE audit_outbox SET status = 'PENDING' WHERE status = 'FAILED'`.
> - If an unresolved downstream fault caused events to fail, bulk replay will cause all records to immediately hammer the relay, fail 5 more times, flood logs, and tie up worker threads.
> - Recovery must proceed **one event at a time** (or in small, pre-verified batches) under explicit operator approval.

### Single-Event Safe Recovery Protocol

```
[1. Identify Failed Outbox Row & Record Full Diagnostics]
                           │
                           ▼
[2. Capture Evidence: event_id, attempts, failed_at, last_error in Ticket]
                           │
                           ▼
[3. Query audit_db.audit_events by event_id]
                           │
              ┌────────────┴────────────┐
              ▼                         ▼
    [Record Found in Central DB]   [Record Missing from Central DB]
              │                         │
              ▼                         ▼
   [Compare Multi-Field Identity:       [Case B: Resolve Root Cause]
    event_id, source_service, action,   │
    outcome, entity_type, entity_id]    ▼
              │                        [Obtain Formal Operator Approval]
       ┌──────┴──────┐                  │
       ▼             ▼                  ▼
   [Match]       [Mismatch]            [Reset Single Event to PENDING]
       │             │                  │
       ▼             ▼                  ▼
[Case A: Reconcile [STOP & ESCALATE:   [Verify Dispatch & Central Delivery]
 Outbox to          Data Corruption
 DELIVERED]         Investigation]
```

#### Step 1: Record Identifiers & Preserve Failure Diagnostics
Extract the full diagnostic record from the source database:
```sql
-- [READ-ONLY] In source database
SELECT 
    id, 
    event_id, 
    tenant_id, 
    source_service, 
    action, 
    entity_type, 
    entity_id, 
    actor_name, 
    outcome, 
    attempts, 
    failed_at, 
    last_error
FROM audit_outbox
WHERE id = '<OUTBOX_UUID>' AND status = 'FAILED';
```

> [!IMPORTANT]
> **Schema Limitation Awareness**: The `audit_outbox` schema does **not** contain a separate history table or recovery tracking columns. Any update to `attempts`, `last_error`, or `failed_at` permanently overwrites the original diagnostic failure evidence in the database.
> **Mandatory Operator Action**: Before executing any mutation, the operator **must capture and log** the original `event_id`, `attempts` count (`4`), `failed_at` timestamp, `last_error`, and business context in the incident ticket.

#### Step 2: Query the Central Audit Store & Compare Multi-Field Identity
Connect to `audit_db` and query `audit_events`:
```sql
-- [READ-ONLY] Run in audit_db (user: audit_user)
SELECT 
    id, 
    event_id, 
    source_service, 
    action, 
    outcome, 
    entity_type, 
    entity_id, 
    actor_name, 
    tenant_id, 
    created_at
FROM audit_events
WHERE event_id = '<EVENT_UUID>';
```

**Multi-Field Identity Comparison**:
Compare the retrieved fields against the source outbox record:
- `event_id`
- `source_service`
- `action`
- `outcome`
- `entity_type`
- `entity_id`
- Business identity (`tenant_id`, `actor_name` / `actor_id`)

> [!WARNING]
> **Identity Discrepancy Escalation**: If a central record exists with the same `event_id` but different action, entity, or service attributes, **DO NOT RECONCILE**. Stop recovery immediately and escalate for investigation into potential UUID collision or payload corruption.

#### Step 3A: Resolution when Matching Event ALREADY Exists Centrally (Case A)
If all identity fields match, the business event was successfully committed centrally. The outbox failure was caused by a dropped HTTP acknowledgment or network timeout.
**Do not replay the event.** Reconcile the local record to `DELIVERED` conditionally within an explicit transaction:

```sql
-- [MUTATION - REQUIRES OPERATOR APPROVAL]
-- Run in source database (e.g. job_db, offer_db)
BEGIN;

UPDATE audit_outbox
SET status = 'DELIVERED',
    delivered_at = NOW(),
    last_error = 'Reconciled: Confirmed matching event already ingested in audit_db'
WHERE id = '<OUTBOX_UUID>'
  AND event_id = '<EVENT_UUID>'
  AND status = 'FAILED';

-- OPERATOR VERIFICATION STEP:
-- Inspect the affected row count returned by PostgreSQL:
-- If affected rows == 1:
--     COMMIT;
-- If affected rows != 1 (e.g. 0 or >1):
--     ROLLBACK;
```

#### Step 3B: Resolution when Event is MISSING Centrally (Case B)
If the record does not exist in `audit_db`:
1. Verify that the root cause in `last_error` has been resolved (e.g. downstream service restored, network route cleared).
2. Confirm `audit-service` health (see Section 5).
3. Ensure original failure diagnostics are recorded in the incident ticket.
4. Obtain formal operational approval.
5. Reset the single outbox record to `PENDING` to authorize a new retry cycle:

```sql
-- [MUTATION - REQUIRES FORMAL APPROVAL]
-- Run in source database
BEGIN;

UPDATE audit_outbox
SET status = 'PENDING',
    attempts = 0,
    next_attempt_at = NOW(),
    last_error = NULL,
    failed_at = NULL
WHERE id = '<OUTBOX_UUID>'
  AND event_id = '<EVENT_UUID>'
  AND status = 'FAILED';

-- OPERATOR VERIFICATION STEP:
-- Inspect the affected row count returned by PostgreSQL:
-- If affected rows == 1:
--     COMMIT;
-- If affected rows != 1 (e.g. 0 or >1):
--     ROLLBACK;
```

#### Step 4: Verification
Wait for the next relay cycle (~2 to 5 seconds), then confirm delivery:
```sql
-- [READ-ONLY] In source database: Verify status is now DELIVERED
SELECT id, event_id, status, attempts, delivered_at 
FROM audit_outbox 
WHERE id = '<OUTBOX_UUID>';

-- [READ-ONLY] In audit_db: Verify central record exists
SELECT id, event_id, action, outcome, created_at 
FROM audit_events 
WHERE event_id = '<EVENT_UUID>';
```

---

## 4. Outbox Retention & Cleanup Proposals

> [!WARNING]
> **Policy Status**: The 14-day retention window is an **unapproved proposal requiring stakeholder review and sign-off**. No automated purge mechanism is currently implemented in the codebase.
> **Absolute Rule**: Never delete records with `status = 'FAILED'` during routine retention. Dead-letter records must be preserved for investigation and audit integrity.

### SOP-08: Monitoring Outbox Table Growth
Run in each service database to track table size and dead tuples:

```sql
-- [READ-ONLY] Check table size and estimated row count
SELECT 
    relname AS table_name,
    n_live_tup AS estimated_rows,
    pg_size_pretty(pg_total_relation_size(relid)) AS total_size,
    pg_size_pretty(pg_relation_size(relid)) AS table_size,
    pg_size_pretty(pg_total_relation_size(relid) - pg_relation_size(relid)) AS index_size
FROM pg_stat_user_tables
WHERE relname = 'audit_outbox';
```

```sql
-- [READ-ONLY] Age distribution of delivered records
SELECT 
    status,
    count(*) AS total_count,
    min(delivered_at) AS oldest_delivered,
    max(delivered_at) AS newest_delivered,
    count(*) FILTER (WHERE delivered_at < NOW() - INTERVAL '14 days') AS eligible_for_cleanup_14d
FROM audit_outbox
GROUP BY status;
```

### SOP-09: Example Chunked Batch Cleanup (Proposed Pattern)
If a 14-day retention policy is formally approved, operators must use this bounded, chunked batch pattern:

```sql
-- [PROPOSED PATTERN ONLY - REQUIRES FORMAL APPROVAL & DRY-RUN]
-- 1. Dry-run count check:
SELECT count(*) 
FROM audit_outbox 
WHERE status = 'DELIVERED' 
  AND delivered_at < NOW() - INTERVAL '14 days';

-- 2. Bounded chunk deletion (LIMIT 1000 to prevent WAL spikes and table locks):
BEGIN;

DELETE FROM audit_outbox
WHERE id IN (
    SELECT id FROM audit_outbox
    WHERE status = 'DELIVERED'
      AND delivered_at < NOW() - INTERVAL '14 days'
    LIMIT 1000
);

COMMIT;
```

---

## 5. Emergency Incident Response: Audit Service Downtime

### 5.1. Failure Boundaries & Impact Analysis
When `audit-service` or downstream components experience downtime, operations are governed by specific architectural failure boundaries:

1. **Audit Service Down, Source Databases Healthy (Buffered)**:
   - Primary business operations (job postings, applications, offers, candidate updates) continue normally.
   - Audit records are durably committed to the local `audit_outbox` table via `Propagation.REQUIRES_NEW`.
   - Relay workers attempt dispatch, experience connection/read timeouts, log warnings, and schedule exponential backoff retries ($2\text{s}, 4\text{s}, 8\text{s}, 16\text{s}$).
   - **Retry Duration Boundary**: Total scheduled backoff delay is **30 seconds**. With 2s polling ticks and 3s network timeouts, events exhaust 5 attempts in approximately **35 to 55 seconds** of continuous outage, transitioning to `status = 'FAILED'`.
   - These records remain safely buffered in the local PostgreSQL database, but will **not** be automatically drained once the service recovers; they require manual recovery via Section 3.

2. **Source Database Down (Unbuffered Business Outage)**:
   - Primary business transactions fail.
   - Outbox persistence cannot occur because the source database is unreachable.
   - Audit logging fails alongside the business operation.

3. **Outbox Persistence Failure (Potential Request Impact)**:
   - `AuditOutboxStore.recordEventIndependent()` opens an independent database transaction (`REQUIRES_NEW`).
   - If this transaction fails (e.g. database connection pool exhausted, transaction timeout, disk space full), an exception is thrown.
   - In controllers or services where the audit call is not wrapped in an isolated try-catch block, this persistence failure will propagate and cause the HTTP business request to return 500.

4. **Retry Exhaustion (Dead-Letter Transition)**:
   - Once an event reaches 5 failed dispatches, it transitions to `status = 'FAILED'` (`attempts = 4`).
   - The relay worker excludes `FAILED` records from subsequent polling cycles. No automatic delivery will be attempted.

5. **Recovery After Audit Service Restoration**:
   - Only events that remain in `status = 'PENDING'` will be automatically picked up and drained by the relay.
   - Events that transitioned to `status = 'FAILED'` during the outage remain stranded in the source database until investigated and reconciled by an operator.

### 5.2. Action Plan During Downtime

1. **Identify the Outage**:
   - Confirm Audit Service container status:
     ```bash
     docker ps --filter "name=audit-service"
     ```
   - Check container logs for errors:
     ```bash
     docker logs --tail 100 talent-hiring-audit-service-1
     ```

2. **Determine Health Check Access Method**:
   - In the local Docker development environment, `audit-service` exposes port 8092 directly to the host:
     ```bash
     curl -fsS http://localhost:8092/actuator/health
     ```
   - *Public Gateway Isolation Note*: The API Gateway (port 8080) explicitly blocks `/actuator/**` and returns HTTP 404.
   - *Environments Without Host Port Mapping*: If host port 8092 is not directly accessible (e.g. container network isolation or Kubernetes), execute the health check from inside the container network:
     ```bash
     docker exec talent-hiring-audit-service-1 curl -fsS http://localhost:8092/actuator/health
     ```

3. **Restore Audit Service**:
   - Resolve downstream issues (database locks, disk space, container crash).
   - If the container is stopped or unhealthy, restart it:
     ```bash
     docker restart talent-hiring-audit-service-1
     ```
   - Confirm HTTP 200 OK from `/actuator/health`.

4. **Verify Relay Service-to-Service Authentication**:
   - Relays authenticate using HTTP header `X-Internal-Service-Key: <secret>` (configured via `audit.internal-secret` / `AUDIT_INTERNAL_SECRET`) and `X-Source-Service: <service-name>`.
   - Ensure the internal secret matches between microservices and `audit-service`.

5. **Monitor Outbox Drainage & Reconcile Dead-Letters**:
   - Relays will automatically drain records that are still `PENDING`. Monitor queue reduction with SOP-01 across all six databases.
   - Inspect dead-letters created during the outage using SOP-05:
     ```sql
     SELECT count(*) FROM audit_outbox WHERE status = 'FAILED';
     ```
   - If dead-lettered events exist, **DO NOT run bulk replay**. Execute the Controlled Single-Event Recovery Protocol (Section 3) for each event with operational approval.
