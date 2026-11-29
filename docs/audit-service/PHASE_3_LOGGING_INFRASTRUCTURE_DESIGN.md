# Phase 3 — Centralized Logging Infrastructure Assessment & Implementation Plan
**Platform:** Talent Hiring Full-Stack Platform (React + Vite Frontend, 10 Java Microservices, 1 Python AI Service)  
**Repository:** `C:\test-67\talenthiring-java`  
**Branch:** `feature/audit-log`  
**Deliverable Document:** `PHASE_3_LOGGING_INFRASTRUCTURE_DESIGN.md`  
**Date:** November 2, 2026 (Final Evidence-Based Engineering Validation)  
**Status:** READ-ONLY ASSESSMENT & ARCHITECTURAL SPECIFICATION (NO CODE/CONFIG MODIFICATIONS APPLIED)

---

## Executive Summary

Phase 2 successfully unified structured JSON logging across all 11 backend microservices (10 Java 21 / Spring Boot 4.1.1 and 1 Python FastAPI 0.115). All backend microservices currently emit single-line, millisecond-accurate ISO-8601 (`Asia/Kolkata`, `+05:30`) JSON records to `stdout` containing canonical `serviceName` attribution, distributed `correlationId`, cryptographically verified `tenantId`, and sanitized payloads.

This finalized Phase 3 design establishes an evidence-based architectural specification covering the **complete application ecosystem**: the **React + Vite browser frontend** and all **11 backend microservices** using **Grafana Alloy**, **Grafana Loki**, and **Grafana**.

### Critical Engineering Boundaries & Rigorous Governance

1. **Deterministic Bounded Loki Labels (Maximum 60 Possible Streams Guaranteed):**
   - The final Loki stream label set is strictly restricted to **exactly two labels**: `serviceName` and `level`.
   - Alloy pipelines explicitly enforce regex allowlists on `serviceName` (12 allowed values) and `level` (5 allowed values).
   - In both `backend_pipeline` and `frontend_pipeline`, an explicit `stage.label_keep { values = ["serviceName", "level"] }` is applied immediately before writing to Loki. This drops every intermediate discovery and scrape label (`container_name`, `stream`, `filename`, `job`, `service_file`, `discovered_service`, etc.), guaranteeing that the maximum possible stream count in Loki cannot exceed $12 \times 5 = 60$.
2. **Explicit Windows Host-Native Log Collection & Container Mount Requirement:**
   - In host-native Windows development (`run-all.bat`), Java services run via `mvnw.cmd spring-boot:run` and Python runs via `python -m app.main`.
   - **Concrete Mount Requirement [IMPLEMENTATION REQUIREMENT]:** Inspection of `compose.yaml` confirms that no bind mount for host log files currently exists. For Alloy to ingest host logs when running inside Docker Compose, `compose.yaml` must be updated during Phase 3 implementation to mount `./local-dev/logs:/var/log/talent-hiring:ro`.
   - Output is mirrored using an explicit PowerShell 5.1-compatible StreamWriter command (clean UTF-8 without BOM):
     `2>&1 | powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$sw = New-Object System.IO.StreamWriter('..\..\local-dev\logs\<serviceName>.log', $true, (New-Object System.Text.UTF8Encoding($false))); $sw.AutoFlush = $true; $input | ForEach-Object { [Console]::WriteLine($_); $sw.WriteLine($_) }; $sw.Close()"`.
   - File attribution is derived via verified regex `(?:.*[\\/])?([a-z-]+)\.log$` from `__path__` in `discovery.relabel`.
3. **Gateway-Authoritative Timestamp Policy & Untrusted Frontend Telemetry:**
   - **Authoritative Ingestion Time:** The browser is an untrusted client environment. `api-gateway` generates the **authoritative entry timestamp** upon receipt from a single captured `Instant.now()`, converting it to Unix nanoseconds for the Loki push envelope. The frontend Alloy pipeline removes `stage.timestamp`, ensuring Loki preserves the gateway's authoritative envelope timestamp without client override. Browser-provided timestamps (`timestamp`) are strictly retained as unindexed structured metadata (`clientEventTimestamp`) and never dictate Loki stream ordering or chunk boundaries.
   - **Gateway Conversion Role [IMPLEMENTATION REQUIREMENT]:** `api-gateway` receives and validates the frontend JSON, enforces a 32 KB payload limit and IP rate limiting, strips credentials, and wraps the event into a standard Loki Push API JSON envelope (`streams: [{ stream: { serviceName: "talent-hiring-frontend", level: ... }, values: [["<gateway-authoritative-nanoseconds>", "<serialized-json>"]] }]`) before dispatching to `http://alloy:3101/loki/api/v1/push`.
4. **Complete Frontend Error Schema with `stackTrace` and `componentStack`:**
   - Both JavaScript runtime exception stacks (`stackTrace`) and React component render hierarchies (`componentStack`) are captured, sanitized, extracted by Alloy, and mapped into `stage.structured_metadata`. Schema, pipeline expressions, dashboards, and Validation Scenario 8 match identically.
5. **Gateway Resilience, Observability & Circuit Resilience:**
   - Asynchronous, non-blocking forwarding to Alloy via a dedicated bounded executor (`corePoolSize=2`, `maxPoolSize=8`, `queueCapacity=500`).
   - Rather than relying on a silent `DiscardPolicy`, the executor is configured with a custom rejection handler (`RejectedExecutionHandler`) that discards queue-overflowed events without blocking caller threads while explicitly incrementing the Micrometer counter `gateway.frontend.logs.dropped_queue_full`.
   - Timeouts are enforced at 3 seconds connect and 5 seconds read.
   - Dropped events and forwarding failures are recorded via independent Micrometer counters (`gateway.frontend.logs.dropped_queue_full`, `gateway.frontend.logs.forwarding_failed`) and logged locally via `ForwarderLogger` without recursive ingestion.
   - Returning HTTP `202 Accepted` represents receipt and validation by the gateway edge; it does **not** guarantee durable persistence to Loki disk.
6. **Loki & Alloy Storage and Component State Persistence:**
   - Loki runs in single-binary mode using schema `v13` with TSDB index and filesystem chunks backed by named volume `loki-data`. Compactor manages 14-day retention.
   - Grafana Alloy persists component scrape offsets, positions, and operational state inside its configured storage path `/var/lib/alloy/data` backed by a dedicated named volume `alloy-data`. File truncation and restart recovery semantics prevent unhandled runaway duplicate ingestion, while avoiding dependency on undocumented internal positions filenames.
7. **Strict Supported Service Attribution (No Gateway Misattribution):**
   - The backend pipeline enforces a strict allowlist matching only the 11 known backend microservices. Any log line or container whose service cannot be verified is routed to a dedicated diagnostic label (`serviceName: "unknown-service"`) or dropped, never falsely attributed to `api-gateway`.

---

## Part 1 — Current-State Findings & Verification

All findings below were established through direct inspection of codebase configuration, source code, and live Docker container execution on November 2, 2026.

### 1.1 Scope of Platform Services (1 Frontend + 11 Backend Services)

| Service Name | Technology Stack | Port | Log Output Sink | Existing Logging Configuration |
|---|---|---|---|---|
| `talent-hiring-frontend` | React 18 / Vite 5 / TailwindCSS | 5173 (Dev) / 8080 (Prod) | Browser `console` | `ErrorBoundary.jsx`, `console.error` (Client-side only) |
| `api-gateway` | Java 21 / Spring Boot 4.1.1 | 8080 (Mgmt: 8091) | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `auth-service` | Java 21 / Spring Boot 4.1.1 | 8081 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `job-service` | Java 21 / Spring Boot 4.1.1 | 8082 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `candidate-service` | Java 21 / Spring Boot 4.1.1 | 8083 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `application-service` | Java 21 / Spring Boot 4.1.1 | 8084 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `document-service` | Java 21 / Spring Boot 4.1.1 | 8085 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `interview-service` | Java 21 / Spring Boot 4.1.1 | 8086 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `offer-service` | Java 21 / Spring Boot 4.1.1 | 8087 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `ai-service` | Python 3.12 / FastAPI 0.115 | 8088 | `stdout` (Console) | `app/core/logging.py` (`StreamHandler`) |
| `notification-service` | Java 21 / Spring Boot 4.1.1 | 8089 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |
| `audit-service` | Java 21 / Spring Boot 4.1.1 | 8092 | `stdout` (Console) | `logback-spring.xml` (`ConsoleAppender`) |

*(Note: Infrastructure containers `discovery-server`, `postgres`, `mailpit`, and `clamav` also run in Compose, but are outside the 11 core business microservices).*

---

### 1.2 Actual Logging Format Across Services

#### A. Java Spring Boot Microservices (10 Services) [VERIFIED]
Configured in `src/main/resources/logback-spring.xml` using `net.logstash.logback.encoder.LoggingEventCompositeJsonEncoder`:
- **Appender:** `ch.qos.logback.core.ConsoleAppender` writing to `System.out`.
- **Timestamp:** Formatted with pattern `yyyy-MM-dd'T'HH:mm:ss.SSSXXX` in timezone `Asia/Kolkata` (e.g. `2026-11-02T16:24:18.182+05:30`).
- **Service Attribution:** Emits canonical `"serviceName"` and retained alias `"service"`.
- **Level:** Emitted as `"level": "INFO"` / `"WARN"` / `"ERROR"` / `"DEBUG"` / `"TRACE"`.
- **Logger & Thread:** Emitted as `"loggerName"` (class FQCN) and `"threadName"` (e.g. `http-nio-8082-exec-1`).
- **MDC Context:** Included via `<mdc/>`: `correlationId`, `tenantId`, `userId`, `userRole`, `httpMethod`, `apiEndpoint`.
- **Exception & Stack Trace:** Formatted by `ShortenedThrowableConverter`: max depth 30 frames, root cause first.
- **Wire Logging Clamps:** Both `org.apache.hc` and `org.springframework.web.client` are pinned to `INFO`.

