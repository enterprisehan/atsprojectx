# Failed Business Audit Events: Operational Readiness Review

## 1. Executive Summary

This report delivers an evidence-based operational readiness review of the **Genuine Failed Business Audit Events** architecture across all six business microservices:
1. **Job Service** (`job-service` &rarr; `job_db`)
2. **Application Service** (`application-service` &rarr; `application_db`)
3. **Candidate Service** (`candidate-service` &rarr; `candidate_db`)
4. **Offer Service** (`offer-service` &rarr; `offer_db`)
5. **Interview Service** (`interview-service` &rarr; `interview_db`)
6. **Document Service** (`document-service` &rarr; `document_db`)

The platform implementation provides transactional outbox persistence using `AuditOutboxStore.recordEventIndependent()` (`Propagation.REQUIRES_NEW`), scheduled asynchronous polling via `AuditOutboxRelay`, exponential backoff retry scheduling, dead-letter preservation after 5 dispatch attempts, and central ingestion deduplication on `audit_events.event_id`.

This review evaluates the implementation strictly against source code, database migrations, configuration files, and runtime evidence available in the local Docker development environment.

### Operational Readiness Scorecard
| Operational Dimension | Status | Key Evaluation Findings |
| :--- | :---: | :--- |
| **Outbox Schema & Fields** | **VERIFIED** | Identical table structure across all 6 services. All services use column `next_attempt_at` (none use `next_retry_at`). Column `attempts` functions as a scheduled retry counter. |
| **Outbox State Visibility** | **VERIFIED** | Distinct SQL filters identify pending due, future-scheduled, failed, and delivered records. The schema does not provide a dedicated in-flight state or worker-lease column. |
| **Dead-Letter Handling** | **VERIFIED** | Terminal transition to `status = 'FAILED'` occurs after 5 failed dispatch attempts, preserving payload, timestamps, and error messages for offline inspection. |
| **Central Ingestion Deduplication**| **VERIFIED** | Central `audit_events.event_id` UNIQUE constraint returns idempotent HTTP 200 on replay. Eliminates duplicate committed records, but does not prevent duplicate network HTTP attempts. |
| **Database Indexing** | **VERIFIED** | Partial B-tree indexes `WHERE status = 'PENDING'` support relay queries by avoiding full table scans over delivered records. No `EXPLAIN (ANALYZE, BUFFERS)` benchmarks exist in the repo. |
| **Transaction Boundaries** | **VERIFIED** | Network calls (`auditClient.sendHttp`) execute outside database transactions, reducing connection hold duration. Does not eliminate pool exhaustion under extreme database contention. |
| **Observability Infrastructure** | **PARTIALLY VERIFIED** | **Log-based observability configured & running** (Loki + Alloy + Grafana Dashboard 5). **Metrics-based monitoring NOT IMPLEMENTED** (no Prometheus scraper, no custom Micrometer outbox gauges). |
| **Multi-Replica Claiming** | **PARTIALLY VERIFIED** | 30s visibility lease handles single-worker dispatch. Concurrent multi-replica worker claims lack `SKIP LOCKED`, creating a window for overlapping claims under horizontal scaling. |
| **Outbox Retention & Purge** | **NOT IMPLEMENTED** | Delivered records remain in `audit_outbox` indefinitely (182 total records in Nov 9, 2026 dev snapshot). A 14-day chunked purge policy is proposed but unapproved. |

---

## 2. Six-Service Implementation & Database Comparison

### 2.1. Outbox Schema Comparison Table
**Status: VERIFIED**

Inspection of Flyway database migrations across all six microservices confirms identical column definitions and constraints:

| Service | Migration File | Table Name | Retry Timestamp Column | Status Check Constraint | Partial Due Index Name |
| :--- | :--- | :---: | :---: | :--- | :--- |
| **Job Service** | `V18__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_job_audit_outbox_status` | `idx_job_audit_outbox_due` |
| **Application Service** | `V14__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_audit_outbox_status` | `idx_audit_outbox_due` |
| **Candidate Service** | `V6__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_candidate_audit_outbox_status` | `idx_candidate_audit_outbox_due` |
| **Offer Service** | `V11__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_offer_audit_outbox_status` | `idx_offer_audit_outbox_due` |
| **Interview Service** | `V6__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_interview_audit_outbox_status` | `idx_interview_audit_outbox_due` |
| **Document Service** | `V2__create_audit_outbox.sql` | `audit_outbox` | `next_attempt_at` | `ck_document_audit_outbox_status` | `idx_document_audit_outbox_due` |

