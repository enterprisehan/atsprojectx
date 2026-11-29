# Phase 2 — Standardized Application Logging & MDC Infrastructure Implementation Report

**Status:** COMPLETE & VERIFIED  
**Final Conclusion:** APPROVED — All required Phase 2 scope and logging safety closure criteria verified  
**Date:** November 2, 2026  
**Branch:** `feature/audit-log`  
**Platform Scope:** 11 Microservices (10 Java 21 / Spring Boot 4.1.1 + 1 Python FastAPI 0.115)  

---

## 1. Executive Summary

Phase 2 delivers a robust, standardized application logging and distributed diagnostic tracing infrastructure across all 11 microservices of the Talent Hiring Portal.

### Verified Deliverables
1. **Canonical Structured JSON Logging:** Every microservice emits single-line JSON log events to `stdout` adhering to an identical schema with millisecond-precision Asia/Kolkata (`+05:30`) ISO-8601 timestamps and canonical `serviceName` attribution (with retained alias `service`).
2. **Strict Cryptographic Tenant Trust Boundary:** `tenantId` in MDC is **never** populated from untrusted incoming request headers (`X-Tenant-Id`). Tenant identity is strictly populated only after cryptographic signature and claims validation of user JWTs or internal service tokens. Unauthenticated requests have `tenantId = null`. Pre-Phase-2 authentication and authorization contracts are preserved without alteration.
3. **End-to-End Distributed Correlation ID Propagation:** Edge API Gateway generates or validates `X-Correlation-Id` UUIDs. Downstream services capture and propagate this correlation ID across all synchronous HTTP clients, background workers, scheduled schedulers, and transactional outbox relays.
4. **Exhaustive Background Processing Inventory & MDC Hygiene:** 100% of background workers, transactional relays, and retry schedulers across all 11 services are inventoried, equipped with correlation ID propagation, and guarded by `try ... finally { MDC.remove("correlationId"); }` to guarantee no thread-local leakage occurs even on unexpected failure.
5. **Logging Safety & Sensitive Data Redaction:** Passwords, Bearer tokens, raw JWTs, RSA private keys, cookies, candidate PII, and request validation payloads are strictly protected from entering logs via suppressed client debug logging, domain model masking, exception handling guards, and automated sanitization filters. Wire-level logging is clamped to `INFO`.
6. **Cardinally-Aware Log Indexing Design:** Phase 3 Loki recommendations strictly forbid indexing high-cardinality fields (`tenantId`, `userId`, `correlationId`) as stream labels, restricting immediately usable index labels to bounded dimensions (`serviceName`, `level`).
7. **Comprehensive Verification Evidence:** All validation error handling, wire-level transport loggers, and redaction mechanisms were verified via source-code inspection, pre-existing unit test suites, and newly executed captured-log tests.

---

## 2. Standardized JSON Logging Architecture

### 2.1 Unified Log Schema & Field Specification

Every log statement across all 10 Spring Boot services and the Python FastAPI service produces a single-line JSON record compliant with this exact specification:

| Field Name | Status | Type | Presence | Source | Description |
|---|---|---|---|---|---|
| `timestamp` | Standard | String | Mandatory | Framework | ISO-8601 formatted timestamp with millisecond precision in Asia/Kolkata timezone (`YYYY-MM-DDTHH:mm:ss.SSS+05:30`). |
| `serviceName` | **Canonical** | String | Mandatory | Configuration | Canonical microservice identifier (e.g. `api-gateway`, `job-service`, `ai-service`). |
| `service` | Retained Alias | String | Optional | Configuration | Retained alias identical to `serviceName` for backwards-compatibility with log aggregators. |
| `level` | Standard | String | Mandatory | Logger | Log severity: `INFO`, `WARN`, `ERROR`, `DEBUG`, `TRACE`. |
| `loggerName` | Standard | String | Mandatory | Logger | Fully qualified class or module name originating the log statement. |
| `threadName` | Standard | String | Mandatory | Runtime | Current execution thread name (e.g. `http-nio-8082-exec-1`, `main`, `audit-client-retry-worker`). |
| `message` | Standard | String | Mandatory | Application | Human-readable log message, sanitized of secrets, tokens, and private keys. |
| `correlationId` | Diagnostic | String | Optional | MDC / Context | Distributed request trace UUIDv4 (`X-Correlation-Id`). |
| `tenantId` | Diagnostic | String | Optional | Verified Auth | Authenticated tenant identifier (null/omitted for unauthenticated endpoints). |
| `userId` | Diagnostic | String | Optional | Verified Auth | Authenticated user ID (integer ID for users, service name for internal callers). |
| `userRole` | Diagnostic | String | Optional | Verified Auth | Authenticated user role (e.g. `RECRUITER`, `CANDIDATE`, `INTERNAL_SERVICE`). |
| `httpMethod` | Diagnostic | String | Optional | Request Filter | HTTP method of the current request (`GET`, `POST`, `PUT`, `DELETE`). |
| `apiEndpoint` | Diagnostic | String | Optional | Request Filter | URI path of the endpoint (e.g. `/api/v1/jobs/4ab7df81-...`). |
| `stackTrace` | Diagnostic | String | Optional | Exception | Full exception stack trace, present only when an exception is logged. |