#### B. Python FastAPI Microservice (`ai-service`) [VERIFIED]
Configured in `services/ai-service/app/core/logging.py` using `StructuredJsonFormatter`:
- **Appender:** `logging.StreamHandler(sys.stdout)`.
- **Timestamp:** Formatted with millisecond ISO-8601 in `+05:30` (Asia/Kolkata).
- **Service Attribution:** Emits `"serviceName": "ai-service"` and `"service": "ai-service"`.
- **Level:** Emitted as `"level": record.levelname`.
- **Context Variables:** Extracted from async contextvars (`correlation_id_ctx`, `tenant_id_ctx`, etc.).
- **Sanitizing Filter:** `SensitiveDataSanitizingFilter` scrubs Bearer tokens, JWTs, and private keys.
- **Uvicorn Access Log Divergence:** Uvicorn emits standard plaintext access logs (`INFO: 127.0.0.1:45060 - "GET /health HTTP/1.1" 200 OK`) to container stdout during healthchecks.

#### C. React + Vite Frontend (`talent-hiring-frontend`) [VERIFIED]
- **Current Behavior:** Errors are caught inside React's `componentDidCatch` in `ErrorBoundary.jsx` and logged via `console.error` or inside `api.js` request failure paths throwing `ApiError`.
- **Missing Telemetry:** No remote HTTP log shipping is currently active. All logs remain ephemeral in user browser devtools.

---

## Part 2 — Technical Specifications & Boundary Governance

### 2.1 Correlation ID Validation & Lifecycle [DESIGN DECISION]

1. **Validation & Format Specification:**
   - In accordance with `api-gateway`'s `CorrelationIdFilter`, client-supplied IDs are validated against:
     ```regex
     ^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$
     ```
   - If an incoming ID is missing, blank, contains whitespace, exceeds 64 characters, or contains control characters (such as CRLF), it is **rejected and replaced with a newly generated UUIDv4**.
   - This prevents header injection, log spoofing, and memory bloat.
2. **Diagnostic Identifier Only:**
   - Correlation IDs are treated strictly as **diagnostic tracing metadata**.
   - They **must never** be used for authentication, authorization, access control, tenant derivation, or auditing signatures.
3. **Frontend Lifecycle Rules:**
   - **API Error Lifecycle:** When an HTTP call fails, the frontend attaches the response's `X-Correlation-Id` (or the client-generated ID passed on the outbound call) **strictly to the error log resulting from that specific API invocation**.
   - **Isolated Browser Runtime Crashes:** Uncaught window errors and React ErrorBoundary crashes that occur independently of an active API failure generate an independent UUIDv4. Unrelated background errors are never associated with stale request IDs.

---

### 2.2 Frontend Identity & Privacy Boundary [DESIGN DECISION]

1. **Zero-Trust Client Identity:**
   - The browser environment is untrusted. Any claims read from `AuthContext` (`tenantId`, `userId`, `userRole`) represent client-side cache and cannot be cryptographically proven by the browser.
   - Frontend logs omit `tenantId` and `userId` by default.
2. **Explicit Client Metadata Segregation:**
   - When captured for localized UI debugging, client identifiers are stored as:
     - `clientReportedTenantId`
     - `clientReportedUserId`
   - These fields are stored strictly as searchable Structured Metadata in Loki. They are **never** indexed as labels, and **never** consumed by backend services for security, authorization, or audit logging.
3. **Frontend In-Browser Sanitization (Defense-in-Depth Layer 1):**
   - The React client strips passwords, Bearer tokens, CSRF tokens, session cookies, Base64 document bytes, and sensitive URL query parameters (e.g. `?token=...`) before logs leave the browser.
   - **Crucial Security Principle:** In-browser sanitization is an untrusted first layer only. Because malicious or compromised clients can bypass frontend code and transmit forged HTTP requests directly to the Gateway, the Gateway must enforce independent server-side validation and sanitization.

---

### 2.2b Gateway-Side Server Validation, Sanitization & Payload Policy [IMPLEMENTATION REQUIREMENT]

When `api-gateway` receives incoming requests at `POST /api/v1/logs/frontend`, it executes strict, independent server-side validation and sanitization before forwarding the event into the internal telemetry stream:

1. **Strict Field Allowlist Enforcement:**
   - Only explicitly declared fields from the approved schema (Section 2.7) are accepted:
     `timestamp`, `serviceName`, `level`, `loggerName`, `message`, `correlationId`, `errorType`, `httpStatus`, `httpMethod`, `apiEndpoint`, `pageUrl`, `executionDurationMs`, `stackTrace`, `componentStack`, `browserInfo`, `clientReportedTenantId`, `clientReportedUserId`.
   - Any unknown, injected, or unapproved JSON keys are stripped or cause immediate request rejection.