### 2.2. Column Names & Data Types
Verified in PostgreSQL `information_schema.columns` across all six databases:
- `id`: `UUID PRIMARY KEY`
- `event_id`: `UUID NOT NULL UNIQUE`
- `tenant_id`: `VARCHAR(100) NOT NULL`
- `action`: `VARCHAR(64) NOT NULL`
- `module`: `VARCHAR(64) NOT NULL`
- `entity_type`: `VARCHAR(64) NOT NULL`
- `entity_id`: `VARCHAR(128)`
- `actor_id`: `INTEGER`
- `actor_name`: `VARCHAR(150)`
- `actor_role`: `VARCHAR(64)`
- `previous_value`: `TEXT`
- `new_value`: `TEXT`
- `reason`: `TEXT`
- `detail`: `TEXT`
- `outcome`: `VARCHAR(32) NOT NULL DEFAULT 'SUCCESS'`
- `source_service`: `VARCHAR(64) NOT NULL`
- `correlation_id`: `VARCHAR(128)`
- `ip_address`: `VARCHAR(45)`
- `user_agent`: `VARCHAR(500)`
- `status`: `VARCHAR(20) NOT NULL DEFAULT 'PENDING'` (Allowed: `'PENDING'`, `'DELIVERED'`, `'FAILED'`)
- `attempts`: `INTEGER NOT NULL DEFAULT 0`
- `next_attempt_at`: `TIMESTAMPTZ NOT NULL`
- `last_error`: `VARCHAR(500)`
- `occurred_at`: `TIMESTAMPTZ NOT NULL`
- `created_at`: `TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP`
- `delivered_at`: `TIMESTAMPTZ`
- `failed_at`: `TIMESTAMPTZ`

> [!IMPORTANT]
> **Column Verification Fact**: The column name in all six schemas is **`next_attempt_at`**. The identifier `next_retry_at` does not exist in any database table or JPA entity.

### 2.3. Attempt Counter Semantics
**Status: VERIFIED**

Source code inspection of `AuditOutboxEvent.java` and `AuditOutboxStore.java` defines the exact lifecycle and semantics of the `attempts` column:
- **Initial Value**: When an event is initially persisted, `attempts = 0`.
- **First-Dispatch Success**: If the relay worker successfully delivers the event on its initial dispatch, `markDelivered()` is invoked. The `attempts` counter **remains `0`**.
- **Delivery Failures (Attempts 1 to 4)**: When a delivery fails, `recordFailure()` evaluates:
  ```java
  if (event.getAttempts() + 1 >= MAX_ATTEMPTS) { // MAX_ATTEMPTS = 5
      event.markFailed("Gave up after " + (event.getAttempts() + 1) + " attempts: " + error, now);
  } else {
      long delaySeconds = (long) Math.min(300, Math.pow(2, event.getAttempts() + 1));
      event.scheduleRetry(error, now.plusSeconds(delaySeconds));
  }
  ```
  `scheduleRetry()` executes `this.attempts++;`. Thus:
  - Failure 1: `scheduleRetry()` increments `attempts` to **1**, delay scheduled for $2^{0+1} = 2\text{s}$.
  - Failure 2: `scheduleRetry()` increments `attempts` to **2**, delay scheduled for $2^{1+1} = 4\text{s}$.
  - Failure 3: `scheduleRetry()` increments `attempts` to **3**, delay scheduled for $2^{2+1} = 8\text{s}$.
  - Failure 4: `scheduleRetry()` increments `attempts` to **4**, delay scheduled for $2^{3+1} = 16\text{s}$.
- **Fifth and Final Failure**: When the 5th dispatch fails, `event.getAttempts() + 1 >= 5` ($4 + 1 \ge 5$) is true. The method calls `markFailed()`, which sets `status = 'FAILED'`, populates `failed_at` and `last_error`, but **does not increment `attempts`**. Therefore, `attempts` **remains `4`** on dead-lettered records.
- **Operational Definition**: The `attempts` column operates as a **scheduled retry counter** (the count of retry schedules performed), not a count of total dispatch executions.

---

## 3. Outbox State Visibility & Query Analysis

### 3.1. Outbox Lifecycle States
**Status: VERIFIED**

The operational states of outbox records must be described using precise terminology reflecting what the schema actually tracks:

1. **Pending and Eligible for Dispatch**:
   - Definition: Events waiting for initial transmission or events whose backoff delay has expired and are due for immediate pickup.
   - Filter: `status = 'PENDING' AND next_attempt_at <= NOW()`
2. **Pending with a Future Dispatch Time**:
   - Definition: Events that cannot be claimed right now. This includes:
     - Events waiting for exponential backoff retry after a transient failure.
     - Events currently claimed by a relay worker under an active 30-second visibility lease.
   - Filter: `status = 'PENDING' AND next_attempt_at > NOW()`
   > [!WARNING]
   > **State Distinction**: The schema does **not** possess an `IN_FLIGHT` status or worker identifier column. Therefore, `status = 'PENDING' AND next_attempt_at > NOW()` cannot distinguish between an event actively undergoing HTTP dispatch and an event sleeping during exponential backoff.
3. **Failed / Dead-Letter Events**:
   - Definition: Events that failed 5 consecutive dispatch attempts and were abandoned by the automatic relay (`attempts = 4`, `failed_at IS NOT NULL`).
   - Filter: `status = 'FAILED'`
4. **Delivered Events**:
   - Definition: Events successfully received and acknowledged by `audit-service`.
   - Filter: `status = 'DELIVERED'`
5. **Overdue / Lagging Pending Events**:
   - Definition: Events that have remained in `PENDING` status longer than expected operational latency thresholds (e.g. > 5 minutes), signaling downstream relay stalls or continuous dispatch failures.
   - Filter: `status = 'PENDING' AND occurred_at < NOW() - INTERVAL '5 minutes'`

### 3.2. Visibility Lease Duration vs. HTTP Timeout
**Status: VERIFIED**

In `AuditOutboxStore.java`, claimed events receive a 30-second visibility lease:
```java
event.setNextAttemptAt(now.plusSeconds(30));
```
In `AuditClient.java`, the HTTP client configuration establishes:
```java
factory.setConnectTimeout(Duration.ofMillis(1000)); // 1.0s connect timeout
factory.setReadTimeout(Duration.ofMillis(2000));    // 2.0s socket read timeout
```
- **Single Event**: Worst-case HTTP timeout is 3.0 seconds (1.0s connect + 2.0s read), well within the 30-second visibility lease window.
- **Batch Processing Risk**: The relay claims up to 20 events per batch (`outboxStore.claimDue(now, 20)`). If `audit-service` suffers severe socket read latency, 20 consecutive socket timeouts (20 &times; 3.0s = 60 seconds) will exceed the 30-second lease of earlier records in the batch.
- **Operational Risk**: If batch processing takes longer than 30 seconds, earlier events in that batch will become visible again before the first worker finishes, enabling a second worker (or subsequent relay tick) to re-claim and re-dispatch them. Central deduplication protects the audit ledger, but duplicate HTTP transmissions will occur.

---

## 4. Dead-Letter Monitoring & Recovery Analysis

### 4.1. Dead-Letter Behavior & Timing
**Status: VERIFIED**

- **Terminal Transition**: When `attempts + 1 >= 5`, `AuditOutboxStore.recordFailure()` calls `event.markFailed(...)`.
- **Fields Preserved**:
  - `status`: transitions to `'FAILED'`.
  - `attempts`: remains `4` (reflecting the 4 retries scheduled prior to the 5th terminal dispatch).
  - `failed_at`: records the timestamp of abandonment.
  - `last_error`: records `"Gave up after 5 attempts: <underlying error message>"`.
  - Full business payload: `action`, `tenant_id`, `entity_type`, `entity_id`, `actor_name`, `reason`, `detail`, `occurred_at` remain intact.
- **Retry Duration Calculation**:
  - Delays between attempts: 2s, 4s, 8s, 16s.
  - Total scheduled backoff delay = $2 + 4 + 8 + 16 = 30\text{ seconds}$.
  - Under a total outage of `audit-service`, total wall-clock elapsed time from first dispatch to terminal `FAILED` status is approximately **35 to 55 seconds** (accounting for 30s backoff, 2s relay scheduling ticks, and network timeouts up to 3s per attempt).
  - Claims of a "5 to 10 minute" retry window are technically inaccurate and refuted by code inspection.
- **Halted Polling**: The relay query (`findDuePending`) explicitly filters on `status = 'PENDING'`, so dead-lettered records are never retried automatically.