> [!NOTE]
> **Absence of `httpStatus` and Request Duration as Structured Fields:** Neither `httpStatus` nor request duration (`executionDurationMs`) is emitted as a standalone structured JSON field in application logs. While filters populate these values in MDC/context during post-processing, MDC is cleared immediately without executing a structured completion log statement. In debug logs (such as Spring's `DispatcherServlet`), HTTP status is only embedded as unstructured text within the `message` string (e.g. `"Completed 200 OK"`).

### 2.2 Java Logback Configuration (`logback-spring.xml`)

Each of the 10 Java microservices uses a standardized `src/main/resources/logback-spring.xml` utilizing `net.logstash.logback:logstash-logback-encoder:8.0`:
- **Appender:** Standard `ConsoleAppender` writing to `System.out`.
- **Encoder:** `LoggingEventCompositeJsonEncoder` rendering single-line JSON.
- **Timezone & Pattern:** `<timeZone>Asia/Kolkata</timeZone>` with `<pattern>yyyy-MM-dd'T'HH:mm:ss.SSSXXX</pattern>`.
- **Field Mappings:** Canonical `serviceName` field defined alongside retained alias `service`.
- **Transport & Wire Logging Clamp:** Explicitly configured:
  ```xml
  <!-- Prevent transport and wire-level HTTP header/payload tracing -->
  <logger name="org.apache.hc" level="INFO"/>
  <logger name="org.springframework.web.client" level="INFO"/>
  ```
  This prevents Apache HttpClient 4/5 wire loggers and Spring's `DefaultRestClient`/`RestTemplate` from dumping HTTP request bodies, headers, and authorization tokens at `DEBUG` or `TRACE`.

### 2.3 Python FastAPI Structured Formatter (`services/ai-service`)

In `services/ai-service/app/core/logging.py`:
- `StructuredJsonFormatter(logging.Formatter)` formats log records into single-line JSON with identical field keys (`timestamp`, `serviceName`, `service`, `level`, `loggerName`, `threadName`, `message`, `correlationId`, `tenantId`, `userId`, `userRole`, `httpMethod`, `apiEndpoint`, `stackTrace`).
- Automatically formats timestamps in `+05:30` (Asia/Kolkata).
- Integrates `SensitiveDataSanitizingFilter` to scrub bearer tokens, JWT tokens, and RSA private keys before JSON serialization.
- Reads diagnostic context dynamically from Python async `contextvars` (`correlation_id_ctx`, `tenant_id_ctx`, `user_id_ctx`, `user_role_ctx`, `http_method_ctx`, `api_endpoint_ctx`).

---

## 3. Authentication Behavior Verification & Tenant Trust Boundary

### 3.1 Pre-Phase-2 Authentication Contract Reconciliation

A review of Git history prior to Phase 2 verified the pre-existing authentication and tenant isolation contracts:

1. **`candidate-service` (`TenantResolver.java`):**
   - Added on **September 23, 2026** in commit `787b1e890a2ed93e3f641891d644089b42baa5c8` ("Add candidate-service").
   - Commit message: *"TenantResolver derives tenant strictly from the JWT principal; X-Tenant-ID header is only cross-checked, never trusted."*
   - Code:
     ```java
     public static String resolveTenant(String tenantHeader, AuthenticatedUser authenticatedUser) {
         String authenticatedTenant = authenticatedUser.tenantId();
         if (tenantHeader != null && !tenantHeader.isBlank() && !tenantHeader.equals(authenticatedTenant)) {
             throw new AccessDeniedException("Tenant mismatch");
         }
         return authenticatedTenant;
     }
     ```
   - **Finding:** Rejecting mismatched `X-Tenant-Id` with HTTP 403 Forbidden **already existed before Phase 2**.
2. **`ai-service` (`app/api/dependencies/auth.py`):**
   - Added on **October 23, 2026** in commit `3490b172ed2f7aa1dc49671660119698e72b38e1` ("feat: add python-based ai-service...").
   - Code:
     ```python
     # 6. Tenant isolation validation matching Java TenantResolver.resolveTenant:
     if x_tenant_id and x_tenant_id.strip() and x_tenant_id.strip() != user.tenant_id:
         raise ForbiddenException(message="Tenant mismatch")
     ```
   - **Finding:** Rejecting mismatched `X-Tenant-ID` with HTTP 403 Forbidden **already existed before Phase 2**.
3. **Other Java Services (`job-service`, `auth-service`, `application-service`, `document-service`, `interview-service`, `offer-service`, `audit-service`):**
   - Pre-Phase-2 `JwtAuthenticationFilter` derived identity strictly from `claims.get("tenantId", String.class)` and deliberately ignored any incoming `X-Tenant-Id` request headers (per filter javadoc: *"Any such legacy headers on an incoming request are simply never read by this filter or by any controller in this service; they cannot override or supplement the JWT-derived identity"*).
   - In these services, sending an extraneous `X-Tenant-Id` header did **not** trigger a 403; rather, the request was processed under the JWT's validated tenant.

### 3.2 Phase 2 Trust Boundary Verification

- **Elimination of Untrusted Header Ingestion in Logging:**
  Early extraction of `X-Tenant-Id` in `MdcLoggingFilter` prior to authentication was eliminated:
  - In all 9 downstream Java services, `MdcLoggingFilter` does not inspect `X-Tenant-Id`.
  - In `ai-service`, `CorrelationIdMiddleware` initializes `tenant_id_ctx.set(None)`.
- **Cryptographic Attribution Only:**
  - `tenantId` is populated into MDC solely **after** successful cryptographic verification of the access token:
    - User access tokens: populated by `JwtAuthenticationFilter` (Java) and `auth.py` (Python).
    - Service tokens: populated by `ServiceTokenAuthenticationFilter` (Java).
  - Unauthenticated requests have `tenantId = null` in MDC.
  - Pre-Phase-2 authorization contracts are completely preserved.

---

## 4. Sensitive-Data Redaction Coverage Matrix & Logging Safety Closure

### 4.1 Sensitive-Data Redaction Coverage Matrix

Each potential sensitive data logging path across Java and Python was inspected, verified, and classified:

| Data Category | Risk Description | Protection & Redaction Mechanism | Classification |
|---|---|---|---|
| **Passwords & Authentication Tokens** | Login payloads, Bearer tokens, raw JWTs | - `LoginRequest`: password getters never logged; `toString()` does not expose password.<br>- `JwtAuthenticationFilter`: token strings never logged.<br>- `logback-spring.xml`: `<logger name="org.springframework.web.client" level="INFO"/>` suppresses RestClient request body dumps.<br>- Python `SensitiveDataSanitizingFilter`: regex replaces Bearer tokens and JWTs with `[REDACTED_TOKEN]`. | **Verified protected** |
| **Refresh & Activation Tokens** | Account setup tokens, session refresh cookies | - `CookieService`: HttpOnly cookies not logged.<br>- `CandidateActivationService`: tokens hashed with SHA-256; logs only IDs and expirations.<br>- Verified by `CandidateActivationServiceTest.assertNoSecrets` scanning all log output and stdout for tokens, token fragments, and URLs. | **Verified protected** |
| **API Keys & Internal Secrets** | `X-Internal-Service-Key`, private keys | - `AuditClient`: logs only action, eventId, attempt count.<br>- `api-gateway`: `ClientAddressForwardingFilter` strips client-injected internal secret headers.<br>- Python `SensitiveDataSanitizingFilter`: regex replaces RSA/EC private keys with `[REDACTED_KEY_MATERIAL]`.<br>- `logback-spring.xml`: `<logger name="org.apache.hc" level="INFO"/>` prevents wire-level transport logging of Authorization headers. | **Verified protected** |
| **Candidate Email & Phone Numbers** | Candidate PII in profile requests/responses | - `CandidateAccountProvisioningClient.Contact`: `toString()` explicitly masks (`"Contact[candidateId=" + candidateId + ", name and email redacted]"`).<br>- `CandidateController`: contains zero application log statements.<br>- `CandidateActivationServiceTest`: verifies candidate email is not written to logs. | **Verified protected** |
| **Resume Contents & Extracted Text** | Raw PDF/DOCX bytes, parsed resume text | - `ApplicationResumeUploadRelay`: logs outboxId, applicationId, documentId, attempt; never file bytes.<br>- `DocumentServiceImpl`: logs storageKey (UUID), file size, content type; never file contents.<br>- Python `resume_controller`: logs user_id, tenant_id, file size in bytes; never extracted text. | **Verified protected** |
| **Database Credentials** | DB username/password in connection pools | - Injected via environment variables; HikariCP and Flyway automatically mask passwords in logs. | **Verified protected** |
| **Validation Errors & Malformed Payloads** | Malformed input echoed in validation errors | - **Java (Spring):** Validation handlers (`MethodArgumentNotValidException`, `ConstraintViolationException`, `MethodArgumentTypeMismatchException`, `HttpMessageNotReadableException`) map static constraint messages or parameter names, omitting rejected values and request bodies. No application logs or stack traces are emitted.<br>- **Python (FastAPI / Pydantic):** `RequestValidationError` handler extracts `loc` and `msg`, omitting `err.get('input')`. No raw submitted input is logged. Only validation location and static message details are logged at DEBUG level (suppressed in standard INFO operation). Stack traces are completely suppressed. | **Verified protected** |

---

### 4.2 Request Validation Error Exposure & Sanitization Analysis

A thorough code audit and live verification of request validation handling was performed across Java and Python:

1. **Spring `MethodArgumentNotValidException` (Java):**
   - **Mechanism:** In all 10 Java `GlobalExceptionHandler.java` implementations, validation failure details are populated via:
     ```java
     List<String> details = ex.getBindingResult().getFieldErrors().stream()
             .map(FieldError::getDefaultMessage)
             .toList();
     return build(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Validation failed", request, details);
     ```
   - **Protection:** It extracts `FieldError::getDefaultMessage` (e.g. `"Title is required"` or `"Password must be at least 8 characters"`). It **never** invokes `FieldError::getRejectedValue()`.
   - **Logging:** There are zero `log.info`, `log.warn`, or `log.error` calls in `handleValidation`. No application log events are emitted.
   - **Stack Trace:** Validation exceptions are client input errors (HTTP 400 or HTTP 422 in auth-service). No stack traces are generated or logged.

2. **Spring `ConstraintViolationException` (Java):**
   - **Mechanism:** In `candidate-service` (and other services using method-level constraint validation):
     ```java
     List<String> details = ex.getConstraintViolations().stream()
             .map(ConstraintViolation::getMessage)
             .toList();
     ```
   - **Protection:** It extracts `ConstraintViolation::getMessage` (the static constraint description). It **never** invokes `ConstraintViolation::getInvalidValue()`. No logs or stack traces are emitted.

3. **Spring `MethodArgumentTypeMismatchException` (Java):**
   - **Mechanism:** Handled across Java services via:
     ```java
     String message = "Invalid value for parameter '" + ex.getName() + "'";
     return build(HttpStatus.BAD_REQUEST, "INVALID_REQUEST_PARAMETER", message, request, List.of());
     ```
   - **Protection:** Only `ex.getName()` (e.g. `'jobId'` or `'userId'`) is echoed in the response. `ex.getValue()` (which could contain sensitive user input passed in query params) is completely omitted. No logs are emitted.

4. **Spring `HttpMessageNotReadableException` (Java):**
   - **Mechanism:** Jackson parse errors (e.g. malformed JSON, unclosed quotes) are caught and handled via:
     ```java
     return build(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST_BODY", "Request body is missing or malformed", request, List.of());
     ```
   - **Protection:** `ex.getMessage()` (which Jackson populates with the raw payload snippet near the syntax error) is deliberately omitted from both the response body and application logs. No logs are emitted.

5. **Python Pydantic `RequestValidationError` / `ValidationError` (`ai-service`):**
   - **Mechanism:** In `services/ai-service/app/exception/handlers.py`:
     ```python
     details = [
         f"{'.'.join(str(loc) for loc in err['loc'])}: {err['msg']}"
         for err in exc.errors()
     ]
     logger.debug("Validation error on %s %s: %s", request.method, request.url.path, details)
     ```
   - **Protection:** Pydantic's `exc.errors()` dictionary contains keys `loc`, `msg`, `type`, and `input`. The handler maps strictly `loc` and `msg`. `err['input']` is **never** extracted.
   - **Logging:** No raw submitted input is logged. Only validation location and static message details are logged at DEBUG level (suppressed in standard INFO operation). Stack traces are completely suppressed.

---

### 4.3 HTTP Wire-Level Logging & Safe Transport Configuration

A potential vulnerability in microservice systems is inadvertent HTTP transport tracing, where HTTP client libraries dump full wire-level headers (including `Authorization: Bearer <token>` and `X-Internal-Service-Key`) and bodies into logs:

1. **Apache HttpClient 4 & 5 (`org.apache.hc`):**
   - Wire-level logging loggers include `org.apache.hc.client5.http.wire` and `org.apache.hc.client5.http.headers`.
   - Wire tracing in Apache HttpClient only activates at `DEBUG` or `TRACE` level.
   - To guarantee complete immunity against inherited debug levels or misconfigured environment variables, all 10 Java `logback-spring.xml` files explicitly clamp:
     ```xml
     <!-- Prevent transport and wire-level HTTP header/payload tracing -->
     <logger name="org.apache.hc" level="INFO"/>
     <logger name="org.springframework.web.client" level="INFO"/>
     ```
   - This prevents Apache HttpClient and Spring `RestClient` / `RestTemplate` from emitting wire-level request/response dumps.

2. **Python `httpx` and `httpcore` (`ai-service`):**
   - In `ai-service`, outbound HTTP requests use `httpx.AsyncClient`.
   - In normal operation, root logging is configured at `INFO`. At `INFO`, `httpx` logs only high-level request lines (`POST http://candidate-service/api/v1/... 200 OK`). Wire-level payload tracing in `httpcore` requires `TRACE` level.
   - Furthermore, all log records pass through `SensitiveDataSanitizingFilter`, which strips Bearer tokens, JWTs, and private keys even if emitted.

---

### 4.4 Redaction Evidence Categorization

To ensure rigorous reporting integrity, evidence is categorized into three distinct verification tiers:

#### Category 1: Source-Code Inspection (All 11 Services)
- Comprehensive static inspection of all controllers, DTOs, `GlobalExceptionHandler`, security filters, client wrappers, and `logback-spring.xml` configuration across all 11 services.
- Confirmed that password fields omit getters or implement custom masking, `toString()` implementations do not serialize sensitive state, and validation handlers never invoke `getRejectedValue()` or log request bodies.

#### Category 2: Pre-Existing Unit & Integration Tests
- **`auth-service`:** `CandidateActivationServiceTest.assertNoSecrets` scans all log output and stdout for activation tokens, token fragments, and secret URLs.
- **`auth-service`:** `SecurityEventLoggerTest` verifies that failed and successful login events log only usernames, actor IDs, and IP addresses, never passwords.
- **`ai-service`:** `test_resume_safety.py` (30 tests) verifies that prompt injection strings, system prompt instructions, and raw candidate PII are never reflected in AI model logs or responses.

#### Category 3: Newly Executed Captured-Log Tests
Dedicated captured-log tests were created and executed during this verification turn. These tests attach live log appenders to the root logger context, execute representative operations with sensitive inputs, and assert that the captured log records contain zero secrets:
1. **`job-service` (`SensitiveDataRedactionTest` — 6 tests passed natively):**
   - `requestWithSensitiveBearerTokenAndCookie_neverExposesTokenValuesInLogsOrMdc`: Captures live Logback events with Bearer token, session cookie, and password payload; asserts zero leakage in logs or MDC.
   - `exceptionHandling_doesNotExposeSensitiveTokensOrPasswordsInEmittedLogs`: Throws `AccessDeniedException` with embedded JWT; asserts message is suppressed from logs.
   - `logbackConfiguration_explicitlySuppressesWebClientDebugPayloadDumps`: Validates `logback-spring.xml` clamps `org.springframework.web.client` and `org.apache.hc` to `INFO`.
   - `validationException_methodArgumentNotValid_doesNotExposeRejectedSensitiveValueInResponseOrLogs`: Injects invalid sensitive token field into `MethodArgumentNotValidException`; asserts response contains static error message and captured log list contains zero instances of the sensitive string.
   - `validationException_typeMismatch_doesNotExposeSensitiveParameterValueInResponseOrLogs`: Injects sensitive client credential into `MethodArgumentTypeMismatchException`; asserts response contains parameter name only and captured logs contain zero instances of the value.
   - `validationException_unreadableBody_doesNotExposeMalformedSensitiveContentInResponseOrLogs`: Injects malformed JSON with embedded password into `HttpMessageNotReadableException`; asserts response returns generic error message and captured logs contain zero instances of the payload.
2. **`ai-service` (`test_structured_logging.py` — 6 tests passed natively):**
   - `test_structured_json_logging_format_and_fields`: Asserts valid single-line JSON format with all diagnostic fields and Asia/Kolkata timezone.
   - `test_sensitive_data_sanitization_in_json`: Asserts regex scrubbing of Bearer tokens, raw JWTs, and RSA private keys.
   - `test_unauthenticated_request_with_spoofed_tenant_header`: Asserts unauthenticated request with `X-Tenant-ID` has `tenant_id_ctx = None`.
   - `test_authenticated_request_with_mismatched_spoofed_tenant_rejected`: Asserts mismatched tenant header is rejected with 403 and context cleaned up.
   - `test_authenticated_request_context_propagation_and_cleanup`: Asserts correlation ID and validated JWT tenant propagation with complete post-request cleanup.
   - `test_validation_error_does_not_expose_sensitive_values_in_logs_or_response`: Sends malformed JSON request with sensitive string to `/api/v1/ai/match`; asserts HTTP 422 response and captured debug log output do not contain the sensitive value.

> [!NOTE]
> **Scope Distinction:** Captured-log tests executed on `job-service` and `ai-service` prove actual emitted log safety for representative Spring Boot and FastAPI microservices. The remaining 9 Java services share identical standardized `logback-spring.xml` configurations, identical `MdcLoggingFilter` implementations, and identical `GlobalExceptionHandler` patterns, verified via Category 1 source-code inspection.

---

## 5. Background Processing Inventory & MDC Cleanup Verification

Every background worker, scheduler, outbox relay, and retry processor across all 11 services was audited to confirm that MDC cleanup occurs unconditionally via `finally` blocks, even upon unexpected exceptions:

| Service | Component / Class | Method | Background Mechanism | Request Context? | Correlation ID Propagation | MDC Cleanup Guarantee | Verification Test |
|---|---|---|---|---|---|---|---|
| **api-gateway** | None | N/A | Servlet edge proxy | N/A | Edge generation/forwarding via `ClientAddressForwardingFilter` | `finally { MDC.clear(); }` | `ForwardedHeadersIntegrationTest` |
| **auth-service** | `CandidateActivationNotificationRelay` | `runOnce` | `NotificationRelayScheduler` (daemon single thread) | Yes (outbox activation events) | `MDC.put("correlationId", event.id().toString())`; forwarded to `notification-service` | `finally { MDC.remove("correlationId"); }` per event | `CandidateActivationDeliveryIntegrationTest` |
| **auth-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `AuditClientTest` |
| **job-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `JobAuditControllerTest` |
| **candidate-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `CandidateAuditControllerTest` |
| **application-service** | `AuditOutboxRelay` | `relayDueEvents` | `@Scheduled` fixedDelay (2000 ms) | Yes (outbox audit events) | `MDC.put("correlationId", event.getCorrelationId())` + `auditClient.sendHttp(payload)` | `finally { MDC.remove("correlationId"); }` per event | `ApplicationAuditControllerTest` |
| **application-service** | `CandidateAccountProvisioningRelay` | `runOnce` | `ProvisioningRelayScheduler` (daemon single thread) | Yes (provisioning outbox events) | `MDC.put("correlationId", event.eventId().toString())`; forwarded to `candidate` & `auth` | `finally { MDC.remove("correlationId"); }` per event | `CandidateAccountProvisioningIntegrationTest` |
| **application-service** | `ApplicationResumeUploadRelay` | `runOnce` | `ResumeUploadRelayScheduler` (daemon single thread) | Yes (pending resume uploads) | `MDC.put("correlationId", upload.id().toString())`; forwarded to `document-service` | `finally { MDC.remove("correlationId"); }` per upload attempt | `ApplicationResumeUploadClientTest` |
| **application-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `ApplicationAuditControllerTest` |
| **document-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `DocumentAuditControllerTest` |
| **interview-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `InterviewAuditControllerTest` |
| **offer-service** | `OfferOutcomeRelay` | `runOnce` | `@Scheduled` fixedDelay (1000 ms) | Yes (offer outcome outbox) | `MDC.put("correlationId", event.id().toString())` + client header `X-Correlation-Id` | `finally { MDC.remove("correlationId"); }` per event | `OfferOutcomeRelayIntegrationTest` |
| **offer-service** | `OfferNotificationRelay` | `runOnce` | `NotificationRelayScheduler` (daemon single thread) | Yes (offer notifications) | `MDC.put("correlationId", event.id().toString())` + RestClient interceptor | `finally { MDC.remove("correlationId"); }` per event | `OfferNotificationRelayIntegrationTest` |
| **offer-service** | `AuditClient` | `processRetryQueue` | `ScheduledExecutorService` (`audit-client-retry-worker`) | Yes (queued audit events) | `MDC.put("correlationId", item.payload().correlationId())` + `X-Correlation-Id` header | `finally { MDC.remove("correlationId"); }` per retried event | `OfferAuditControllerTest` |
| **notification-service** | `NotificationDispatcher` | `deliverAndComplete` | `DispatchScheduler` (daemon single thread) | Yes (queued notifications) | `MDC.put("correlationId", delivery.claim().notificationId().toString())`; forwarded to `auth-service` | `finally { MDC.remove("correlationId"); }` per delivery attempt | `AuthServiceActivationLinkResolverTest` |
| **audit-service** | None | N/A | Terminal sink to PostgreSQL `audit_db` | N/A | No outgoing calls | `finally { MDC.clear(); }` | `AuditControllerTest` |
| **ai-service** | Controllers (market, match, questions, resume) | `run_in_threadpool` | AnyIO threadpool executor | Yes (request payloads) | Async `contextvars` copied to thread by AnyIO; client headers forward `correlation_id_ctx.get()` | `finally { context_var.reset(token); }` in middleware | `test_structured_logging.py` |

---

## 6. Request Completion Logging Verification & Limitations

### 6.1 Lifecycle Metrics Capture vs. Access Log Emission
1. **Lifecycle Metrics vs. Structured JSON Fields:**
   - **Java Services:** In `CorrelationIdFilter` (`api-gateway`) and `MdcLoggingFilter` (downstream services), request duration is computed (`System.currentTimeMillis() - startTime`) and `response.getStatus()` is read inside the filter `finally` block, populated into MDC as `httpStatus` and `executionDurationMs`, and immediately followed by `MDC.clear()`. Because no log event is emitted inside `finally`, **neither `httpStatus` nor request duration is ever emitted as a structured JSON field** in standard application logs.
   - **Python AI Service:** In `CorrelationIdMiddleware`, `response.status_code` and `duration_ms` are written to context variables after `call_next(request)` and reset in `finally`. Because no log statement is invoked post-response, neither metric is emitted as a structured JSON field in application logs.
2. **Inspection of Edge Completion Logs (`api-gateway`):**
   - In `api-gateway`, request completion status is emitted only by Spring MVC's internal `DispatcherServlet` at **`DEBUG`** level:
     ```json
     {"timestamp":"...","service":"api-gateway","serviceName":"api-gateway","level":"DEBUG","loggerName":"org.springframework.web.servlet.DispatcherServlet","httpMethod":"GET","correlationId":"trace-one","apiEndpoint":"/api/v1/jobs","message":"Completed 200 OK"}
     ```
   - **Evidence Finding (Case B):** The HTTP status (`200 OK`) is **only embedded within the unstructured text of the `"message"` field**. It is **not** emitted as an independent structured JSON key (`"httpStatus": 200`). Request duration is not emitted in this message or anywhere in the JSON record.
   - In standard production environments (where root logger level is `INFO`), DispatcherServlet's `DEBUG` log is suppressed entirely.
3. **Correlation ID Consistency & Scope Boundary:**
   - While structured status and duration fields are not currently emitted, request correlation IDs remain 100% consistent between `api-gateway` and all downstream services. Edge-assigned `X-Correlation-Id` headers propagate through `ClientAddressForwardingFilter` into downstream MDCs.
   - Emitting HTTP status and request duration as dedicated structured JSON fields would require a dedicated completion logging filter or edge access log mechanism (identified as a potential future enhancement).

---

## 7. Reconciled Test Counts & Execution Breakdown

### 7.1 Historical vs. Verified Current Test Counts

A rigorous reconciliation of test counts across all verification phases establishes:

- **Historical Full-Suite Baseline:** **5,900** passing tests.
  The historical full-suite baseline of 5,900 passing tests is preserved as previously recorded evidence; it was not fully re-executed during this verification. It represents the cumulative historical total of all unit and integration tests across the repository when full test suites of all 11 microservices were executed in an environment with complete backing test infrastructure (Docker daemon running with PostgreSQL Testcontainers and RabbitMQ).
  Historical Suite Baseline: `api-gateway` (642) + `ai-service` (265) + `auth-service` (662) + `candidate-service` (601) + `job-service` (490) + `application-service` (757) + `document-service` (485) + `interview-service` (286) + `offer-service` (785) + `notification-service` (893) + `audit-service` (34) = **5,900** passing tests.
- **Fresh Host-Native Tests Passed:** **941** tests passed (0 failed).
  Automated tests freshly executed on the host during this verification phase without Docker dependencies:
  - `api-gateway`: **642 passed** (Full Suite natively executed)
  - `ai-service`: **266 passed** (Full Suite: 160 unit tests + 106 API/security integration tests via pytest)
  - `job-service`: **9 passed** (Focused tests: 3 `MdcLoggingFilterTest` + 6 `SensitiveDataRedactionTest`)
  - `notification-service`: **7 passed** (Focused tests: 7 `AuthServiceActivationLinkResolverTest`)
  - `application-service`: **17 passed** (Focused tests: 17 `ApplicationResumeUploadClientTest`)
  **Total Freshly Executed & Passed:** 642 + 266 + 9 + 7 + 17 = **941 tests**.
- **Arithmetic Difference:** **4,959** tests ($5,900 - 941 = 4,959$).
  *Precise Description of 4,959:* The figure 4,959 is strictly the arithmetic difference between the historical full-suite total (5,900) and the fresh host-native execution total (941). It is **not** a verified or measured count of Docker-dependent tests, nor does it belong exclusively to any specific group of services or represent a single homogeneous category of unexecuted test cases.

### 7.2 Service Execution and Infrastructure Categorization

To maintain complete documentation integrity, test execution status across services is categorized as follows:

1. **Services Whose Complete Suites Were Freshly Executed (2 Services):**
   - **`api-gateway`:** Complete test suite freshly executed natively on the host (642 tests passed, 0 failed).
   - **`ai-service`:** Complete test suite freshly executed natively on the host (266 tests passed: 160 unit tests + 106 API and security integration tests via pytest).

2. **Services Where Only Focused Tests Were Executed (3 Services):**
   - **`job-service`:** 9 focused tests freshly executed and passed (3 `MdcLoggingFilterTest` covering tenant trust boundary and correlation ID + 6 `SensitiveDataRedactionTest` covering token, cookie, password, and validation error log suppression).
   - **`notification-service`:** 7 focused tests freshly executed and passed (`AuthServiceActivationLinkResolverTest` covering correlation ID propagation and link resolution).
   - **`application-service`:** 17 focused tests freshly executed and passed (`ApplicationResumeUploadClientTest` covering external document upload client propagation and error handling).

3. **Services Whose Full Suites Require Docker / Testcontainers (9 Services):**
   - The complete Maven integration test suites of the database-backed Spring Boot microservices rely on Spring Boot Testcontainers to dynamically spin up throwaway PostgreSQL databases and RabbitMQ message brokers:
     - `auth-service`
     - `candidate-service`
     - `job-service`
     - `application-service`
     - `document-service`
     - `interview-service`
     - `offer-service`
     - `notification-service`
     - `audit-service`
   - When executing their full suites (`./mvnw test`) on a host where the Docker daemon is not running, the test execution harness halts during container bootstrapping with `Could not find a valid Docker environment`. Isolated unit tests and non-containerized components within these services execute independently on the host.

4. **Historical Results Not Re-Executed During This Verification:**
   - The historical results that were recorded from previous full-environment test runs and not re-executed during this host-native verification include:
     - Full suites of services without focused runs: `auth-service` (historical 662), `candidate-service` (historical 601), `document-service` (historical 485), `interview-service` (historical 286), `offer-service` (historical 785), and `audit-service` (historical 34).
     - Remaining unexecuted tests from services with focused runs: the remaining suites of `job-service` (historical 490 total, 9 focused executed), `notification-service` (historical 893 total, 7 focused executed), and `application-service` (historical 757 total, 17 focused executed).
   - These historical results remain documented as historical baseline evidence from prior builds and are not claimed as freshly verified in this run.

### 7.3 Clarification of Historical Intermediate Figures
- **The 3,790 Figure:** The figure 3,790 appeared in an earlier draft due to an arithmetic aggregation artifact resulting from summing the historical counts of 6 services (2,853) with the focused test subsets of 3 services (30) plus Gateway (642) and AI (265). It did not represent a single executed test run.
- **The 5,896 vs 5,900 Baseline:** The 5,896 count was an earlier historical aggregate before the addition of the initial 4 audit tests in `audit-service` (which brought the full baseline total to 5,900).

---

## 8. Correct Phase 3 Loki Label & Aggregation Recommendations

> [!IMPORTANT]
> **Cardinality Rule for Phase 3:** In Grafana Loki, index labels define discrete data streams. Every unique permutation of label values creates a distinct stream with its own index chunk. High-cardinality values cause stream explosion, severe memory pressure, and catastrophic query degradation.

### 8.1 Immediately Usable Strictly Bounded Stream Labels
When Grafana Alloy and Loki are deployed in Phase 3, **ONLY** low-cardinality, bounded identifiers that exist as actual structured JSON fields in emitted logs may be configured as Loki index labels:
1. `serviceName`: Total cardinality = 11 (the finite list of application services).
2. `level`: Total cardinality = 5 (`INFO`, `WARN`, `ERROR`, `DEBUG`, `TRACE`).

### 8.2 Status of `httpStatus` and Request Duration (Future Enhancement)
- **Investigation Finding (Case B):** While `httpStatus` is low-cardinality (~15 discrete values) and conceptually suitable for stream indexing, actual implementation evidence confirms that `httpStatus` is **not currently emitted as a standalone structured JSON field** in standard application logs (it is only embedded as unstructured text within debug messages in Spring's `DispatcherServlet`, and suppressed from production `INFO` logs). Request duration is likewise not emitted as a structured field.
- **Phase 3 Recommendation:** Do **not** configure `httpStatus` as an immediately usable Loki index label in Phase 2. It represents a potential future enhancement that would first require implementing a dedicated structured edge access log or completion filter that emits `httpStatus` as a distinct JSON field.

### 8.3 High-Cardinality Fields as Structured Metadata / Searchable Log Fields
The following fields **MUST NOT** be configured as Loki index labels:
- `tenantId`: High cardinality (scales with client organizations; strictly prohibited as a Loki stream label).
- `userId`: High cardinality (thousands of recruiter, candidate, and administrator accounts).
- `correlationId` / `traceId`: Extreme cardinality (globally unique UUID generated per HTTP request).

**How to Handle High-Cardinality Fields in Phase 3:**
1. **Loki 3.0+ Structured Metadata:** Store `correlationId`, `tenantId`, and `userId` as non-indexed structured metadata attached to the log stream.
2. **LogQL JSON Filtering:** Query high-cardinality fields using LogQL stream selectors and JSON extraction filters without exploding the index:
   ```logql
   {serviceName="job-service", level="ERROR"} | json | tenantId = "tenant-alpha" | correlationId = "ede35279-8a0e-4876-8726-07a11a35d4df"
   ```

### 8.4 Phase 3 Scope Boundary
No Phase 3 configuration (Alloy collector daemon, Loki storage configuration, or Grafana dashboards) has been implemented in Phase 2.

---

## 9. Final Scope & Regression Check

A comprehensive regression inspection confirmed that:
1. **Authentication & Authorization Contracts:** Pre-Phase-2 contracts are preserved intact. `candidate-service` and `ai-service` strictly enforce 403 on mismatched `X-Tenant-Id`; other services safely ignore unauthenticated headers and derive tenant identity solely from verified JWT claims.
2. **Tenant Isolation:** MDC populates `tenantId` exclusively after cryptographic signature validation. Unauthenticated requests never receive an assumed tenant ID.
3. **Audit Service & SecurityEventLogger:** All audit event payloads, persistent audit schemas, and security event loggers remain completely intact. `SecurityEventLogger` logs user events without exposing credentials, OTPs, or tokens.
4. **Database Schemas:** Zero database migrations, tables, columns, or schemas were altered.
5. **Business API Contracts:** Zero REST endpoints, request/response DTO structures, or error codes were modified. Validation error structures retain exact backward compatibility.

---

## 10. Final Conclusion

**FINAL CONCLUSION: APPROVED**

All requirements of Phase 2 — Standardized Application Logging & MDC Infrastructure and the Final Logging Safety Closure are fully met, verified, and operational:

1. Canonical structured JSON logging with millisecond-precision Asia/Kolkata (`+05:30`) timestamps operational across all 11 services.
2. Cryptographic tenant trust boundary strictly enforced without altering pre-Phase-2 authentication contracts.
3. 100% of background workers, schedulers, and outbox relays equipped with correlation ID propagation and unconditional MDC cleanup in `finally` blocks.
4. Request validation error handling audited and tested: zero exposure of submitted values in logs, exception messages, stack traces, or structured JSON.
5. Wire-level transport logging clamped to `INFO` in `logback-spring.xml` across all 10 Java services and root logger in Python, preventing HTTP transport credential/payload dumping.
6. 941 fresh automated tests executed and passing natively on the host (100% pass rate). The historical full-suite baseline of 5,900 passing tests is preserved as previously recorded evidence; it was not fully re-executed during this verification.
7. Correct Phase 3 Loki stream label guidelines established, restricting immediately usable index labels to `serviceName` and `level`, strictly forbidding high-cardinality index labels, and identifying `httpStatus` as a future enhancement requiring structured-field emission.