2. **Individual Field-Length Clamps & Payload Limits:**
   - Total HTTP request body size is capped at **32 KB** (enforced by Spring's body size limiter).
   - In addition to the total body limit, individual fields are strictly length-clamped to prevent memory exhaustion, log stuffing, or regex denial of service:
     - `message`: Maximum 1,024 characters.
     - `stackTrace`: Maximum 4,096 characters.
     - `componentStack`: Maximum 2,048 characters.
     - `pageUrl` & `apiEndpoint`: Maximum 512 characters.
     - `browserInfo`: Maximum 256 characters.
     - `correlationId`: Maximum 64 characters (matching regex `^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$`).
     - `serviceName`: Fixed strictly to `"talent-hiring-frontend"`.
     - `level`: Must match allowlist `^(INFO|WARN|ERROR|DEBUG|TRACE)$` (defaults to `"ERROR"` if missing or unrecognized).
3. **Server-Side Content Sanitization & Redaction:**
   - All text fields (`message`, `stackTrace`, `componentStack`, `pageUrl`, `apiEndpoint`) pass through a server-side sanitizing regex pattern replacing sensitive patterns with `[REDACTED]`:
     - Bearer tokens: `(?i)Bearer\s+[A-Za-z0-9._~+/-]+=*`
     - JWT tokens: `(?i)ey[A-Za-z0-9-_=]+\.[A-Za-z0-9-_=]+\.?[A-Za-z0-9-_.+/=]*`
     - Passwords / Secrets in query strings or JSON: `(?i)(password|secret|token|apiKey|api_key|client_secret)\s*[:=]\s*["']?[^"'\s&]+`
     - Private key delimiters: `-----BEGIN [A-Z ]+ PRIVATE KEY-----`
     - Sensitive URL parameters: `[?&](token|access_token|password|auth|secret)=[^&\s]+`
     - Personal Identifying Information (PII) patterns: Representative phone/email/resume fragments scrubbed.
4. **Untrusted Identity Isolation & Label Boundary:**
   - Any client-submitted `clientReportedTenantId` and `clientReportedUserId` are treated strictly as untrusted debug strings. They are **never** trusted as authenticated identity, never used for access decisions, and never mapped into Loki stream labels.
   - The only Loki labels produced for frontend logs remain `serviceName="talent-hiring-frontend"` and `level="<level>"`.
5. **Handling of Invalid, Oversized, or Malicious Payloads:**
   - **Oversized Body (> 32 KB):** Rejected immediately with HTTP `413 Payload Too Large`.
   - **Malformed JSON:** Rejected with HTTP `400 Bad Request`.
   - **Valid JSON with Oversized Strings:** Strings are truncated to their maximum permitted length, sanitized, and accepted (HTTP `202 Accepted`).
   - **Invalid Field Types / Formats:** Clamped to safe defaults or nullified, ensuring resilience without breaking client telemetries.

---

### 2.3 Windows Host-Native Backend Log Collection & Workflow [DESIGN DECISION / IMPLEMENTATION REQUIREMENT]

#### Problem Analysis [VERIFIED]
In `run-all.bat`, Java and Python services are launched directly via CMD:
```bat
start "1. Auth Service (:8081)" cmd /k "cd /d "%~dp0services\auth-service" && mvnw.cmd spring-boot:run"
start "9. AI Service (:8088)" cmd /k "cd /d "%~dp0services\ai-service" && python -m app.main"
```
Inspection of `compose.yaml` confirms that **no bind mount for host log files currently exists in the repository**. For Alloy running in Docker to read logs written by native Windows processes, a dedicated host directory and container volume mount must be established.
Furthermore, the actual `run-all.bat` currently in the repository launches services directly to standard console windows without creating a `local-dev\logs` directory or teeing stdout/stderr into files. The PowerShell teeing mechanism specified below represents the verified implementation requirement for Phase 3.

#### Concrete Solution: Directory Creation, Output Redirection & Compose Mount
1. **Directory Creation & Pre-Execution Prerequisite:**
   - The launcher `run-all.bat` must ensure log directory existence before starting any service:
     ```bat
     if not exist "%~dp0local-dev\logs" mkdir "%~dp0local-dev\logs"
     ```
2. **Docker Compose Bind Mount [IMPLEMENTATION REQUIREMENT]:**
   - In `compose.yaml`, the `alloy` service must mount the host directory read-only:
     ```yaml
     alloy:
       volumes:
         - ./local-dev/logs:/var/log/talent-hiring:ro
     ```
   - Because `./` in `compose.yaml` resolves to the repository root `C:\test-67\talenthiring-java`, `./local-dev/logs` resolves accurately on the host.
3. **PowerShell 5.1 UTF-8 Encoding & Process Redirection Specification:**
   - **Verification Scope & Implementation-Stage Runtime Status [UNVERIFIED — RUNTIME VALIDATION REQUIRED]:**
     - Standalone isolated testing verified that Windows PowerShell 5.1.22621.6133 emits a 3-byte BOM (`EF BB BF`) with `Out-File -Encoding utf8`, whereas `.NET System.IO.StreamWriter` initialized with `New-Object System.Text.UTF8Encoding($false)` emits pure UTF-8 without BOM.
     - However, the **complete end-to-end launcher workflow in `run-all.bat` has NOT been verified at runtime**. Quoting interactions between `cmd.exe /k` and `powershell.exe`, directories containing spaces, concurrent stdout/stderr streams across all 11 background CMD windows, process termination signaling (Ctrl+C), and background file locking remain **implementation-stage runtime validation requirements**.
   - To guarantee clean line emission strictly **without BOM** while preserving interactive console visibility, the PowerShell process uses `.NET System.IO.StreamWriter` initialized with `New-Object System.Text.UTF8Encoding($false)`.
   - **Handling of Edge Cases (All 11 Services including Python AI Service):**
     - **Standard Output and Standard Error:** Merged via `2>&1` so crash dumps and unhandled exceptions are captured.
     - **Console Visibility:** Emitted via `[Console]::WriteLine($_)` in real-time.
     - **Append Behavior:** StreamWriter opened with `$append = $true` ensuring process restarts append without truncating history.
     - **Unicode & Non-ASCII:** UTF-8 encoding without BOM cleanly serializes non-ASCII characters without corruption.
     - **Paths Containing Spaces:** Wrapped in double quotes `"%~dp0local-dev\logs\<serviceName>.log"` to ensure robust invocation regardless of checkout path.
     - **Process Exit Codes:** Wrapping CMD commands in parentheses `(mvnw.cmd spring-boot:run)` ensures pipeline execution while maintaining standard child process lifecycle.
   - **Concrete Launcher Invocation Pattern (Java Microservices):**
     ```bat
     start "1. Auth Service (:8081)" cmd /k "cd /d "%~dp0services\auth-service" && (mvnw.cmd spring-boot:run) 2>&1 | powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$sw = New-Object System.IO.StreamWriter('..\..\local-dev\logs\auth-service.log', $true, (New-Object System.Text.UTF8Encoding($false))); $sw.AutoFlush = $true; $input | ForEach-Object { [Console]::WriteLine($_); $sw.WriteLine($_) }; $sw.Close()""
     ```
   - **Concrete Launcher Invocation Pattern (Python FastAPI `ai-service`):**
     ```bat
     start "9. AI Service (:8088)" cmd /k "cd /d "%~dp0services\ai-service" && (python -u -m app.main) 2>&1 | powershell.exe -NoProfile -ExecutionPolicy Bypass -Command "$sw = New-Object System.IO.StreamWriter('..\..\local-dev\logs\ai-service.log', $true, (New-Object System.Text.UTF8Encoding($false))); $sw.AutoFlush = $true; $input | ForEach-Object { [Console]::WriteLine($_); $sw.WriteLine($_) }; $sw.Close()""
     ```
     *(Note: Python uses the `-u` unbuffered flag to ensure immediate stdout flushing to the PowerShell pipe).*
4. **Alloy State Directory, Ingestion Semantics & Delivery Model [DESIGN DECISION]:**
   - **At-Least-Once Delivery Semantics (No Exactly-Once Guarantees):** Log aggregation via Grafana Alloy and Loki provides **at-least-once delivery semantics**. Exactly-once delivery is neither guaranteed nor claimed. During container restarts, network partitions, sudden process termination, or ungraceful shutdown, log tailers may re-read from the last persisted checkpoint, resulting in duplicate entries arriving in Loki. Loki handles duplicate stream/nanosecond pairs, but applications and operators must design queries expecting at-least-once delivery.
   - **Persistent Component State Storage:** Grafana Alloy maintains internal component run data and stream read positions under its configured data directory specified via `--storage.path=/var/lib/alloy/data`. Avoid hardcoding assumptions about internal implementation details or private filenames (e.g. `positions.yaml`); Alloy manages its internal component state layout transparently within this root.
   - **Persistent Docker Volume [IMPLEMENTATION REQUIREMENT]:** In `compose.yaml`, the `alloy` container must mount a dedicated named volume `alloy-data` to `/var/lib/alloy/data`. Without this volume, restarting or recreating the Alloy container discards component state, forcing file-reading components to re-evaluate targets from their default entry point.
   - **Normal Restart vs. Volume Loss Behavior [UNVERIFIED — RUNTIME VALIDATION REQUIRED]:**
     1. *Normal Restart (with `alloy-data` preserved):* Alloy inspects its persisted state in `/var/lib/alloy/data` and resumes tailing active files from the last flushed offset. Small replay windows are possible if lines were processed between disk sync flushes.
     2. *State Volume Loss (`alloy-data` wiped or destroyed):* When component state is lost entirely, Alloy initializes with zero offset history. Depending on configuration (`tail: true` vs. reading from start), either historical lines are replayed from byte 0 (creating duplicates for entries within Loki's ingestion window), or files are tailed from the current end (risking gaps for lines written during downtime). Exact replay and gap characteristics require runtime testing during Phase 3 implementation.
   - **Truncation Behavior:** If a log file is truncated during development (file size < recorded offset), Alloy's tailing mechanism detects truncation, logs an operational event, and resets its read offset.
   - **Concurrency & File Locks:** Because PowerShell opens the file via `.NET StreamWriter` with shared write access, Alloy's read-only file scraper tails the file concurrently without Windows locking errors.

---

### 2.4 Ingestion Paths Across Environments

```
[Path 1: Docker Compose Local Stack]
Browser SPA (http://localhost:8080)
    │
    │ HTTP POST /api/v1/logs/frontend (Same-Origin JSON Event)
    ▼
API Gateway (:8080)
    │
    │ Validates, Rate-Limits, Converts Event -> Loki Push API JSON Envelope
    │ HTTP POST http://alloy:3101/loki/api/v1/push (Internal Docker Network)
    ▼
Grafana Alloy (:3101) ───► Grafana Loki (:3100) ───► Grafana (:3000)

----------------------------------------------------------------------------------

[Path 2: Windows Host-Native Development (run-all.bat)]
A. Host Backend Services ──(PowerShell UTF-8)──► local-dev/logs/*.log
    │
    │ Docker Bind Mount: ./local-dev/logs:/var/log/talent-hiring:ro
    ▼
Grafana Alloy in Docker (loki.source.file) ───► Loki (:3100) ───► Grafana (:3000)

B. Browser SPA (http://localhost:5173 or http://localhost:8080)
    │
    │ HTTP POST /api/v1/logs/frontend (via Gateway Proxy)
    ▼
API Gateway ──(Converts to Loki Push Envelope)──► Alloy (:3101) ──► Loki (:3100)

----------------------------------------------------------------------------------

[Path 3: Production Deployment]
Internet Browser Clients
    │
    │ HTTPS POST /api/v1/logs/frontend (Same-Origin Domain)
    ▼
Edge API Gateway / Reverse Proxy
    │ - Max 32 KB, Rate-Limited, Credential-Stripped
    │ - Wraps into Loki Push API Envelope
    │ - Internal Docker / Private Network Only
    ▼
Grafana Alloy (Internal :3101) ───► Grafana Loki (Internal :3100)
(Neither Alloy nor Loki is publicly reachable)
```

---

### 2.5 API Gateway Ingestion Route, Loki Push Conversion & Timestamp Policy [IMPLEMENTATION REQUIREMENT]

The endpoint `POST /api/v1/logs/frontend` is formally designated as **new Phase 3 implementation work** in `api-gateway`:

1. **Frontend Event JSON vs. Loki Push Envelope Conversion:**
   - **Frontend Event (Browser Output):** The browser creates a lightweight JSON event:
     ```json
     {
       "timestamp": "2026-11-02T16:48:32.104+05:30",
       "serviceName": "talent-hiring-frontend",
       "level": "ERROR",
       "loggerName": "React.ErrorBoundary",
       "message": "Application View Error: Cannot read properties of undefined (reading 'map')",
       "correlationId": "4a2b9f78-6512-4d1a-9f5b-1c3e7284b901",
       "errorType": "RUNTIME_ERROR",
       "pageUrl": "/jobs",
       "stackTrace": "TypeError: Cannot read properties of undefined...",
       "componentStack": "\n    at JobList (JobList.jsx:12:3)...",
       "browserInfo": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0"
     }
     ```
   - **Gateway-Authoritative Timestamp Policy [DESIGN DECISION]:**
     - The browser environment is untrusted. Client clocks may be skewed, manipulated, set to invalid past/future years, or missing entirely.
     - **Authoritative Stream Timestamp:** To guarantee reliable ordering in Loki and avoid rejection under Loki's `reject_old_samples_max_age` (7 days) or `creation_grace_period` (10 minutes), the **API Gateway generates the authoritative nanosecond timestamp upon receipt**.
     - **Single-Instant Capture Implementation:** The calculation must capture a single `Instant` instance server-side (never multiple calls to `Instant.now()`), and note that system wall-clock timestamps represent receipt time and do not guarantee strictly monotonic ordering across concurrent threads:
       ```java
       Instant receivedAt = Instant.now();
       long timestampNanos = receivedAt.getEpochSecond() * 1_000_000_000L + receivedAt.getNano();
       ```
       *(e.g., at receipt time `2026-11-02T16:48:32.104+05:30`, the gateway calculates authoritative Unix nanoseconds `1793618312104000000`)*.
     - **Preservation of Client Time:** The browser's client-reported timestamp (`2026-11-02T16:48:32.104+05:30`) is preserved strictly inside the JSON body payload as `clientEventTimestamp` (extracted into unindexed structured metadata) for debugging UI lag, but it **never dictates Loki stream ordering**.
   - **Gateway Conversion Responsibility:** `api-gateway` wraps the serialized event into the exact Loki Push API format:
     ```json
     {
       "streams": [
         {
           "stream": {
             "serviceName": "talent-hiring-frontend",
             "level": "ERROR"
           },
           "values": [
             [
               "1793618312104000000",
               "{\"timestamp\":\"2026-11-02T16:48:32.104+05:30\",\"clientEventTimestamp\":\"2026-11-02T16:48:32.104+05:30\",\"serviceName\":\"talent-hiring-frontend\",\"level\":\"ERROR\",\"loggerName\":\"React.ErrorBoundary\",\"message\":\"Application View Error: Cannot read properties of undefined (reading 'map')\",\"correlationId\":\"4a2b9f78-6512-4d1a-9f5b-1c3e7284b901\",\"errorType\":\"RUNTIME_ERROR\",\"pageUrl\":\"/jobs\",\"stackTrace\":\"TypeError: Cannot read properties of undefined...\",\"componentStack\":\"\\n    at JobList (JobList.jsx:12:3)...\",\"browserInfo\":\"Mozilla/5.0...\"}"
             ]
           ]
         }
       ]
     }
     ```
   - `api-gateway` dispatches this payload via an internal HTTP POST to `http://alloy:3101/loki/api/v1/push`.
2. **Direct Browser-to-Alloy CORS Limitation & Gateway Recommendation [DESIGN DECISION]:**
   - Direct browser calls to Alloy (`http://127.0.0.1:3101`) require handling CORS preflight (`OPTIONS`), Origin allowlisting, and custom JSON body formats. Because Alloy's `loki.source.api` is an internal telemetry endpoint that expects raw Loki Push buffers, routing browser telemetry directly to Alloy is classified as **UNVERIFIED — RUNTIME VALIDATION REQUIRED**.
   - **Recommended Standard:** The frontend posts to `/api/v1/logs/frontend` through the gateway across all environments (Vite dev server proxies `/api` to `:8080`, and production serves from `:8080`). This eliminates CORS preflight overhead and provides consistent security enforcement.
3. **Trusted Client IP Handling for Rate Limiting [VERIFIED]:**
   - In `api-gateway`, `ClientAddressForwardingFilter.java` and `application.yaml` explicitly configure `server.forward-headers-strategy: none`.
   - The gateway rate limiter strictly uses `request.getRemoteAddr()` (the direct TCP peer).
   - In production behind an enterprise proxy/ALB, trusted CIDR ranges must be configured in Tomcat's `RemoteIpValve` before `X-Forwarded-For` can be trusted. Spoofed forwarding headers from untrusted sources are discarded.
4. **Gateway Forwarding Model, Bounded Queue & Dropped-Event Visibility [DESIGN DECISION]:**
   - **Dedicated Asynchronous Threadpool:** Telemetry forwarding runs on a dedicated bounded executor (`ThreadPoolTaskExecutor` bean named `frontendLogForwarderExecutor` with `corePoolSize=2`, `maxPoolSize=8`, and `queueCapacity=500`).
   - **Custom Rejection Handler for Queue Saturation (Explicit Instrumentation):** Rather than using a plain uninstrumented `ThreadPoolExecutor.DiscardPolicy`, the executor is configured with a custom `RejectedExecutionHandler`:
     ```java
     executor.setRejectedExecutionHandler((runnable, exec) -> {
         meterRegistry.counter("gateway.frontend.logs.dropped_queue_full").increment();
         // Fail-silent: task is discarded without throwing RejectedExecutionException,
         // ensuring the client request is never blocked or failed.
     });
     ```
   - **Non-Blocking Decoupling:** Main request threads handling general API calls and business logic are completely isolated from log shipping queues.
   - **Timeouts:** Connection timeout is set to 3 seconds; read/response timeout is set to 5 seconds.
   - **Dropped-Event & Failure Visibility (Observable Without Recursion):**
     - When the bounded queue is full, or when Alloy returns an error/times out, silent loss is prevented by exposing dedicated Micrometer metrics:
       - `gateway.frontend.logs.received` (Counter: total incoming browser log requests)
       - `gateway.frontend.logs.forwarded` (Counter: successfully dispatched to Alloy)
       - `gateway.frontend.logs.dropped_queue_full` (Counter: discarded due to saturated queue)
       - `gateway.frontend.logs.forwarding_failed` (Counter: network failures, timeouts, 5xx from Alloy)
     - Forwarding failures emit a rate-throttled local warning log strictly through a dedicated logger `com.handigital.talenthiring.apigateway.logging.ForwarderLogger`. This logger outputs solely to standard gateway console/file and is **never** piped back into the frontend logging HTTP intake, preventing recursive logging storms.
   - **Response Semantics:** Returning HTTP `202 Accepted` means the event was received and syntactically validated by the gateway edge; it does **not** guarantee persistent write to Loki disk.
   - **Fail-Silent Guarantee:** If Alloy is unreachable or degraded, the client still receives HTTP `202 Accepted`. User workflows and browser interactions are never interrupted by telemetry failures.

---

### 2.6 HTTP Failure Classification & Security Exclusion

| Status Code / Scenario | Classification | Frontend Log Action | Rationale |
|---|---|---|---|
| **HTTP 5xx (500, 502, 503, 504)** | Server / Gateway Error | **LOG as `ERROR`** | Critical operational defect requiring backend engineering investigation. Captures `correlationId` and `executionDurationMs`. |
| **HTTP 401 Unauthorized** | Routine Session Expiry | **IGNORE / DO NOT LOG** | Handled natively by silent token refresh (`tryRefresh()`) or redirect to `/login`. |
| **HTTP 403 Forbidden** | Access Control / Security | **IGNORE in App Log** | Security event. Captured authoritatively on the server by `auth-service`'s `SecurityEventLogger`. |
| **HTTP 400 / 422 Validation Error** | Client Form Input Error | **IGNORE in App Log** | Expected user input error (e.g. invalid phone format). Omits user form values to preserve privacy. |
| **HTTP 404 on API Routes** | Missing Route / Resource | **LOG as `WARN`** | Indicates frontend/backend contract mismatch or broken resource link. |
| **HTTP 404 on Assets / Navigation** | Static Resource / SPA | **IGNORE in App Log** | Normal navigation or browser favicon probing. |
| **Network Drop / Connection Refused** | Network Failure | **LOG as `ERROR`** | Genuine network interruption or gateway unreachable (`errorType: "NETWORK_ERROR"`, `httpStatus: null`). |

---

### 2.7 Complete Frontend Error Schema with `componentStack`

```json
{
  "timestamp": "2026-11-02T16:48:32.104+05:30",
  "serviceName": "talent-hiring-frontend",
  "level": "ERROR",
  "loggerName": "React.ErrorBoundary",
  "message": "Application View Error: Cannot read properties of undefined (reading 'map')",
  "correlationId": "4a2b9f78-6512-4d1a-9f5b-1c3e7284b901",
  "errorType": "RUNTIME_ERROR",
  "httpStatus": null,
  "httpMethod": null,
  "apiEndpoint": null,
  "pageUrl": "/jobs",
  "executionDurationMs": null,
  "stackTrace": "TypeError: Cannot read properties of undefined (reading 'map')\n    at JobList (JobList.jsx:45:21)...",
  "componentStack": "\n    at JobList (JobList.jsx:12:3)\n    at div\n    at Dashboard (Dashboard.jsx:88:5)",
  "browserInfo": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/120.0.0.0",
  "clientReportedTenantId": null,
  "clientReportedUserId": null
}
```

#### Field Specification

| Field Name | Type | Presence | Description |
|---|---|---|---|
| `timestamp` | String | Mandatory | ISO-8601 with millisecond precision in Asia/Kolkata (`YYYY-MM-DDTHH:mm:ss.SSS+05:30`). |
| `serviceName` | String | Mandatory | Canonical identifier: `"talent-hiring-frontend"`. |
| `level` | String | Mandatory | Standardized severity: `"INFO"`, `"WARN"`, `"ERROR"`, `"DEBUG"`, `"TRACE"`. |
| `loggerName` | String | Mandatory | Component origin (e.g. `"React.ErrorBoundary"`, `"api.client"`, `"window.onerror"`). |
| `message` | String | Mandatory | Sanitized descriptive error message. |
| `correlationId` | String | Optional | Distributed request UUID or isolated client error UUID. |
| `errorType` | String | Optional | `"HTTP_ERROR"`, `"NETWORK_ERROR"`, `"RUNTIME_ERROR"`. |
| `httpStatus` | Number | Optional | HTTP status code (set only when an HTTP response was received; `null` on network drops). |
| `httpMethod` | String | Optional | HTTP method for API requests (`GET`, `POST`, `PUT`, `DELETE`). |
| `apiEndpoint` | String | Optional | Standardized API URI path (e.g. `"/api/v1/jobs"`). |
| `pageUrl` | String | Optional | Standardized browser route path (e.g. `"/jobs"`), sanitized of query secrets. |
| `executionDurationMs`| Number | Optional | Elapsed request duration in milliseconds. |
| `stackTrace` | String | Optional | JavaScript runtime exception stack trace. |
| `componentStack` | String | Optional | React component hierarchy stack from `errorInfo.componentStack`. |
| `browserInfo` | String | Optional | Browser user agent summary. |
| `clientReportedTenantId` | String | Optional | Untrusted client tenant ID (if authenticated). |
| `clientReportedUserId` | String | Optional | Untrusted client user ID (if authenticated). |

---

## Part 3 — Complete Loki 3.x Storage & Compactor Specification

```yaml
auth_enabled: false

server:
  http_listen_port: 3100
  grpc_listen_port: 9096
  log_level: info

common:
  instance_addr: 127.0.0.1
  path_prefix: /loki
  storage:
    filesystem:
      chunks_directory: /loki/chunks
      rules_directory: /loki/rules
  replication_factor: 1
  ring:
    kvstore:
      store: inmemory

schema_config:
  configs:
    - from: 2026-11-01
      store: tsdb
      object_store: filesystem
      schema: v13
      index:
        prefix: index_
        period: 24h

limits_config:
  # Native support for non-indexed Structured Metadata (Loki 3.x)
  allow_structured_metadata: true
  reject_old_samples: true
  reject_old_samples_max_age: 168h # 7 days max past timestamp
  creation_grace_period: 10m
  ingestion_rate_mb: 16
  ingestion_burst_size_mb: 32
  max_entries_limit_per_query: 5000
  max_query_length: 721h
  retention_period: 336h # 14 days retention

compactor:
  working_directory: /loki/compactor
  compactor_ring:
    kvstore:
      store: inmemory
  retention_enabled: true
  retention_delete_delay: 2h
  delete_request_store: filesystem
```

### Storage & Persistence Verification
- **Schema v13 + TSDB Index:** Verified as the standard schema for Loki 3.x supporting Structured Metadata on local filesystem object stores.
- **Persistent Volume (`loki-data`):** Chunks, TSDB index tables, and compactor state reside under `/loki`. Restarting Loki containers preserves all historical data intact.

---

## Part 4 — Docker Discovery, Security Architecture & Complete Compose Specification

### 4.1 Docker Discovery Socket Access & Security Boundaries [DESIGN DECISION]

The proposed Alloy configuration includes Docker log discovery via `unix:///var/run/docker.sock` for containerized environments. However, direct Docker socket access involves critical architectural trade-offs:

1. **Why Docker Socket Access is Required for `discovery.docker`:**
   - The Alloy component `discovery.docker` queries the Docker Engine API over Unix socket or TCP to list running containers, inspect container labels, read container names, and attach stream followers via `loki.source.docker`.
   - Without socket access, `discovery.docker` fails immediately upon initialization with a connection error.
2. **Host-to-Container Socket Mount Requirement:**
   - In standard Docker Compose, mounting the engine socket requires:
     ```yaml
     volumes:
       - /var/run/docker.sock:/var/run/docker.sock:ro
     ```
3. **Security Implications & Privilege Escalation:**
   - **Root-Equivalent Control:** Access to the Docker socket effectively provides unrestricted administrative control over the host Docker daemon.
   - **ReadOnly (`:ro`) Fallacy:** A read-only mount on `/var/run/docker.sock` does **not** restrict Docker API operations. Because Docker API requests are HTTP requests transported over the Unix socket stream, any process with read/write access to the stream can issue `POST /containers/create` or `POST /exec` requests. Even under `:ro`, Unix socket semantics in Linux permit bidirectional stream communication, allowing container escape or host filesystem mounting unless blocked by an API-aware proxy or kernel security modules (SELinux/AppArmor).
4. **Alternative 1: Restricted Docker Socket Proxy (Recommended for Production / Staging):**
   - Use an intermediate security proxy such as `tecnativa/docker-socket-proxy`:
     ```yaml
     docker-proxy:
       image: tecnativa/docker-socket-proxy:latest
       environment:
         - CONTAINERS=1   # Allow GET /containers/json (listing)
         - EVENTS=1       # Allow GET /events (streaming state changes)
         - POST=0         # Deny all POST requests (cannot start/stop/create containers)
         - BUILD=0
         - EXEC=0
       volumes:
         - /var/run/docker.sock:/var/run/docker.sock:ro
       networks:
         - telemetry
     ```
   - In Alloy, `host` is configured as `host = "tcp://docker-proxy:2375"`.
   - **Permission & Socket Capabilities Verification [UNVERIFIED — RUNTIME VALIDATION REQUIRED]:** Note that `discovery.docker` requires listing containers and reading container inspect labels (`CONTAINERS=1`, `EVENTS=1`). If `loki.source.docker` is also used to stream container stdout logs directly via the Docker API (`GET /containers/{id}/logs`), the socket-proxy must also allow log endpoints. If only metadata discovery is permitted while log reading is blocked by proxy rules, container log streaming will fail. Verifying exact endpoint permissions against `tecnativa/docker-socket-proxy` requires runtime testing.
5. **Alternative 2: Pure File-Based Log Collection (Eliminating Socket Mount Entirely):**
   - In environments where granting socket access is prohibited by security policy, Docker container stdout/stderr can be configured with the `json-file` or `local` logging driver, and Alloy can scrape container logs directly from `/var/lib/docker/containers/*/*.log` or via file-based logging mounts.
   - For host-native development (`run-all.bat`), file-based collection is already the active standard, completely bypassing the Docker socket.
6. **Selected Project Recommendation:**
   - **Local Compose Development:** Mount `/var/run/docker.sock:/var/run/docker.sock:ro` with documented awareness of developer machine boundary limitations, OR utilize file-based collection.
   - **Production / Shared Environments:** Enforce Docker Socket Proxy with verified log-read permissions or agentless cloud log aggregation.

---

### 4.2 Complete Docker Compose Architecture (Phase 3 Integration Plan)

Inspection of the actual repository `compose.yaml` confirms that `alloy`, `loki`, and `grafana` services **do not exist today**. They are planned implementation deliverables for Phase 3. The exact configuration specification is detailed below:

> [!WARNING]
> **Container Health Checks & Tool Dependencies [UNVERIFIED — RUNTIME VALIDATION REQUIRED]:**
> The health check definitions below use `wget -q --spider`. While official Alpine-based images include `wget` via BusyBox, distroless, minimal Debian/Ubuntu, or newer scratch variants of Grafana, Loki, or Alloy may not ship `wget` or `curl`. During Phase 3 implementation, container binary availability must be verified, or native binary health commands (e.g. `alloy --version` or dedicated health CLI) must be substituted.
>
> **Grafana Security & Credentials Policy:**
> For local development convenience, `GF_SECURITY_ADMIN_PASSWORD` is parameterized via `${GRAFANA_ADMIN_PASSWORD}`. In shared or production environments, default credentials must never be committed or permitted; strong unique secrets must be supplied via Docker secrets or `.env` files.

```yaml
# ==============================================================================
# Phase 3 Centralized Telemetry Additions for compose.yaml
# ==============================================================================

services:

  # --- Telemetry Infrastructure -----------------------------------------------

  loki:
    image: ${LOKI_IMAGE:-grafana/loki:3.0.0}
    restart: unless-stopped
    command: ["-config.file=/etc/loki/loki-config.yaml"]
    volumes:
      - ./local-dev/docker/loki/loki-config.yaml:/etc/loki/loki-config.yaml:ro
      - loki-data:/loki
    networks:
      backend:
        ipv4_address: ${LOKI_INTERNAL_IP:-10.213.80.30}
    expose:
      - "3100"
    healthcheck:
      test: ["CMD-SHELL", "wget -q --spider http://127.0.0.1:3100/ready || exit 1"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 20s

  alloy:
    image: ${ALLOY_IMAGE:-grafana/alloy:v1.5.1}
    restart: unless-stopped
    command:
      - run
      - --server.http.listen-addr=0.0.0.0:12345
      - --storage.path=/var/lib/alloy/data
      - /etc/alloy/config.alloy
    depends_on:
      loki:
        condition: service_healthy
    volumes:
      - ./local-dev/docker/alloy/config.alloy:/etc/alloy/config.alloy:ro
      - ./local-dev/logs:/var/log/talent-hiring:ro
      - alloy-data:/var/lib/alloy/data
      - /var/run/docker.sock:/var/run/docker.sock:ro
    networks:
      backend:
        ipv4_address: ${ALLOY_INTERNAL_IP:-10.213.80.31}
    expose:
      - "3101"   # loki.source.api receiver (reached only by api-gateway)
      - "12345"  # Alloy internal UI / health
    healthcheck:
      test: ["CMD-SHELL", "wget -q --spider http://127.0.0.1:12345/-/ready || exit 1"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 15s

  grafana:
    image: ${GRAFANA_IMAGE:-grafana/grafana:11.3.0}
    restart: unless-stopped
    depends_on:
      loki:
        condition: service_healthy
    environment:
      - GF_SECURITY_ADMIN_USER=${GRAFANA_ADMIN_USER:-admin}
      - GF_SECURITY_ADMIN_PASSWORD=${GRAFANA_ADMIN_PASSWORD}
      - GF_USERS_ALLOW_SIGN_UP=false
    volumes:
      - grafana-data:/var/lib/grafana
      - ./local-dev/docker/grafana/provisioning:/etc/grafana/provisioning:ro
    networks:
      backend:
    ports:
      # Grafana web UI exposed to developer host browser
      - "${GRAFANA_BIND_ADDRESS:-127.0.0.1}:${GRAFANA_HTTP_PORT:-3000}:3000"
    healthcheck:
      test: ["CMD-SHELL", "wget -q --spider http://127.0.0.1:3000/api/health || exit 1"]
      interval: 10s
      timeout: 5s
      retries: 5
      start_period: 20s

volumes:
  loki-data:     # Persistent storage for chunks, TSDB index, compactor
  alloy-data:    # Persistent storage for Alloy component run state and scrape offsets
  grafana-data:  # Persistent storage for Grafana user prefs & sessions
```

#### Distinctions Across System Execution Modalities
1. **Docker Compose Services:** `loki`, `alloy`, `grafana` execute as managed containers on the `backend` Docker network. Neither Loki nor Alloy exposes public ports to the host interface; communication from `api-gateway` happens over internal Docker DNS (`http://alloy:3101`).
2. **Windows Host-Native Services (`run-all.bat`):** Services run outside Docker as Windows processes, emitting clean UTF-8 logs to `local-dev\logs\*.log`. Alloy mounts this directory via `./local-dev/logs:/var/log/talent-hiring:ro` and scrapes it continuously.
3. **Browser Frontend Logging:** The React SPA in the browser makes standard HTTP `POST /api/v1/logs/frontend` calls to the Gateway. It never connects directly to Docker or Alloy ports.
4. **Docker Container Stdout Scrape:** When microservices run as Docker containers in Compose, `discovery.docker` and `loki.source.docker` tail container stdout streams directly via the socket/proxy.

---

## Part 5 — Explicit Alloy Label Allowlists & Pipeline Specification

To mathematically guarantee the bound of a maximum of 60 possible streams ($12 \text{ services} \times 5 \text{ levels} = 60$), the Alloy pipeline explicitly validates and clamps labels against strict allowlists and strips all intermediate labels using `stage.label_keep`.

```alloy
// --- 1. Backend Ingestion: Docker Container Logs ---
discovery.docker "talent_containers" {
  host = "unix:///var/run/docker.sock"
}

discovery.relabel "backend_containers" {
  targets = discovery.docker.talent_containers.targets

  rule {
    source_labels = ["__meta_docker_container_name"]
    regex         = "/talent-hiring-(.*)-1"
    target_label  = "container_name"
  }

  // Filter strictly to the 11 backend microservices
  rule {
    source_labels = ["container_name"]
    regex         = "api-gateway|auth-service|job-service|candidate-service|application-service|document-service|interview-service|offer-service|notification-service|audit-service|ai-service"
    action        = "keep"
  }
}

loki.source.docker "backend_logs" {
  host          = "unix:///var/run/docker.sock"
  targets       = discovery.relabel.backend_containers.output
  forward_to    = [loki.process.backend_pipeline.receiver]
  relabel_rules = discovery.relabel.backend_containers.rules
}

// --- 2. Host Backend Ingestion: Windows Log Files (Optional Host Runner) ---
local.file_match "host_logs" {
  path_targets = [{
    __path__ = "/var/log/talent-hiring/*.log",
  }]
}

discovery.relabel "host_file_relabel" {
  targets = local.file_match.host_logs.targets

  // Extract service name from filename (e.g. /var/log/talent-hiring/job-service.log -> job-service)
  // Verified Regex: matches all 11 backend service names across bare filenames, Windows paths, and full Linux paths
  rule {
    source_labels = ["__path__"]
    regex         = "(?:.*[\\/])?([a-z-]+)\\.log$"
    target_label  = "discovered_service"
  }
}

loki.source.file "host_log_files" {
  targets       = discovery.relabel.host_file_relabel.output
  forward_to    = [loki.process.backend_pipeline.receiver]
  relabel_rules = discovery.relabel.host_file_relabel.rules
}

// --- 3. Frontend Ingestion: HTTP Receiver ---
loki.source.api "frontend_receiver" {
  http {
    listen_address = "0.0.0.0"
    listen_port    = 3101
  }
  forward_to = [loki.process.frontend_pipeline.receiver]
}

// --- 4. Backend Processing Pipeline ---
loki.process "backend_pipeline" {
  forward_to = [loki.write.local_loki.receiver]

  // Parse JSON log lines
  stage.json {
    expressions = {
      extracted_ts      = "timestamp",
      extracted_service = "serviceName",
      extracted_level   = "level",
      extracted_logger  = "loggerName",
      extracted_thread  = "threadName",
      extracted_msg     = "message",
      extracted_cid     = "correlationId",
      extracted_tid     = "tenantId",
      extracted_uid     = "userId",
      extracted_role    = "userRole",
      extracted_method  = "httpMethod",
      extracted_path    = "apiEndpoint",
      extracted_dur     = "executionDurationMs",
      extracted_trace   = "stackTrace"
    }
  }

  // Fallback regex for non-JSON lines (e.g. Uvicorn raw access logs in ai-service)
  stage.regex {
    expression = "^(?P<raw_level>[A-Z]+):\\s+(?P<raw_msg>.*)$"
  }

  // Candidate service attribution: extracted JSON -> container_name -> discovered_service -> "unknown-service"
  stage.template {
    source   = "raw_service"
    template = "{{ if .extracted_service }}{{ .extracted_service }}{{ else }}{{ if .container_name }}{{ .container_name }}{{ else }}{{ if .discovered_service }}{{ .discovered_service }}{{ else }}unknown-service{{ end }}{{ end }}{{ end }}"
  }

  // Determine candidate level: extracted_level -> raw_level -> "INFO"
  stage.template {
    source   = "raw_level_val"
    template = "{{ if .extracted_level }}{{ .extracted_level }}{{ else }}{{ if .raw_level }}{{ .raw_level }}{{ else }}INFO{{ end }}{{ end }}"
  }

  // STRICT ALLOWLIST ENFORCEMENT: serviceName (11 Backend Services)
  // Any source that does not match one of the 11 supported backend services is routed to "unknown-service",
  // completely preventing silent misattribution of unknown sources to "api-gateway".
  stage.template {
    source   = "serviceName"
    template = "{{ if regexMatch \"^(api-gateway|auth-service|job-service|candidate-service|application-service|document-service|interview-service|offer-service|notification-service|audit-service|ai-service)$\" .raw_service }}{{ .raw_service }}{{ else }}unknown-service{{ end }}"
  }

  // Drop unknown sources to strictly protect Loki stream cardinality and data integrity
  stage.drop {
    source = "serviceName"
    value  = "unknown-service"
  }

  // STRICT ALLOWLIST ENFORCEMENT: level (5 Levels)
  stage.template {
    source   = "level"
    template = "{{ if regexMatch \"^(INFO|WARN|ERROR|DEBUG|TRACE)$\" .raw_level_val }}{{ .raw_level_val }}{{ else }}INFO{{ end }}"
  }

  // Set bounded labels
  stage.labels {
    values = {
      serviceName = "serviceName",
      level       = "level"
    }
  }

  // ABSOLUTE LABEL ALLOWLIST: Retain ONLY serviceName and level
  stage.label_keep {
    values = ["serviceName", "level"]
  }

  // Structured Metadata: non-indexed diagnostic fields
  stage.structured_metadata {
    values = {
      correlationId       = "extracted_cid",
      tenantId            = "extracted_tid",
      userId              = "extracted_uid",
      userRole            = "extracted_role",
      httpMethod          = "extracted_method",
      apiEndpoint         = "extracted_path",
      executionDurationMs = "extracted_dur",
      loggerName          = "extracted_logger",
      threadName          = "extracted_thread"
    }
  }

  stage.timestamp {
    source = "extracted_ts"
    format = "2006-01-02T15:04:05.000-07:00"
  }
}

// --- 5. Frontend Processing Pipeline ---
loki.process "frontend_pipeline" {
  forward_to = [loki.write.local_loki.receiver]

  stage.json {
    expressions = {
      extracted_ts         = "timestamp",
      extracted_level      = "level",
      extracted_logger     = "loggerName",
      extracted_msg        = "message",
      extracted_cid        = "correlationId",
      extracted_type       = "errorType",
      extracted_status     = "httpStatus",
      extracted_method     = "httpMethod",
      extracted_path       = "apiEndpoint",
      extracted_page       = "pageUrl",
      extracted_dur        = "executionDurationMs",
      extracted_trace      = "stackTrace",
      extracted_comp_stack = "componentStack",
      extracted_ua         = "browserInfo",
      extracted_client_ts  = "clientEventTimestamp",
      extracted_client_tid = "clientReportedTenantId",
      extracted_client_uid = "clientReportedUserId"
    }
  }

  // STRICT ALLOWLIST ENFORCEMENT: serviceName (Fixed to frontend)
  stage.template {
    source   = "serviceName"
    template = "talent-hiring-frontend"
  }

  // STRICT ALLOWLIST ENFORCEMENT: level (Clamped to 5 levels)
  stage.template {
    source   = "level"
    template = "{{ if regexMatch \"^(INFO|WARN|ERROR|DEBUG|TRACE)$\" .extracted_level }}{{ .extracted_level }}{{ else }}ERROR{{ end }}"
  }

  stage.labels {
    values = {
      serviceName = "serviceName",
      level       = "level"
    }
  }

  // ABSOLUTE LABEL ALLOWLIST: Retain ONLY serviceName and level
  stage.label_keep {
    values = ["serviceName", "level"]
  }

  // Structured Metadata: non-indexed searchable fields (including stackTrace, componentStack, clientEventTimestamp)
  stage.structured_metadata {
    values = {
      correlationId          = "extracted_cid",
      errorType              = "extracted_type",
      httpStatus             = "extracted_status",
      httpMethod             = "extracted_method",
      apiEndpoint            = "extracted_path",
      pageUrl                = "extracted_page",
      executionDurationMs    = "extracted_dur",
      loggerName             = "extracted_logger",
      browserInfo            = "extracted_ua",
      stackTrace             = "extracted_trace",
      componentStack         = "extracted_comp_stack",
      clientEventTimestamp   = "extracted_client_ts",
      clientReportedTenantId = "extracted_client_tid",
      clientReportedUserId   = "extracted_client_uid"
    }
  }

  // NOTE: stage.timestamp is deliberately OMITTED from frontend_pipeline.
  // The API Gateway's push envelope provides the authoritative nanosecond receipt timestamp.
  // Preserving the envelope timestamp guarantees that browser clock skew or manipulation
  // cannot override Loki's entry ordering. Client-reported time is preserved solely as
  // clientEventTimestamp in structured metadata above.
}

// --- 6. Ship Unified Streams to Loki ---
loki.write "local_loki" {
  endpoint {
    url = "http://loki:3100/loki/api/v1/push"
  }
}
```

---

## Part 6 — Complete Dashboard Suite Specification

The dashboard suite provides 7 dedicated Grafana dashboards:

### Dashboard 1: Microservice & System Overview
- High-level platform health, log volume across all 11 backend services and frontend.

### Dashboard 2: Backend Error & Exception Deep Dive
- Diagnostic view of backend Java and Python exceptions, stack traces, and unhandled errors.

### Dashboard 3: Full-Stack Request Journey Tracer (Frontend + Backend)
- **Objective:** Follow an operational journey from the browser click through edge gateway to downstream services.
- **Inputs:** Variable text box: `correlationId`.
- **Panels:**
  1. *Full-Stack Sequence Timeline:* Visual sequence showing:
     `talent-hiring-frontend` $\rightarrow$ `api-gateway` $\rightarrow$ Downstream Microservices $\rightarrow$ `audit-service`.
  2. *Unified Trace Stream Table:* Chronologically merged logs across both frontend and backend matching the correlation ID.
  3. *Error Correlation Card:* Correlates frontend `errorType: "HTTP_ERROR"` with the corresponding backend 500 error log.

### Dashboard 4: Tenant Troubleshooting (Structured Metadata)
- Server-side tenant activity, audit logs, and error rates using server-verified `tenantId`.

### Dashboard 5: Background Processing & Outbox Relay Reliability
- Scheduler, outbox relay, and retry worker monitoring.

### Dashboard 6: Frontend Errors & Runtime Stability
- **Objective:** Track browser-side stability, uncaught JavaScript exceptions, and React rendering failures.
- **Panels:**
  1. *Frontend Error Volume Over Time (Timeseries):* Uncaught exceptions, promise rejections, and ErrorBoundary crashes.
  2. *Top React Component Crashes (Bar Chart):* Groups errors by `loggerName` and component stack (`JobList`, `CandidateForm`, `ProfileAnalysis`).
  3. *Browser & OS Distribution (Pie Chart):* Breakdown of errors by user agent / browser family.
  4. *Live Uncaught Errors Feed (Log Viewer):* Real-time stream of frontend errors with full `stackTrace` and `componentStack`.

### Dashboard 7: Frontend API Failure & Latency Trends
- **Panels:**
  1. *API Failure Volume by Status Code (Timeseries):* Stacked counts of client-reported 500, 502, 503, 504 errors over time.
  2. *Network Disconnections & Drops (Timeseries):* Rate of `errorType: "NETWORK_ERROR"` events (offline network, DNS drops).
  3. *Top 10 Failing Endpoints (Bar Chart):* Groups failing requests by `apiEndpoint` and `httpMethod`.
  4. *Client-Measured Response Latency on Failed Calls (Histogram):* Distribution of `executionDurationMs` for failed requests.

---

## Part 7 — Comprehensive Validation Matrix (19 Detailed Scenarios)

### 7.1 Backend Infrastructure & Persistence Scenarios (1 to 6)
1. **Scenario 1 — Ingestion Coverage (11 of 11 Backend Services):**
   - Query: `count by (serviceName) (count_over_time({serviceName=~".+"}[1h]))`.
   - Assert all 11 backend services produce non-zero counts.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
2. **Scenario 2 — Backend JSON Field & Metadata Parsing:**
   - Query: `{serviceName="job-service"} | correlationId != ""`.
   - Confirm `correlationId` is parsed as structured metadata.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
3. **Scenario 3 — Backend Trace Continuity:**
   - Query: `{serviceName=~".+"} | correlationId = "<trace-uuid>"`.
   - Confirm chronological events appear across `api-gateway`, `job-service`, and `audit-service`.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
4. **Scenario 4 — Exception Stack Trace Formatting:**
   - Verify unhandled exception logs in Grafana preserve package abbreviations, line breaks, and root-cause ordering.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
5. **Scenario 5 — Backend Sensitive Data Absence (Comprehensive Category Validation):**
   - Execute independent queries to verify that sensitive data patterns are prevented and sanitized across all 11 backend microservices:
     - Check 1 (Private Keys): `{serviceName=~".+"} |~ "(?i)-----BEGIN [A-Z ]*PRIVATE KEY-----"`
     - Check 2 (Bearer Tokens): `{serviceName=~".+"} |~ "(?i)Bearer\\s+[A-Za-z0-9._~+/-]+"`
     - Check 3 (JSON Web Tokens - Three-Segment JWT): `{serviceName=~".+"} |~ "(?i)ey[A-Za-z0-9_-]{10,}\\.ey[A-Za-z0-9_-]{10,}\\.[A-Za-z0-9_-]{10,}"`
     - Check 4 (Passwords & Credentials): `{serviceName=~".+"} |~ "(?i)(password|passwd|pwd|client_secret)\\s*[:=]\\s*[^\\s,}]+"`
     - Check 5 (API Keys): `{serviceName=~".+"} |~ "(?i)(apiKey|api_key|api-key)\\s*[:=]\\s*[^\\s,}]+"`
     - Check 6 (Access & Refresh Tokens): `{serviceName=~".+"} |~ "(?i)(access_token|refreshToken|refresh_token)\\s*[:=]\\s*[^\\s,}]+"`
     - Check 7 (Cookies, Session IDs & Cookie Headers): `{serviceName=~".+"} |~ "(?i)(JSESSIONID|sessionid|session_id|Set-Cookie|Cookie:)\\s*[:=]\\s*[^\\s,}]+"`
     - Check 8 (CSRF Tokens): `{serviceName=~".+"} |~ "(?i)(XSRF-TOKEN|_csrf|csrf_token)\\s*[:=]\\s*[^\\s,}]+"`
     - Check 9 (Email Addresses & Phone Numbers): `{serviceName=~".+"} |~ "(?i)([a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}|\\b\\+?[0-9]{1,3}[-.\\s]?[0-9]{10}\\b)"`
     - Check 10 (Representative Candidate PII & Resume Content): `{serviceName=~"auth-service|job-service|candidate-service|application-service"} |~ "(?i)(ssn|social_security|passport_number|national_id|date_of_birth|dob)\\s*[:=]\\s*[^\\s,}]+"`
   - **Important Nature of Validation Checks:** These independent queries are validation checks designed to detect regressions; they do not constitute mathematical proof that every conceivable permutation of sensitive data can be discovered post-facto. The primary protection remains strict proactive prevention, source-level logback/python sanitizing filters, and Gateway-side server sanitization.
   - **Successful Result:** All independent queries return **0 matches** containing unredacted secrets, credentials, or sensitive candidate personal data.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
6. **Scenario 6 — Persistence Across Restart (Loki Named Volume):**
   - Run `docker compose restart loki alloy grafana`. Confirm historical chunks remain searchable.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**

### 7.2 Frontend, Resilience & Gateway Ingestion Scenarios (7 to 14)
7. **Scenario 7 — Uncaught JavaScript Error Ingestion:**
   - Trigger an uncaught error in browser console: `setTimeout(() => { throw new Error("TestUncaughtException"); }, 0)`.
   - Query Loki: `{serviceName="talent-hiring-frontend", level="ERROR"} |= "TestUncaughtException"`.
   - Assert log arrives with `loggerName: "window.onerror"`, `errorType: "RUNTIME_ERROR"`, and stack trace.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
8. **Scenario 8 — React Component Rendering Error Boundary with `componentStack`:**
   - Trigger a simulated render crash inside a component wrapped by `ErrorBoundary.jsx`.
   - Query Loki: `{serviceName="talent-hiring-frontend"} | loggerName = "React.ErrorBoundary"`.
   - Assert log arrives containing both `stackTrace` and `componentStack` in structured metadata.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
9. **Scenario 9 — Gateway-Authoritative Timestamps & Skew Immunity:**
   - Transmit a client log with a deliberately corrupted or far-future timestamp: `"timestamp": "2099-01-01T00:00:00Z"`.
   - Verify `api-gateway` assigns receipt timestamp `Instant.now()`, and verify the frontend Alloy pipeline (lacking `stage.timestamp`) does not override the push envelope nanoseconds, ensuring Loki chunk ordering is not disrupted.
   - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
10. **Scenario 10 — Missing, Invalid, Future-Dated or Skewed Frontend Timestamps:**
    - Transmit client payloads with empty string `""`, past dates, or future dates for `timestamp`.
    - Assert gateway successfully assigns receipt nanoseconds from captured `Instant.now()` and accepts the payload with HTTP 202, while retaining the client timestamp solely as `clientEventTimestamp` in structured metadata.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
11. **Scenario 11 — Queue Saturation & Dropped-Event Visibility:**
    - Saturate the 500-capacity bounded queue by sending a burst of 1,000 log requests while pausing Alloy.
    - Assert excess events trigger the custom `RejectedExecutionHandler`, increment `gateway.frontend.logs.dropped_queue_full`, discard tasks fail-silent without throwing exceptions to caller threads, and main API routes remain responsive.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
12. **Scenario 12 — Alloy Outage, Recovery & Fail-Silent Resilience:**
    - Stop Alloy (`docker compose stop alloy`).
    - Trigger frontend errors. Assert browser SPA remains completely unaffected (returns HTTP 202 fail-silent).
    - Restart Alloy; assert forwarding recovers automatically without gateway restart.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
13. **Scenario 13 — Forwarding Timeout Enforcement (3s/5s):**
    - Introduce artificial network latency or blackhole on `http://alloy:3101`.
    - Assert gateway read timeout terminates at exactly 5 seconds, increments failure counter, and prevents thread exhaustion.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
14. **Scenario 14 — Zero-Recursion Telemetry Logging Guarantee:**
    - Induce Alloy connection failure. Verify gateway logs warning through `ForwarderLogger`.
    - Assert `ForwarderLogger` messages do not re-enter the `/api/v1/logs/frontend` pipeline.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**

### 7.3 Host Scraping, Security & Stream Governance Scenarios (15 to 19)
15. **Scenario 15 — Docker Socket Discovery & Security Proxy Boundary:**
    - Verify `discovery.docker` and `loki.source.docker` query the engine or socket-proxy without privilege escalation risks.
    - Assert proxy rules allow both container metadata inspection and stdout streaming while denying write/exec operations.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
16. **Scenario 16 — Alloy Component State Persistence, Duplicate Replay & Restart Recovery:**
    - Tail active log files, allowing Alloy to record file offsets inside persistent storage `/var/lib/alloy/data`.
    - **Test 1: Normal Restart with Persistent Volume:** Restart Alloy (`docker compose restart alloy`). Verify that scraping resumes from recorded positions. Document whether any duplicate or replayed entries occur due to in-flight buffer flushes (under at-least-once delivery semantics).
    - **Test 2: Container Re-creation:** Recreate the Alloy container (`docker compose up -d --force-recreate alloy`). Verify persistent volume `alloy-data` preserves state and prevents full re-ingestion of files from byte 0.
    - **Test 3: State Volume Loss Simulation:** Destroy the persistent volume `alloy-data` and restart Alloy. Document exact recovery behavior (whether Alloy defaults to tailing new lines or replaying from start) and verify how Loki deduplication or ingestion window policies respond.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION** (At-least-once semantics established; no exactly-once behavior claimed).
17. **Scenario 17 — Unknown Service Attribution Prevention:**
    - Generate container logs or mock log files with an unrecognized service name (e.g. `billing-service.log`).
    - Verify Alloy backend pipeline routes unrecognized service to `unknown-service` and drops it via `stage.drop`, preventing false attribution to `api-gateway`.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**
18. **Scenario 18 — Windows Host-Native File Ingestion Parity (All 11 Services):**
    - Launch all 11 backend services natively on Windows using `run-all.bat` with log teeing to `local-dev/logs/<serviceName>.log` (including unbuffered Python AI service).
    - Query Loki: `count by (serviceName) (count_over_time({serviceName=~".+"}[1h]))`.
    - Assert all 11 backend services report their individual canonical service names with zero misattribution to `api-gateway`.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION** (PowerShell StreamWriter UTF-8 encoding and regex attribution verified in standalone test).
19. **Scenario 19 — Stream Label Bounding Verification (Maximum 60 Streams):**
    - Deploy stack and query Loki API: `GET /loki/api/v1/labels`.
    - Assert returned labels contain strictly `serviceName` and `level` (all other labels stripped by `stage.label_keep`).
    - Query series count: `GET /loki/api/v1/series?match[]={serviceName=~".+"}`. Assert total unique stream count $\le 60$.
    - Status: **REQUIRES RUNTIME VALIDATION DURING IMPLEMENTATION**

---

## Part 8 — Strict Separation: Facts vs. Recommendations vs. Assumptions

| Item | Category | Evidence / Basis | Status |
|---|---|---|---|
| Java Logback JSON Schema | **Verified Fact** | Inspected all 10 `logback-spring.xml` files and live stdout streams. | **VERIFIED** |
| Python AI Structured JSON Schema | **Verified Fact** | Inspected `services/ai-service/app/core/logging.py` and live container logs. | **VERIFIED** |
| Uvicorn Plaintext Healthcheck Access Logs | **Verified Fact** | Verified live output on `talent-hiring-ai-service-1` stdout. | **VERIFIED** |
| Missing Host Log Bind Mount in `compose.yaml` | **Verified Fact** | Inspected `compose.yaml`; confirmed no `./local-dev/logs` mount exists. | **VERIFIED** |
| Gateway Header Stripping (`forward-headers-strategy: none`) | **Verified Fact** | Verified in `api-gateway/application.yaml` and `ClientAddressForwardingFilter.java`. | **VERIFIED** |
| Host PowerShell 5.1 Environment | **Verified Fact** | Verified `$PSVersionTable.PSVersion` = `5.1.22621.6133`. | **VERIFIED** |
| PowerShell 5.1 StreamWriter UTF-8 Behavior | **Verified Fact** | Executed test in PowerShell 5.1; verified `.NET System.IO.StreamWriter` emits clean UTF-8 without BOM (`7B 22 ...`). | **VERIFIED** |
| Filename Attribution Regex Match (11/11 services across 3 formats) | **Verified Fact** | Executed regex test against all 11 service filenames across bare filenames, Windows paths, and full Linux paths; 100% matched (33/33). | **VERIFIED** |
| Exact Nanosecond Timestamp Calculation | **Verified Fact** | Verified single-instant calculation formula converts to exact Unix nanoseconds. | **VERIFIED** |
| `POST /api/v1/logs/frontend` Gateway Endpoint | **Design Requirement** | Does not exist currently; must be implemented in `api-gateway` in Phase 3. | **IMPLEMENTATION REQUIREMENT** |
| Compose Bind Mount for `./local-dev/logs` | **Design Requirement** | Must be added to `alloy` service in `compose.yaml` in Phase 3. | **IMPLEMENTATION REQUIREMENT** |
| Alloy Persistent State Directory (`alloy-data`) | **Design Requirement** | Must be mounted to `/var/lib/alloy/data` to preserve file scrape positions across restarts. | **IMPLEMENTATION REQUIREMENT** |
| Exact 60-Stream Bound via `stage.label_keep` | **Design Decision** | Explicitly configured in Alloy pipelines; mathematically bounds streams. | **DESIGN DECISION** |
| Unknown Service Drop Policy | **Design Decision** | Explicitly drops unallowlisted services via `stage.drop` to prevent `api-gateway` pollution. | **DESIGN DECISION** |
| Docker Socket Security Boundary & Proxy | **Design Decision** | Read-only socket mount does not restrict Docker API; socket proxy recommended for production. | **DESIGN DECISION** |
| Gateway-Authoritative Timestamp Enforcement | **Design Decision** | Gateway generates authoritative nanoseconds; frontend Alloy pipeline omits `stage.timestamp`. | **DESIGN DECISION** |
| Direct Browser-to-Alloy CORS Preflight Support | **Unverified Technical Assumption** | Depends on Alloy `loki.source.api` internal CORS handling; gateway routing chosen as standard. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Single-Node Loki Compactor Filesystem Deletion | **Unverified Technical Assumption** | Filesystem delete delay behavior requires validation during Phase 3 runtime tests. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Local Alloy v1.5.1 Image CLI Verification | **Unverified Technical Assumption** | Docker image `grafana/alloy:v1.5.1` not present locally; download disallowed by read-only policy. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Container Wget Binary Availability in Healthchecks | **Unverified Technical Assumption** | Depends on minimal image OS base; runtime check needed before relying on `wget`. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Socket Proxy Permissions for Log Streaming | **Unverified Technical Assumption** | Requires verifying proxy allows `GET /containers/{id}/logs` in addition to inspection. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Alloy Exact Positions Layout & Loss Recovery | **Unverified Technical Assumption** | Exact offset layout inside `/var/lib/alloy/data` and replay behavior requires runtime test. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
| Windows `run-all.bat` End-to-End Workflow | **Unverified Technical Assumption** | Standalone StreamWriter verified; full launcher quoting, spaces in paths, and child CMD lifecycle require runtime test. | **UNVERIFIED — RUNTIME VALIDATION REQUIRED** |