### 4.2. Safe Recovery vs. Dangers of Bulk Replay
**Status: VERIFIED**

> [!CAUTION]
> **Prohibition of Indiscriminate Bulk Replay**:
> Running unconstrained bulk updates like `UPDATE audit_outbox SET status = 'PENDING' WHERE status = 'FAILED'` is operationally hazardous:
> 1. If events failed due to an unaddressed root cause (e.g. invalid payload format, downstream database full), all failed records will immediately flood the relay, fail 5 more times, generate hundreds of error log lines, and tie up relay worker threads.
> 2. Replay must be **controlled, single-event or selectively batched**, executed only after root-cause resolution and operator verification.

### 4.3. Standard Single-Event Recovery Principles
**Status: RECOMMENDATION**

The safe, step-by-step procedure requires:
1. **Identify & Preserve Diagnostics**: Isolate the specific dead-letter row (`id`, `event_id`, `action`, `source_service`, `failed_at`, `attempts`, `last_error`).
2. **Schema Limitation Awareness**: The `audit_outbox` schema lacks a separate recovery history or audit tracking table. Any update to `attempts`, `last_error`, or `failed_at` overwrites the original diagnostic failure evidence in the database. Operators must document these values in an incident management ticket before executing any mutation.
3. **Check Central Audit**: Query `audit_db.audit_events WHERE event_id = :event_id`.
4. **Compare Multi-Field Identity**:
   - **Case A (Already Persisted Centrally)**: Verify that `event_id`, `source_service`, `action`, `outcome`, `entity_type`, `entity_id`, and business identifiers match. If they match, the failure was an acknowledgment loss. Reconcile the outbox status to `DELIVERED` conditionally. If identity fields do not match, abort recovery and escalate.
   - **Case B (Missing Centrally)**: The event was never ingested. Resolve downstream connectivity or authentication issues, obtain operational sign-off, record diagnostics in ticket, and reset the single outbox record to `PENDING` conditionally.
5. **Verify**: Inspect affected rows before committing. Confirm the record transitions to `DELIVERED` and exists in `audit_db.audit_events`.

---

## 5. Central Audit Ingestion & Deduplication Analysis

### 5.1. Deduplication Contract
**Status: VERIFIED**

The audit platform provides **at-least-once delivery with central event-ID deduplication**:

In `audit-service` (`AuditController.java`):
```java
@PostMapping("/events")
@PreAuthorize("hasAuthority('SCOPE_audit.events:write')")
public ResponseEntity<ApiResponse<AuditEventResponse>> ingest(
        @Valid @RequestBody AuditEventIngestRequest request,
        @AuthenticationPrincipal ServicePrincipal principal
) {
    try {
        AuditEventResponse response = auditEventService.ingest(request, principal);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.ok(response));
    } catch (DataIntegrityViolationException dive) {
        // Safe duplicate handling on concurrent submissions: return the committed event
        AuditEventResponse existing = auditEventService.getByEventId(request.eventId());
        if (existing != null) {
            return ResponseEntity.ok(ApiResponse.ok(existing)); // Returns HTTP 200 OK
        }
        throw dive;
    }
}
```

### 5.2. Verified Ingestion Characteristics
- **Uniqueness Constraint**: Central table `audit_events` enforces a PostgreSQL unique constraint on `event_id`.
- **Idempotent HTTP Response**: When a duplicate `event_id` is ingested, `audit-service` catches `DataIntegrityViolationException`, retrieves the existing committed record, and returns **HTTP 200 OK** (instead of HTTP 201 Created).
- **Outbox Relay Receipt**: `AuditClient.sendHttp()` treats HTTP 200 OK as a successful transmission (`toBodilessEntity()`), allowing `recordSuccess()` to mark the outbox row as `DELIVERED`.
- **Payload Verification Limitation**: `audit-service` does **not** diff or validate the fields of the re-sent payload against the stored record. It relies strictly on `event_id` identity.
- **Transmissions vs. Records**: This mechanism ensures that duplicate central audit records with the same `event_id` are rejected by the database unique constraint, but it does **not** prevent duplicate HTTP delivery attempts from occurring over the network when visibility leases expire or retries occur.

---

## 6. Observability, Metrics & Alerting Evaluation

### 6.1. Current Observability Infrastructure
**Status: PARTIALLY VERIFIED**

Inspection of `compose.yaml`, `local-dev/docker/alloy/config.alloy`, and service configurations establishes the following operational reality:

| Component | Port | Status Category | Operational Reality in Environment |
| :--- | :---: | :---: | :--- |
| **Grafana** | `3000` | Container Running | Web dashboard UI running; credentials provisioned. |
| **Loki** | `3100` | Container Running | Ingesting stdout logs via Alloy forwarder. |
| **Grafana Alloy** | `3101`, `12345` | Container Running | Scraping container stdout logs; labeling `serviceName` and `level`. |
| **Dashboard 5 (`th-background-relay`)** | `3000` | Configured | Visualizes relay log lines using LogQL regex queries. |
| **Prometheus** | - | **NOT CONFIGURED** | No Prometheus container or scrape jobs exist in `compose.yaml`. |
| **Spring Boot Actuator** | Service Ports | Container Running | `/actuator/health` enabled; `/actuator/metrics` unexposed. |
| **Micrometer Custom Gauges**| - | **NOT IMPLEMENTED** | No outbox gauges or latency timers registered in microservices. |
| **Automated Alerting** | - | **NOT IMPLEMENTED** | No Alertmanager or alert rules configured in Docker dev setup. |

### 6.2. Log-Based Observability via Alloy & Loki
**Status: VERIFIED**

Log aggregation is currently active and verified:
- **Alloy Cardinality Bound**: Alloy enforces exactly two indexed labels: `serviceName` and `level`.
- **Service Name Values**: Allowlisted to platform services (`job-service`, `application-service`, `candidate-service`, `offer-service`, `interview-service`, `document-service`, etc.).
- **Structured Metadata**: High-cardinality diagnostics (`correlationId`, `tenantId`, `userId`, `executionDurationMs`) are captured as non-indexed searchable metadata.
- **Grafana Dashboard 5**: Visualizes relay polling activity and errors using LogQL:
  `{serviceName=~"..."} |~ "(?i)(scheduler|outbox|relay|retry|poll)"`.

### 6.3. Missing Capabilities & Recommended Metric Additions
**Status: RECOMMENDATION**

Current monitoring is strictly **log-based observability**. True metric-based monitoring requires introducing Micrometer instruments and a metrics collector:

| Recommended Metric | Type | Target Threshold / Alert | Severity |
| :--- | :---: | :--- | :---: |
| `audit.outbox.pending.count` | Gauge | `> 100` sustained for 5 minutes | P2 - Warning |
| `audit.outbox.failed.count` | Gauge | `> 0` sustained for 1 minute | P1 - Critical |
| `audit.outbox.oldest.pending.seconds` | Gauge | `> 300` (5 minutes) | P1 - Critical |
| `audit.outbox.relay.dispatched.total` | Counter | Rate drop to 0 during active business hours | P2 - Warning |
| `audit.outbox.relay.delivery.latency` | Timer | p95 latency `> 1000ms` | P2 - Warning |
| `audit.outbox.relay.errors.total` | Counter | `rate(...) > 0.05` (5% error rate) | P1 - Critical |

---

## 7. Outbox Retention & Cleanup Analysis

### 7.1. Current Retention State (Dated Snapshot)
**Status: VERIFIED (Local Docker Dev Snapshot, November 9, 2026)**

Currently, all outbox events marked `DELIVERED` remain indefinitely in their respective databases.
Read-only queries obtained on **November 9, 2026** in the **local Docker development environment** reflect:

| Database | Delivered Count | Failed Count | Pending Count | Total Rows |
| :--- | :---: | :---: | :---: | :---: |
| `job_db` | 15 | 0 | 0 | 15 |
| `application_db` | 99 | 0 | 0 | 99 |
| `candidate_db` | 21 | 0 | 0 | 21 |
| `offer_db` | 21 | 0 | 0 | 21 |
| `interview_db` | 22 | 0 | 0 | 22 |
| `document_db` | 4 | 0 | 0 | 4 |
| **Total Platform** | **182** | **0** | **0** | **182** |

> [!NOTE]
> These counts represent a specific point-in-time development environment snapshot. Production environments or other test runs will show different row counts.

### 7.2. Storage Growth Projections (Hypothetical Scenario Assumptions)
**Status: SIZING MODEL (Not Measured Production Statistics)**

The following calculations represent **hypothetical scenario assumptions** for capacity planning, not measured production metrics:
- *Assumed scenario throughput*: 250,000 events/month per service across 6 services = 1,500,000 events/month.
- *Assumed average row size*: ~1.2 KB (JSON details, error traces, UUIDs).
- *Projected monthly consumption*: ~1.8 GB/month platform-wide under these assumptions.
- *Projected annual uncleaned growth*: ~21.6 GB across databases.
- Table bloat will inflate index sizes on `audit_outbox_pkey` and `audit_outbox_event_id_key`, increase PostgreSQL autovacuum frequency, and expand snapshot backup windows.

### 7.3. Proposed Retention Policy
**Status: RECOMMENDATION (Requires Formal Policy Approval Before Enactment)**

1. **Delivered Records Policy**:
   - Proposed retention window: **14 days**.
   - Justification: `audit_outbox` is an operational staging buffer. The central `audit_db.audit_events` store is the permanent, immutable system of record. A 14-day window provides sufficient buffer for cross-service reconciliation and post-incident investigation.
2. **Failed Records Policy**:
   - **Never delete failed records automatically**.
   - Records with `status = 'FAILED'` must be preserved indefinitely until manually investigated and resolved.
3. **Batch Execution Rule**:
   - Deletions must use bounded chunks (e.g. `LIMIT 1000`) within explicit transactions during off-peak windows to avoid long-lived row locks or WAL replication spikes.
4. **Foreign Key Integrity**:
   - Verified: Zero foreign keys reference `audit_outbox` in any schema. Deletions present no cascading integrity risk.

---

## 8. Multi-Replica Concurrency & Contention Review

### 8.1. Current Worker Claiming Implementation
**Status: PARTIALLY VERIFIED**

In `AuditOutboxStore.java`:
```java
@Transactional(propagation = Propagation.REQUIRES_NEW)
public List<AuditOutboxEvent> claimDue(OffsetDateTime now, int batchSize) {
    List<AuditOutboxEvent> due = repository.findDuePending(now, PageRequest.of(0, batchSize));
    for (AuditOutboxEvent event : due) {
        event.setNextAttemptAt(now.plusSeconds(30));
        repository.save(event);
    }
    return due;
}
```
And in `AuditOutboxRepository.java`:
```java
@Query("SELECT a FROM AuditOutboxEvent a WHERE a.status = 'PENDING' AND a.nextAttemptAt <= :now ORDER BY a.nextAttemptAt ASC")
List<AuditOutboxEvent> findDuePending(@Param("now") OffsetDateTime now, Pageable pageable);
```

### 8.2. Multi-Replica Limitations
**Status: RECOMMENDATION**

- **Absence of `SKIP LOCKED`**: The query `findDuePending` executes a standard `SELECT` without row-level locking.
- **Race Condition Under Pod Scaling**: If multiple container replicas (e.g. 3 pods of `job-service`) execute `claimDue()` concurrently, Pod A and Pod B can select the identical batch of records before Pod A's visibility lease update commits.
- **Idempotency Defense**: Both pods will dispatch the events. Central `audit_events.event_id` uniqueness ensures only one record commits in `audit_db`, and the second receives HTTP 200 OK.
- **Recommended Fix**: Update the JPA query to use native PostgreSQL `SELECT ... FOR UPDATE SKIP LOCKED` so concurrent workers lock and claim disjoint subsets of pending events without contention or duplicate network calls.

---

## 9. Performance, Indexing & Transaction Boundaries

### 9.1. Database Index Evaluation
**Status: VERIFIED**

- All six services define a partial B-tree index:
  ```sql
  CREATE INDEX idx_<service>_audit_outbox_due ON audit_outbox (status, next_attempt_at) WHERE status = 'PENDING';
  ```
- **Operational Assessment**: The partial index covers only rows with `status = 'PENDING'`. Because the vast majority of records transition to `status = 'DELIVERED'`, the partial index remains small, supporting the relay query by avoiding full table scans over delivered historical rows.
- **Empirical Boundary**: No `EXPLAIN (ANALYZE, BUFFERS)` benchmarks or query execution plans exist in the repository. Therefore, claims of "sub-millisecond" query execution are unverified. Query execution times depend on table size, buffer cache hit rates, disk I/O, and concurrent write load.

### 9.2. Transaction Boundaries & Connection Pool Dynamics
**Status: VERIFIED**

- In `AuditOutboxRelay.java`, the HTTP dispatch occurs outside of database transactions:
  ```java
  List<AuditOutboxEvent> batch = outboxStore.claimDue(now, batchSize); // Transaction 1
  for (AuditOutboxEvent event : batch) {
      try {
          auditClient.sendHttp(event); // Network I/O outside DB transaction
          outboxStore.recordSuccess(event.getId(), OffsetDateTime.now()); // Transaction 2
      } catch (Exception e) {
          outboxStore.recordFailure(event.getId(), e.getMessage(), OffsetDateTime.now()); // Transaction 2
      }
  }
  ```
- **Operational Assessment**: Isolating the HTTP network call outside of database transactions ensures that database connections are released while waiting for network responses. This significantly reduces database connection hold time during network latency.
- **Contention Boundary**: Keeping HTTP calls outside DB transactions does not mathematically guarantee that HikariCP connection pool exhaustion is impossible. High database write contention, slow disk I/O, or exhaustion of available connections by primary business transactions can still exhaust the pool.

---

## 10. Service Authentication & Health Check Verification

### 10.1. Service-to-Service Authentication
**Status: VERIFIED**

- **Ingestion Endpoint**: `POST http://audit-service:8092/api/v1/audit/events`
- **Internal Authentication Filter**: `ServiceAuthenticationFilter.java` in `audit-service`.
- **Relay Authentication Header**: The outbox relay (`AuditClient`) authenticates by sending the HTTP header:
  `X-Internal-Service-Key: <secret>`
  where `<secret>` is populated from configuration property `audit.internal-secret` (environment variable `AUDIT_INTERNAL_SECRET`).
- **Source Service Header**: `X-Source-Service` must specify an allowlisted service name (e.g. `job-service`, `offer-service`, etc.).
- **Bearer Token Support**: While `ServiceAuthenticationFilter` also supports Bearer tokens if configured, the microservice `AuditClient` specifically uses the `X-Internal-Service-Key` header mechanism.

### 10.2. Health Check Endpoints & Gateway Routing
**Status: VERIFIED**

- **Actuator Health Endpoints**:
  - `job-service`: `http://localhost:8082/actuator/health`
  - `candidate-service`: `http://localhost:8083/actuator/health`
  - `application-service`: `http://localhost:8084/actuator/health`
  - `document-service`: `http://localhost:8085/actuator/health`
  - `interview-service`: `http://localhost:8086/actuator/health`
  - `offer-service`: `http://localhost:8087/actuator/health`
  - `audit-service`: `http://localhost:8092/actuator/health`
  - `api-gateway`: Management port `http://localhost:8091/actuator/health`
- **Gateway Route Isolation**:
  - The API Gateway (port 8080) **explicitly blocks** `/actuator/**` and `/internal/**`, returning HTTP 404.
  - Operators and monitoring systems must access Actuator health probes directly via container IPs, Kubernetes pod ports, or mapped host ports, never via the public Gateway port 8080.
  - If host port mappings are not exposed in a given deployment environment, operators should use `docker exec <container> curl -fsS http://localhost:<port>/actuator/health` or `kubectl port-forward`.

---

## 11. Prioritized Future Improvements

| Priority | Area | Proposed Improvement | Complexity |
| :--- | :--- | :--- | :---: |
| **P1** | Database Purge | Implement a scheduled, chunked batch cleaner for `DELIVERED` events > 14 days. | Low |
| **P1** | Alerting | Configure Loki/Alertmanager alerts for `status = 'FAILED'` dead-letter occurrences. | Low |
| **P2** | Metrics | Expose custom Micrometer gauges (`pending.count`, `failed.count`, `oldest.seconds`). | Medium |
| **P2** | Concurrency | Refactor `findDuePending` to use PostgreSQL `FOR UPDATE SKIP LOCKED`. | Medium |
| **P3** | Scraper | Provision a Prometheus server instance and enable `/actuator/prometheus` scraping. | Medium |

---

## 12. Final Readiness Conclusion

The Failed Business Audit Events architecture demonstrates **resilient local outbox persistence, safe transaction isolation, and central event-ID deduplication**.

However, **production readiness requires addressing specific operational boundaries**:
1. Implement the proposed 14-day chunked cleanup procedure before tables accumulate high volume.
2. Upgrade worker claiming to `FOR UPDATE SKIP LOCKED` prior to horizontal pod scaling.
3. Establish metric-based alerting on dead-letter transitions and queue staleness.
4. Maintain strict operator runbook compliance: dead-letter recovery must remain single-event and approval-controlled, and automatic bulk replay must be prohibited.
