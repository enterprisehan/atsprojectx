# Application Logging Gap Analysis — Talent Hiring Portal

**Document Version:** 1.1 (Refined & Corrected Post-Review)  
**Phase:** Phase 1 Read-Only Gap Analysis  
**Repository:** `talenthiring-java`  
**Date:** October 30, 2026  
**Status:** Completed (Pending Final Review & Approval)

---

## 1. Executive Summary

This report delivers a comprehensive, factual, and strictly read-only logging and observability gap analysis for the Talent Hiring Portal microservices ecosystem.

The system comprises **11 application microservices** (10 Java 21 / Spring Boot 3.x microservices + 1 Python FastAPI service) alongside Netflix Eureka (`discovery-server`) and infrastructure dependencies.

The platform currently operates an active **Audit Service** (`:8092`) that records critical business domain actions. However, the system lacks a unified **Application Activity and Technical Monitoring Architecture**. System administrators, developers, and DevOps engineers currently have no centralized view into application runtime health, HTTP API failures, unhandled exceptions, database transaction anomalies, slow queries, or inter-service network timeouts.

### Key Findings Summary

1. **Business Activity Audit Coverage & Verified Database State**:
   - A fresh, direct database query against PostgreSQL `audit_db` confirms exactly **121 verified records** in the `audit_events` table:
     - [job-service](file:///c:/test-67/talenthiring-java/services/job-service): **94 records** (across 11 distinct event actions)
     - [application-service](file:///c:/test-67/talenthiring-java/services/application-service): **20 records** (across 16 distinct domain actions)
     - [interview-service](file:///c:/test-67/talenthiring-java/services/interview-service): **2 records** (`INTERVIEW_SCHEDULED`)
     - [candidate-service](file:///c:/test-67/talenthiring-java/services/candidate-service): **2 records** (`CANDIDATE_CREATED`)
     - [offer-service](file:///c:/test-67/talenthiring-java/services/offer-service): **1 record** (`OFFER_CREATED`)
     - [document-service](file:///c:/test-67/talenthiring-java/services/document-service): **1 record** (`DOCUMENT_UPLOADED`)
     - [auth-service](file:///c:/test-67/talenthiring-java/services/auth-service): **1 record** (historical `LOGIN_FAILED` legacy entry)
     - [notification-service](file:///c:/test-67/talenthiring-java/services/notification-service): **0 records** (`NOT IMPLEMENTED` — No `AuditClient` present)
     - [ai-service](file:///c:/test-67/talenthiring-java/services/ai-service): **0 records** (`NOT IMPLEMENTED` — FastAPI Python service does not emit audit events)
     - [api-gateway](file:///c:/test-67/talenthiring-java/services/api-gateway): **0 records** (`NOT APPLICABLE` — Edge router does not emit business domain events)
     - **Exact Sum**: 94 + 20 + 2 + 2 + 1 + 1 + 1 = **121 records**.

2. **Delivery Reliability Disparity**:
   - Only [application-service](file:///c:/test-67/talenthiring-java/services/application-service) implements a true transactional outbox (`audit_outbox` table, polled by [AuditOutboxRelay](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxRelay.java) with `SKIP LOCKED` and exponential backoff).
   - Six services ([auth-service](file:///c:/test-67/talenthiring-java/services/auth-service), [job-service](file:///c:/test-67/talenthiring-java/services/job-service), [candidate-service](file:///c:/test-67/talenthiring-java/services/candidate-service), [document-service](file:///c:/test-67/talenthiring-java/services/document-service), [interview-service](file:///c:/test-67/talenthiring-java/services/interview-service), [offer-service](file:///c:/test-67/talenthiring-java/services/offer-service)) rely entirely on an in-memory `LinkedBlockingQueue` (capacity 5,000, 5 retry attempts). Events queued in memory will be permanently lost if a container restarts or encounters an out-of-memory crash.
   - Two services ([notification-service](file:///c:/test-67/talenthiring-java/services/notification-service) and [ai-service](file:///c:/test-67/talenthiring-java/services/ai-service)) have **zero audit integration** (`NOT IMPLEMENTED`).

3. **Audit Service Ingestion Authentication Contract Confirmed**:
   - Source code and configuration inspection establish the verified ingestion contract:
     - **Wire HTTP Header**: `X-Internal-Service-Key` (defined in [ServiceAuthenticationFilter.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/security/ServiceAuthenticationFilter.java) and passed by [AuditClient.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/client/audit/AuditClient.java) across all 7 producer services).
     - **Secondary Identification Header**: `X-Source-Service` (identifies producer service name).
     - **Spring Configuration Property**: `audit.internal-secret` (environment variable `AUDIT_INTERNAL_SECRET`), default value `"audit-internal-service-secret-2026"`.
     - **Ingestion HTTP Endpoint**: `POST /api/v1/audit/events` (mapped in [AuditController.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java)).
     - **Spring Security Authority**: `SCOPE_audit.events:write` (granted by `ServiceAuthenticationFilter` when the key matches).
     - **Edge Gateway Protection**: [ServiceRoutesConfiguration.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/config/ServiceRoutesConfiguration.java) only routes `GET /api/v1/audit` and `GET /api/v1/audit/**`. Ingestion `POST` is unrouted and blocked from the outside. [ClientAddressForwardingFilter.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/filter/ClientAddressForwardingFilter.java) strips any client-supplied `X-Internal-Service-Key` at the edge.

4. **Technical Logging Architecture Gaps & Correlation ID Analysis**:
   - **Service Inventory for Correlation ID Analysis**:
     - **1 Edge Gateway**: `api-gateway` (Java). Generates/validates `X-Correlation-Id` and populates MDC key `correlationId`.
     - **10 Downstream Services**: 9 downstream Java services ([auth-service](file:///c:/test-67/talenthiring-java/services/auth-service), [job-service](file:///c:/test-67/talenthiring-java/services/job-service), [candidate-service](file:///c:/test-67/talenthiring-java/services/candidate-service), [application-service](file:///c:/test-67/talenthiring-java/services/application-service), [document-service](file:///c:/test-67/talenthiring-java/services/document-service), [interview-service](file:///c:/test-67/talenthiring-java/services/interview-service), [offer-service](file:///c:/test-67/talenthiring-java/services/offer-service), [notification-service](file:///c:/test-67/talenthiring-java/services/notification-service), [audit-service](file:///c:/test-67/talenthiring-java/services/audit-service)) + 1 downstream Python service ([ai-service](file:///c:/test-67/talenthiring-java/services/ai-service)).
     - **Gap**: **0 of the 10 downstream services** extract `X-Correlation-Id` into MDC. All downstream log lines lack correlation IDs, tenant IDs, and user IDs.
   - **No Logging Configurations**: None of the microservices contain a `logback.xml` or `logback-spring.xml`. All Java services rely on Spring Boot's default unformatted console output.

5. **Refined Technical Error Logging Policy**:
   - Previous draft recommendations to log all 4xx errors at `WARN` have been replaced with a balanced, production-grade logging classification:
     - Distinguishes expected client-side errors (e.g. malformed JSON, field validation failures, routine 404s) which should be logged at **`DEBUG`** or single-line structured **`INFO`** without stack traces.
     - Preserves **`WARN`** strictly for actionable application problems: business domain state machine violations, concurrency conflicts (HTTP 409), external service degradation with fallbacks, and in-memory retry buffer saturation.
     - Reserves **`ERROR`** for unhandled 5xx exceptions, database connection loss, transaction rollbacks, and unhandled downstream integration failures.

6. **Frontend Limitations**:
   - The React frontend [Audit.jsx](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx) at `http://localhost:8080/audit` displays a static 5-column table (`When`, `Actor`, `Action`, `Entity`, `Detail`) requesting `GET /audit?limit=200`.
   - The UI contains **no filtering controls** (no Service filter, Date Range filter, Actor filter, Outcome filter, Log Level filter), **no correlation ID search**, **no event detail inspector**, and **no separation** between Business Activities and Technical Error logs.

---

## 2. Existing Logging Architecture

### Current Flow Diagram

```mermaid
flowchart TD
    User["User Browser / React SPA"] -->|HTTP REST| GW["API Gateway (:8080)\nSets MDC 'correlationId'\nLogs Gateway routing"]
    GW -->|X-Correlation-Id forwarded| S1["auth-service (:8081)"]
    GW -->|X-Correlation-Id forwarded| S2["job-service (:8082)"]
    GW -->|X-Correlation-Id forwarded| S3["candidate-service (:8083)"]
    GW -->|X-Correlation-Id forwarded| S4["application-service (:8084)"]
    GW -->|X-Correlation-Id forwarded| S5["document-service (:8085)"]
    GW -->|X-Correlation-Id forwarded| S6["interview-service (:8086)"]
    GW -->|X-Correlation-Id forwarded| S7["offer-service (:8087)"]
    GW -->|X-Correlation-Id forwarded| S8["notification-service (:8089)"]
    GW -->|X-Correlation-Id forwarded| S9["ai-service (:8088)\n(FastAPI / Python)"]

    subgraph Business Audit Channel
        S1 -.->|In-memory Queue\nX-Internal-Service-Key| AS["Audit Service (:8092)\nPOST /api/v1/audit/events"]
        S2 -.->|In-memory Queue\nX-Internal-Service-Key| AS
        S3 -.->|In-memory Queue\nX-Internal-Service-Key| AS
        S4 ==>|Transactional Outbox\n(audit_outbox table)\nX-Internal-Service-Key| AS
        S5 -.->|In-memory Queue\nX-Internal-Service-Key| AS
        S6 -.->|In-memory Queue\nX-Internal-Service-Key| AS
        S7 -.->|In-memory Queue\nX-Internal-Service-Key| AS
        AS --> ADB[("PostgreSQL audit_db\naudit_events table (121 verified records)")]
    end

    subgraph Technical Logging Channel (Current State)
        GW -->|Stdout Console| C0["Docker Container Stdout"]
        S1 -->|Stdout Console| C1["Docker Container Stdout"]
        S2 -->|Stdout Console| C2["Docker Container Stdout"]
        S3 -->|Stdout Console| C3["Docker Container Stdout"]
        S4 -->|Stdout Console| C4["Docker Container Stdout"]
        S5 -->|Stdout Console| C5["Docker Container Stdout"]
        S6 -->|Stdout Console| C6["Docker Container Stdout"]
        S7 -->|Stdout Console| C7["Docker Container Stdout"]
        S8 -->|Stdout Console| C8["Docker Container Stdout"]
        S9 -->|Stdout Console| C9["Docker Container Stdout"]
    end
```

### Key Architectural Characteristics
- **Format**: Plaintext unstructured console output (default Spring Boot pattern `yyyy-MM-dd HH:mm:ss.SSS [thread] LEVEL logger - message`).
- **MDC Propagation**: Broken. Only edge Gateway populates MDC. Downstream services do not extract `X-Correlation-Id` or `X-Tenant-Id`.
- **Log Aggregator**: None. No central log shipper (e.g. Promtail, Vector, Fluentd) and no indexing backend (e.g. Grafana Loki, OpenSearch).
- **Audit Storage**: Dedicated PostgreSQL database `audit_db`, managed by [AuditServiceApplication](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/AuditServiceApplication.java).

---

## 3. Service-by-Service Analysis

### 3.1 Auth Service (`:8081`)
- **Controllers**:
  - [AuthController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/AuthController.java) (14 endpoints: `/login`, `/refresh`, `/signup`, `/reset_password`, `/candidate/activate`, etc.)
  - [UsersController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/UsersController.java) (15 endpoints: `/me`, `/staff`, `/recruiters`, `/disable`, `/deactivate`, etc.)
  - [RolesController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/RolesController.java) (3 endpoints: `/modules`, `PUT /{name}`, `DELETE /{name}`)
  - [InternalCandidateAccountController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/InternalCandidateAccountController.java)
- **Business Activity Logging**:
  - Emits: `ROLE_CREATED`, `ROLE_UPDATED`, `ROLE_DELETED` ([RolesController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/RolesController.java))
  - Emits: `USER_CREATED`, `USER_DEACTIVATED`, `USER_DISABLED` ([UsersController.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/UsersController.java))
  - Security Audits: `LOGIN_FAILED`, `USER_LOGIN`, `USER_LOGOUT`, `PASSWORD_RESET` ([SecurityEventLogger.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/security/SecurityEventLogger.java)) — *Strictly excluded from general application activity logging per user policy.* Note: 1 legacy `LOGIN_FAILED` record exists in `audit_db`.
  - Missing business audits: User profile update (`PATCH /staff/{userId}`) and avatar image deletions (`POST /{userId}/image/delete`).
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/exception/GlobalExceptionHandler.java) handles 14 exceptions.
  - Logs `log.error("Unhandled exception occurred", ex)` for unexpected `Exception`.
  - Logs `log.warn("Database constraint violation: {}", ex.getMessage())` for `DataIntegrityViolationException`.
  - **Gaps**: `AppException`, `MethodArgumentNotValidException`, `HttpMessageNotReadableException`, and `MissingRequestHeaderException` return HTTP 400/404/409 with **zero log statements**.
- **Delivery & Resilience**:
  - [AuditClient.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/client/audit/AuditClient.java): In-memory queue (`LinkedBlockingQueue`, capacity 5,000, 5 max attempts).
  - Outbox: Has [ActivationNotificationOutboxStore](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/service/ActivationNotificationOutboxStore.java) (`candidate_activation_outbox`), but this is for downstream email notifications, NOT for audit events.

---

### 3.2 Job Service (`:8082`)
- **Controllers**:
  - [JobController.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) (16 endpoints)
  - [AnalyticsController.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/AnalyticsController.java) (`GET /requirements-report`)
  - [InternalCandidateJobViewController.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/InternalCandidateJobViewController.java)
- **Business Activity Logging**:
  - Emits: `JOB_CREATED`, `JOB_UPDATED`, `JOB_STATUS_CHANGED`, `JOB_REOPENED`, `JOB_ARCHIVED`, `JOB_PUBLISHED`, `JOB_CLOSED`, `JOB_RECRUITER_ASSIGNED`, `JOB_RECRUITER_REMOVED`, `JOB_DISTRIBUTION_WITHDRAWN`.
  - **Verified in DB**: Exactly **94 stored records** across these events:
    - `JOB_CREATED`: 58
    - `JOB_STATUS_CHANGED`: 9
    - `JOB_CLOSED`: 8
    - `JOB_UPDATED`: 4
    - `JOB_ARCHIVED`: 3
    - `JOB_PUBLISHED`: 3
    - `JOB_RECRUITER_ASSIGNED`: 3
    - `JOB_REOPENED`: 3
    - `JOB_DISTRIBUTION_WITHDRAWN`: 1
    - `JOB_RECRUITER_REMOVED`: 1
    - `JOB_STATUS_CHANGE`: 1 (historical legacy record)
  - Missing business audits: Report generation in [AnalyticsController.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/AnalyticsController.java).
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/exception/GlobalExceptionHandler.java): Logs `ExternalServiceException` and unexpected `Exception` at `log.error`.
  - **Gaps**: `JobNotFoundException`, `InvalidJobStatusTransitionException`, `DuplicateResourceException`, and `MethodArgumentNotValidException` produce HTTP 404/400/409 with **zero logging**.
- **Delivery & Resilience**:
  - [AuditClient.java](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/client/audit/AuditClient.java): In-memory queue (capacity 5,000, 5 max retries). Transmits `X-Internal-Service-Key` header.

---

### 3.3 Candidate Service (`:8083`)
- **Controllers**:
  - [CandidateController.java](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) (7 endpoints: `/{candidateId}`, `PUT /{candidateId}`, `POST /{candidateId}/transfer`, `DELETE /{candidateId}`, `GET /{candidateId}/resume`)
  - [CandidateRecruiterController.java](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateRecruiterController.java) (`POST /transfer`, `POST /bulk`)
  - [CandidateSearchController.java](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateSearchController.java) (`GET /search`, `GET /export`)
- **Business Activity Logging**:
  - Emits: `CANDIDATE_CREATED`, `CANDIDATE_UPDATED`, `CANDIDATE_DELETED`, `CANDIDATE_TRANSFERRED`, `RESUME_DOWNLOADED`.
  - **Verified in DB**: **2 records** for `CANDIDATE_CREATED`.
  - Missing business audits: Bulk recruiter transfer (`POST /bulk`), CSV search exports (`GET /export`).
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/exception/handler/GlobalExceptionHandler.java): Catches 9 exceptions. Only catches `Exception.class` with `log.error("Unhandled exception", exception)`.
  - **Gaps**: `CandidateNotFoundException`, `DuplicateEmailException`, `CandidateValidationException`, and `MethodArgumentNotValidException` produce 404/400/409 with **no logging**.
- **Delivery & Resilience**:
  - [AuditClient.java](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/client/audit/AuditClient.java): In-memory queue only.

---

### 3.4 Application Service (`:8084`)
- **Controllers**:
  - [ApplicationController.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/controller/ApplicationController.java) (15 endpoints: `POST /bulk-status`, `POST /my-applications/{id}/jd-confirmation`, pipeline lookups)
  - [WorkQueueController.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/controller/WorkQueueController.java)
  - [LogisticsController.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/controller/LogisticsController.java)
  - [InternalOfferOutcomeController.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/controller/InternalOfferOutcomeController.java)
- **Business Activity Logging**:
  - Handled via Spring domain events in [DomainEventLogger.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java):
    - `ApplicationCreatedEvent` -> `APPLICATION_CREATED`
    - `ApplicationStatusChangedEvent` -> `APPLICATION_STATUS_CHANGED`, `APPLICATION_L1_SCHEDULE`, `APPLICATION_L2_SCHEDULE`, `APPLICATION_HR_SCHEDULE`, `APPLICATION_L1_SELECT`, `APPLICATION_L2_SELECT`, `APPLICATION_HM_APPROVE`, `APPLICATION_NEGOTIATION_START`, `APPLICATION_SELECTION_CONFIRM`
    - `LogisticsSubmittedEvent` -> `APPLICATION_LOGISTICS_SUBMITTED`
    - `JdConfirmationRespondedEvent` -> `APPLICATION_JD_CONFIRMED`, `APPLICATION_JD_DECLINED`
  - **Verified in DB**: Exactly **20 stored records** across 16 distinct actions:
    - `APPLICATION_CREATED`: 2
    - `APPLICATION_JD_SHARE`: 2
    - `APPLICATION_L1_SCHEDULE`: 2
    - `APPLICATION_SCREENING_SELECT`: 2
    - `APPLICATION_HM_APPROVE`: 1
    - `APPLICATION_HM_SEND`: 1
    - `APPLICATION_HR_SCHEDULE`: 1
    - `APPLICATION_JD_CONFIRMED`: 1
    - `APPLICATION_L1_FEEDBACK`: 1
    - `APPLICATION_L1_SELECT`: 1
    - `APPLICATION_L2_FEEDBACK`: 1
    - `APPLICATION_L2_SCHEDULE`: 1
    - `APPLICATION_L2_SELECT`: 1
    - `APPLICATION_NEGOTIATION_START`: 1
    - `APPLICATION_SELECTION_CONFIRM`: 1
    - `APPLICATION_STATUS_CHANGED`: 1
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/exception/GlobalExceptionHandler.java): Logs `ExternalServiceException` and unhandled `Exception` at `log.error`, `DataIntegrityViolationException` at `log.warn`.
  - **Gaps**: `ApplicationNotFoundException`, `QueueNotFoundException`, `OfferOutcomeConflictException`, and `MethodArgumentNotValidException` are unlogged.
- **Delivery & Resilience**:
  - **Gold Standard in Repo**: Uses transactional outbox pattern via [AuditOutboxStore](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxStore.java) and [AuditOutboxRelay](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/service/AuditOutboxRelay.java) writing to `audit_outbox` table (`V14__create_audit_outbox.sql`). Guaranteed at-least-once delivery with exponential backoff and `SKIP LOCKED`.

---

### 3.5 Document Service (`:8085`)
- **Controllers**:
  - [DocumentController.java](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/controller/DocumentController.java) (Upload, download, delete documents)
  - [InternalApplicationResumeController.java](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/controller/InternalApplicationResumeController.java)
- **Business Activity Logging**:
  - Emits: `DOCUMENT_UPLOADED`, `DOCUMENT_ACCESSED`, `DOCUMENT_DELETED`.
  - **Verified in DB**: **1 record** for `DOCUMENT_UPLOADED`.
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/exception/GlobalExceptionHandler.java):
    - Logs `log.warn("Upload refused: malware scanner unavailable ({})", ex.getMessage())` for `ScanUnavailableException`.
    - Logs `log.error("Document storage failure", ex)` for `DocumentStorageException`.
    - Logs `log.error("Unhandled exception", ex)` for unexpected `Exception`.
  - [ApplicationResumeIntake.java](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/service/ApplicationResumeIntake.java):
    - Logs `log.warn("Resume rejected by malware scan: tenant={} applicationId={} signature={}", ...)` for ClamAV malware detection.
  - **Gaps**: File format validation errors (`UnsupportedDocumentContentException`, `DocumentTooLargeException`) return 400 without logging.
- **Delivery & Resilience**:
  - [AuditClient.java](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/client/audit/AuditClient.java): In-memory queue only.

---

### 3.6 Interview Service (`:8086`)
- **Controllers**:
  - [InterviewController.java](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) (Schedule, reschedule, cancel, feedback submission)
- **Business Activity Logging**:
  - Emits: `INTERVIEW_SCHEDULED`, `INTERVIEW_RESCHEDULED`, `INTERVIEW_CANCELLED`, `INTERVIEW_FEEDBACK_SUBMITTED`, `INTERVIEW_FEEDBACK_UPDATED`.
  - **Verified in DB**: **2 records** for `INTERVIEW_SCHEDULED`.
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/exception/GlobalExceptionHandler.java): Only logs unhandled `Exception` at `log.error`.
  - **Gaps**: `InterviewNotFoundException`, `InterviewScheduleConflictException`, `InvalidInterviewStateTransitionException`, and `DownstreamServiceException` are returned without logging.
- **Delivery & Resilience**:
  - [AuditClient.java](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/client/audit/AuditClient.java): In-memory queue only.

---

### 3.7 Offer Service (`:8087`)
- **Controllers**:
  - [OfferController.java](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/OfferController.java) (Create offer, withdraw, issue review link)
  - [PublicOfferController.java](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/PublicOfferController.java) (Candidate accept, reject, counter)
- **Business Activity Logging**:
  - Emits: `OFFER_CREATED`, `OFFER_WITHDRAWN`, `OFFER_LINK_ISSUED`.
  - **Verified in DB**: **1 record** for `OFFER_CREATED`.
  - Missing business audits: Candidate decision handling (`OFFER_ACCEPTED`, `OFFER_REJECTED`) in [PublicOfferController.java](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/PublicOfferController.java).
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/exception/GlobalExceptionHandler.java): Logs `ExternalServiceException` (WARN), `ExternalTenantMismatchException` (WARN), `DataIntegrityViolationException` (WARN), and unhandled `Exception` (ERROR).
  - **Gaps**: Domain validation errors (`InvalidOfferDecisionException`, `OfferExpiredException`, `EmploymentTypeMismatchException`, `MethodArgumentNotValidException`) produce no logs.
- **Delivery & Resilience**:
  - Has [OfferOutboxStore](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/service/OfferOutboxStore.java) and [NotificationOutboxStore](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/service/NotificationOutboxStore.java) for downstream syncing, but uses in-memory [AuditClient.java](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/client/audit/AuditClient.java) for Audit Service events.

---

### 3.8 Notification Service (`:8089`)
- **Controllers**:
  - [NotificationController.java](file:///c:/test-67/talenthiring-java/services/notification-service/src/main/java/com/handigital/talenthiring/notificationservice/controller/NotificationController.java) (`POST /api/v1/notifications/intake`)
- **Business Activity Logging**:
  - **NOT IMPLEMENTED**: Has NO `AuditClient`. Emits zero audit events to Audit Service.
- **Technical & Error Logging**:
  - [SmtpEmailProvider.java](file:///c:/test-67/talenthiring-java/services/notification-service/src/main/java/com/handigital/talenthiring/notificationservice/provider/SmtpEmailProvider.java):
    - Logs `log.info("Notification {} delivered by provider=smtp ...")` on success.
    - Logs `log.warn("Notification {} not delivered by provider=smtp ...")` on failure.
    - Classifies errors into `SMTP_TIMEOUT`, `SMTP_UNAVAILABLE`, `SMTP_FAILURE`.
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/notification-service/src/main/java/com/handigital/talenthiring/notificationservice/exception/GlobalExceptionHandler.java): Catches unhandled `Exception` with `log.error`.
  - **Gaps**: Template rendering errors and missing recipient headers are not logged with structured context.
- **Delivery & Resilience**:
  - Tracks delivery attempts in `delivery_attempts` table, but has no audit integration.

---

### 3.9 AI Service (`:8088`)
- **Controllers (FastAPI / Python)**:
  - [market_salary_controller.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/market_salary_controller.py) (`POST /market-salary`)
  - [match_controller.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/match_controller.py) (`POST /match`, `POST /match-batch`)
  - [questions_controller.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/questions_controller.py) (`POST /questions`)
  - [resume_controller.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/resume_controller.py) (`POST /parse-resume`)
- **Business Activity Logging**:
  - **NOT IMPLEMENTED**: Does not communicate with Audit Service.
- **Technical & Error Logging**:
  - [logging.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/core/logging.py): Implements `SensitiveDataSanitizingFilter` that redacts Bearer tokens and JWTs.
  - [gemini_client.py](file:///c:/test-67/talenthiring-java/services/ai-service/app/client/gemini_client.py):
    - When Google Gemini API fails or times out, it catches `Exception`, logs `logger.warning("Gemini content generation failed: %s", type(exc).__name__)`, and returns empty response.
  - **Gaps**: Does not log request latencies, Gemini token consumption, rate-limit 429 retries, or correlation IDs.
- **Delivery & Resilience**:
  - Stateless. No outbox or queuing mechanism.

---

### 3.10 API Gateway (`:8080`)
- **Filters & Routers**:
  - [CorrelationIdFilter.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/filter/CorrelationIdFilter.java) (Generates or validates `X-Correlation-Id` and injects it into MDC key `correlationId`).
  - [ClientAddressForwardingFilter.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/filter/ClientAddressForwardingFilter.java) (Forwards client IP and strips any client-supplied `X-Internal-Service-Key`).
  - [GatewayFallbackRoutes.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/fallback/GatewayFallbackRoutes.java)
- **Technical Logging**:
  - Configures `logging.pattern.correlation: "[${spring.application.name:},%X{correlationId:-}] "` in `application.yaml`.
  - [UpstreamFailureResponses.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/fallback/UpstreamFailureResponses.java): Logs upstream 502/503/504 errors.
- **Gaps**:
  - Does not log request timing / route latency.
  - Downstream services fail to participate in the MDC context established by the Gateway.

---

### 3.11 Audit Service (`:8092`)
- **Controllers**:
  - [AuditController.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java)
    - `POST /api/v1/audit/events` (Ingestion endpoint, protected by `X-Internal-Service-Key` and `SCOPE_audit.events:write`)
    - `GET /api/v1/audit` (Search endpoint with 11 query parameters: `action`, `actor`, `entity_type`, `entity_id`, `source_service`, `outcome`, `tenant_id`, `from`, `to`, `limit`, `offset`)
    - `GET /api/v1/audit/{id}` (Single event detail lookup)
- **Persistence & Evidence**:
  - Flyway migration: `V1__create_audit_events_table.sql`.
  - Table: `audit_events` in `audit_db`.
  - Runtime verification: Exactly **121 persisted events** confirmed in host PostgreSQL (`localhost:5432`).
- **Technical & Error Logging**:
  - [GlobalExceptionHandler.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/exception/GlobalExceptionHandler.java): Logs unhandled `Exception` at `log.error`. Validation and not-found errors are unlogged.

---

## 4. Business Activity Coverage Matrix

*Classification Guide:*
- **IMPLEMENTED AND VERIFIED**: Implemented in source code and proven by runtime persistence in `audit_db`.
- **IMPLEMENTED BUT NOT VERIFIED**: Implemented in source code, but no stored records found in `audit_db`.
- **PARTIALLY IMPLEMENTED**: Emitted in some workflows or missing critical details/payloads.
- **NOT IMPLEMENTED**: Operation occurs without emitting any business audit event.
- **NOT APPLICABLE**: Internal technical call with no standalone business domain significance.

| Service | Business Operation / Trigger | Endpoint / Event Name | Source File & Class | Status | Persistence Evidence in `audit_db` |
|---|---|---|---|---|---|
| **Job Service** | Create Job Requirement | `JOB_CREATED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **58 records** stored |
| **Job Service** | Update Job Requirement | `JOB_UPDATED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **4 records** stored |
| **Job Service** | Status Change (Draft/Active) | `JOB_STATUS_CHANGED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **9 records** stored |
| **Job Service** | Publish Requirement | `JOB_PUBLISHED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **3 records** stored |
| **Job Service** | Close Requirement | `JOB_CLOSED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **8 records** stored |
| **Job Service** | Reopen Requirement | `JOB_REOPENED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **3 records** stored |
| **Job Service** | Archive Requirement | `JOB_ARCHIVED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **3 records** stored |
| **Job Service** | Assign Recruiter to Job | `JOB_RECRUITER_ASSIGNED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **3 records** stored |
| **Job Service** | Remove Recruiter from Job | `JOB_RECRUITER_REMOVED` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Job Service** | Withdraw External Distribution | `JOB_DISTRIBUTION_WITHDRAWN` | [`JobController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/JobController.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Job Service** | Legacy Status Change | `JOB_STATUS_CHANGE` | Historical event record | **IMPLEMENTED AND VERIFIED** | **1 record** stored (Legacy) |
| **Job Service** | View Requirements Report | `GET /requirements-report` | [`AnalyticsController.java`](file:///c:/test-67/talenthiring-java/services/job-service/src/main/java/com/handigital/talenthiring/jobservice/controller/AnalyticsController.java) | **NOT IMPLEMENTED** | 0 records |
| **Application Service** | Candidate Submits Application | `APPLICATION_CREATED` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Application Service** | Recruiter Shares JD with Candidate | `APPLICATION_JD_SHARE` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Application Service** | Candidate Confirms JD | `APPLICATION_JD_CONFIRMED` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Candidate Declines JD | `APPLICATION_JD_DECLINED` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Application Service** | Recruiter Selects for Screening | `APPLICATION_SCREENING_SELECT` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Application Service** | Schedule L1 Technical Round | `APPLICATION_L1_SCHEDULE` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Application Service** | L1 Interviewer Feedback | `APPLICATION_L1_FEEDBACK` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | L1 Interview Selection | `APPLICATION_L1_SELECT` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Schedule L2 Technical Round | `APPLICATION_L2_SCHEDULE` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | L2 Interviewer Feedback | `APPLICATION_L2_FEEDBACK` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | L2 Interview Selection | `APPLICATION_L2_SELECT` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Schedule HR Fitment Round | `APPLICATION_HR_SCHEDULE` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Submit Candidate Logistics Form | `APPLICATION_LOGISTICS_SUBMITTED` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Application Service** | Send Dossier to Hiring Manager | `APPLICATION_HM_SEND` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Hiring Manager Approves Profile | `APPLICATION_HM_APPROVE` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Start Salary Negotiation | `APPLICATION_NEGOTIATION_START` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Final Candidate Selection Confirm | `APPLICATION_SELECTION_CONFIRM` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Application Status Changed | `APPLICATION_STATUS_CHANGED` | [`DomainEventLogger.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/event/DomainEventLogger.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Application Service** | Bulk Application Status Update | `POST /bulk-status` | [`ApplicationController.java`](file:///c:/test-67/talenthiring-java/services/application-service/src/main/java/com/handigital/talenthiring/applicationservice/controller/ApplicationController.java) | **PARTIALLY IMPLEMENTED** | Fires individual events, missing bulk batch audit |
| **Candidate Service** | Create Candidate Profile | `CANDIDATE_CREATED` | [`CandidateController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Candidate Service** | Update Candidate Profile | `CANDIDATE_UPDATED` | [`CandidateController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Candidate Service** | Delete Candidate Profile | `CANDIDATE_DELETED` | [`CandidateController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Candidate Service** | Transfer Candidate Recruiter | `CANDIDATE_TRANSFERRED` | [`CandidateController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Candidate Service** | Download Candidate Resume | `RESUME_DOWNLOADED` | [`CandidateController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Candidate Service** | Bulk Recruiter Reassignment | `POST /bulk` | [`CandidateRecruiterController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateRecruiterController.java) | **NOT IMPLEMENTED** | 0 records |
| **Candidate Service** | Export Candidate Data to CSV | `GET /export` | [`CandidateSearchController.java`](file:///c:/test-67/talenthiring-java/services/candidate-service/src/main/java/com/handigital/talenthiring/candidateservice/controller/CandidateSearchController.java) | **NOT IMPLEMENTED** | 0 records |
| **Document Service** | Upload Resume / Document | `DOCUMENT_UPLOADED` | [`DocumentController.java`](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/controller/DocumentController.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Document Service** | Download / View Document | `DOCUMENT_ACCESSED` | [`DocumentController.java`](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/controller/DocumentController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Document Service** | Delete Document | `DOCUMENT_DELETED` | [`DocumentController.java`](file:///c:/test-67/talenthiring-java/services/document-service/src/main/java/com/handigital/talenthiring/documentservice/controller/DocumentController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Interview Service** | Schedule Interview Round | `INTERVIEW_SCHEDULED` | [`InterviewController.java`](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) | **IMPLEMENTED AND VERIFIED** | **2 records** stored |
| **Interview Service** | Reschedule Interview Round | `INTERVIEW_RESCHEDULED` | [`InterviewController.java`](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Interview Service** | Cancel Interview Round | `INTERVIEW_CANCELLED` | [`InterviewController.java`](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Interview Service** | Submit Interview Scorecard | `INTERVIEW_FEEDBACK_SUBMITTED` | [`InterviewController.java`](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Interview Service** | Update Interview Scorecard | `INTERVIEW_FEEDBACK_UPDATED` | [`InterviewController.java`](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/controller/InterviewController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Offer Service** | Create Formal Job Offer | `OFFER_CREATED` | [`OfferController.java`](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/OfferController.java) | **IMPLEMENTED AND VERIFIED** | **1 record** stored |
| **Offer Service** | Issue Public Review Link | `OFFER_LINK_ISSUED` | [`OfferController.java`](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/OfferController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Offer Service** | Withdraw Job Offer | `OFFER_WITHDRAWN` | [`OfferController.java`](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/OfferController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Offer Service** | Candidate Accepts Offer | `OFFER_ACCEPTED` | [`PublicOfferController.java`](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/PublicOfferController.java) | **NOT IMPLEMENTED** | 0 records |
| **Offer Service** | Candidate Rejects Offer | `OFFER_REJECTED` | [`PublicOfferController.java`](file:///c:/test-67/talenthiring-java/services/offer-service/src/main/java/com/handigital/talenthiring/offerservice/controller/PublicOfferController.java) | **NOT IMPLEMENTED** | 0 records |
| **Auth Service** | Create Staff User | `USER_CREATED` | [`UsersController.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/UsersController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Auth Service** | Disable Staff User | `USER_DISABLED` | [`UsersController.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/UsersController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Auth Service** | Deactivate Staff User | `USER_DEACTIVATED` | [`UsersController.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/UsersController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Auth Service** | Create / Update RBAC Role | `ROLE_CREATED`, `ROLE_UPDATED` | [`RolesController.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/RolesController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Auth Service** | Delete RBAC Role | `ROLE_DELETED` | [`RolesController.java`](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/controller/RolesController.java) | **IMPLEMENTED BUT NOT VERIFIED** | 0 records |
| **Notification Service** | Dispatch Candidate Activation Email | Notification Intake | [`NotificationIntakeService.java`](file:///c:/test-67/talenthiring-java/services/notification-service/src/main/java/com/handigital/talenthiring/notificationservice/service/NotificationIntakeService.java) | **NOT IMPLEMENTED** | 0 records |
| **Notification Service** | Dispatch Interview Invitation Email | Notification Intake | [`NotificationIntakeService.java`](file:///c:/test-67/talenthiring-java/services/notification-service/src/main/java/com/handigital/talenthiring/notificationservice/service/NotificationIntakeService.java) | **NOT IMPLEMENTED** | 0 records |
| **AI Service** | AI Resume Parsing Operation | `POST /parse-resume` | [`resume_controller.py`](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/resume_controller.py) | **NOT IMPLEMENTED** | 0 records |
| **AI Service** | AI Candidate Match Scoring | `POST /match` | [`match_controller.py`](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/match_controller.py) | **NOT IMPLEMENTED** | 0 records |
| **AI Service** | AI Market Salary Calculation | `POST /market-salary` | [`market_salary_controller.py`](file:///c:/test-67/talenthiring-java/services/ai-service/app/api/controllers/market_salary_controller.py) | **NOT IMPLEMENTED** | 0 records |

---

## 5. Technical Error Logging Coverage Matrix

| Category | Description | Current Implementation Status | Current Log Level & Destination | Gap Details & Recommended Level |
|---|---|---|---|---|
| **Unhandled Server Errors** | Unhandled 500 exceptions in Spring controllers | **IMPLEMENTED AND VERIFIED** | `log.error("Unhandled exception", ex)` to stdout | Present in all `GlobalExceptionHandler` classes, but lacks MDC correlation ID and tenant context. **Retain ERROR**. |
| **HTTP Validation Failures** | JSR-380 `@Valid` failures (`MethodArgumentNotValidException`) | **NOT IMPLEMENTED** | **None** (Suppressed) | Client sends malformed JSON/invalid fields; controller returns HTTP 400. **Log at DEBUG / single-line INFO** (field & constraint reason without stack trace). Do not flood with WARN. |
| **Resource Not Found (404)** | Domain entities missing (`*NotFoundException`) | **NOT IMPLEMENTED** | **None** (Suppressed) | When IDs are not found, all services return 404 silently. **Log at DEBUG** (or INFO on critical business mutations). Do not log routine 404s at WARN. |
| **Business State Conflicts (409)** | Illegal workflow transitions or uniqueness collisions | **PARTIALLY IMPLEMENTED** | `log.warn` in 2 services, **None** in 6 services | Only `offer-service` and `auth-service` log collisions. **Log at WARN**: These represent actionable business anomalies (e.g. attempting to close an already closed job). |
| **Downstream Inter-Service Failures** | WebClient / RestTemplate upstream 5xx or timeout | **PARTIALLY IMPLEMENTED** | `log.error` in `job-service`, `log.warn` in `offer-service` | `interview-service` and `candidate-service` do not log root causes when upstream services fail. **Log at ERROR** (or WARN if graceful fallback exists). |
| **External Integration: Gemini API** | AI Model quota exhaustion / timeout / syntax errors | **PARTIALLY IMPLEMENTED** | `logger.warning(...)` to stdout | Catches `Exception`, logs exception class name only. **Log at WARN** with error classification, latency, and status code (no prompt PII). |
| **External Integration: ClamAV** | ClamAV daemon offline or infected file detected | **IMPLEMENTED AND VERIFIED** | `log.warn` in `ApplicationResumeIntake` | Logs malware rejection signature. When daemon is unreachable, returns 503. **Log at WARN** on daemon timeout/disconnect. |
| **External Integration: SMTP / Mail** | Mailpit / SMTP server failure or address refusal | **IMPLEMENTED AND VERIFIED** | `log.warn` in `SmtpEmailProvider` | Categorizes into `SMTP_TIMEOUT`, `SMTP_UNAVAILABLE`. **Retain WARN**. Delivery attempts tracked in `delivery_attempts` table. |
| **Database Connection Pool Exhaustion** | HikariCP pool exhaustion or timeout | **NOT IMPLEMENTED** | HikariCP internal log only | No application-level warning or connection wait-time metrics configured in `application.yaml`. **Log at ERROR** on acquisition timeout. |
| **Transaction Rollback Anomalies** | Spring `@Transactional` rollback triggers | **NOT IMPLEMENTED** | **None** | No transaction synchronization listeners or rollback logging in business service layers. **Log at WARN** on unexpected rollback. |
| **Message Delivery Retries** | In-memory retry loop exhaustion in `AuditClient` | **IMPLEMENTED AND VERIFIED** | `log.error("Audit event permanently failed")` | When 5 retries fail, logs to stdout and discards event. **Retain ERROR**; alert on buffer saturation. |
| **Background Scheduler Failures** | Failures in `AuditOutboxRelay`, `NotificationRelay` | **PARTIALLY IMPLEMENTED** | `log.error` in `AuditOutboxRelay` | Has exponential backoff, but lacks alerting when relay repeatedly fails across multiple iterations. **Log at WARN** on retry, **ERROR** on persistent stall. |
| **Slow Query & Operation Latency** | DB queries or HTTP calls exceeding 1000ms | **NOT IMPLEMENTED** | **None** | No latency monitoring, no `@Timed` metrics, no query execution threshold warnings. **Log at WARN** when execution exceeds threshold. |
| **Service Lifecycle Events** | Graceful shutdown, Eureka register/deregister | **PARTIALLY IMPLEMENTED** | Spring default INFO | Discovery health indicators are disabled (`cloud.discovery.client.health-indicator.enabled=false`). **Retain INFO**. |

---

## 6. Missing Logging Points

### 6.1 Critical Gaps in HTTP Exception Handlers
In Spring microservices, `GlobalExceptionHandler` acts as the safety net for operational diagnostics. Our source-code inspection reveals that across all Java microservices, error handling lacks balanced logging:
1. **`MethodArgumentNotValidException` (HTTP 400)**: When a frontend form or client passes invalid payload parameters, Spring catches the validation error, builds an `ApiErrorResponse`, and returns HTTP 400 without emitting any log statement.
   * *Recommendation*: Log a structured, single-line message at **`DEBUG`** (or concise **`INFO`**):
     `Validation failed on {apiEndpoint}: fields=[{field}: {defaultMessage}] (correlationId={correlationId})`.
   * *Do NOT* log full stack traces or indiscriminate `WARN` alerts for user input errors.
2. **`HttpMessageNotReadableException` (HTTP 400)**: When JSON is malformed or unparseable, Spring returns 400 without logging the parse exception or URI. Log at **`DEBUG`** with the root cause exception message.
3. **`*NotFoundException` (HTTP 404)**: Handled silently across `application-service`, `candidate-service`, `interview-service`, and `job-service`.
   * *Recommendation*: Log at **`DEBUG`** for routine queries. If a missing resource occurs during a state mutation (e.g. updating a non-existent candidate), log at **`INFO`**.
4. **Actionable State Conflicts (HTTP 409)**: Missing in 6 services.
   * *Recommendation*: Log at **`WARN`** with entity ID, current state, and attempted action.

### 6.2 Inter-Service Communication Timeouts
Services make inter-service HTTP calls using Spring `WebClient` or `RestTemplate`:
- [CandidateServiceClient.java](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/client/CandidateServiceClient.java) in `interview-service`: When calling `GET /api/v1/candidates/{id}`, timeouts result in generic 500 errors without logging the target URI, response status, or timeout duration.
- [ApplicationServiceClient.java](file:///c:/test-67/talenthiring-java/services/interview-service/src/main/java/com/handigital/talenthiring/interviewservice/client/ApplicationServiceClient.java) in `interview-service`: Does not log downstream connection refusal.

### 6.3 Missing Latency and Slow-Operation Logging
No microservice records execution time for:
- Database transactions (JPA / Hibernate repository operations).
- AI resume parsing (which can take 3–8 seconds).
- PDF document downloads and file streaming.
- External SMTP mail dispatch.

### 6.4 Missing Distributed Traceability (MDC)
[CorrelationIdFilter.java](file:///c:/test-67/talenthiring-java/services/api-gateway/src/main/java/com/handigital/talenthiring/apigateway/filter/CorrelationIdFilter.java) at the Gateway generates a UUID or validates incoming `X-Correlation-Id`. However:
- None of the 10 downstream services register a filter to read `X-Correlation-Id` and execute `MDC.put("correlationId", ...)`.
- None of the downstream services extract `tenantId` from JWT tokens into MDC.
- Standard Spring log statements emit: `2026-10-30T16:51:55.638+05:30 DEBUG 11348 --- [job-service] [nio-8082-exec-1] c.h.t.j.c.JobController : Updating job...` with zero correlation ID, tenant ID, or user ID!

---

## 7. Existing Audit Service Assessment

### 7.1 Ingestion & Query APIs
- **Ingestion**: `POST /api/v1/audit/events`
  - Validates `X-Internal-Service-Key` via [ServiceAuthenticationFilter](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/security/ServiceAuthenticationFilter.java).
  - Enforces `SCOPE_audit.events:write`.
  - Dedupes duplicate submissions on concurrent retries via unique constraint on `event_id` ([AuditController.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/controller/AuditController.java)).
- **Query**: `GET /api/v1/audit`
  - Supports searching by: `action`, `actor`, `entity_type`, `entity_id`, `source_service`, `outcome`, `tenant_id`, `from`, `to`, `limit`, `offset`.
  - Enforces `hasAuthority('audit.view')` and tenant isolation in [AuditEventSpecification.java](file:///c:/test-67/talenthiring-java/services/audit-service/src/main/java/com/handigital/talenthiring/auditservice/repository/AuditEventSpecification.java).
- **Single Event**: `GET /api/v1/audit/{id}` returns the full audit payload, metadata, previous value, new value, IP address, and user agent.

### 7.2 Database Persistence Verification
- PostgreSQL Host: `localhost:5432`, Database: `audit_db`, Table: `audit_events`.
- **Runtime Query Verification**: Exactly **121 rows** stored.
  - `job-service`: **94 records**
  - `application-service`: **20 records**
  - `interview-service`: **2 records**
  - `candidate-service`: **2 records**
  - `document-service`: **1 record**
  - `offer-service`: **1 record**
  - `auth-service`: **1 record** (legacy entry)
  - `notification-service`: **0 records**
  - `ai-service`: **0 records**
  - `api-gateway`: **0 records**
  - **Sum Total**: 94 + 20 + 2 + 2 + 1 + 1 + 1 = **121 rows**.

### 7.3 Delivery Reliability Comparison
```mermaid
graph TD
    subgraph Reliable Transactional Outbox
        AS_APP["application-service"] -->|1. Commit Mutation + AuditOutboxEvent| DB_APP[("application_db\naudit_outbox")]
        RELAY["AuditOutboxRelay\n(SKIP LOCKED, Backoff)"] -->|2. Poll & Deliver| AUDIT_SVC["audit-service (:8092)"]
    end

    subgraph Vulnerable In-Memory Buffers
        OTHER_SVCS["job-service, candidate-service,\ndocument-service, interview-service,\noffer-service, auth-service"] -->|offer| QUEUE["LinkedBlockingQueue\n(Capacity: 5000)"]
        QUEUE -->|Thread Pool Worker| AUDIT_SVC
        QUEUE -.->|LOST on container restart or crash!| CRASH["Data Loss"]
    end
```

- **Application Service**: Highly resilient. Events are committed in the same database transaction as business mutations. Outages in Audit Service do not lose events; `AuditOutboxRelay` drains them once recovered.
- **Other 6 Producer Services**: Fragile in-memory queues. Events are buffered in RAM. If the microservice process is killed, all buffered events are lost.
- **Audit Service Scope**: The Audit Service is designed for **business domain audit records** (who did what, to which entity, and when). It is **not** designed or suitable for high-frequency technical application logs, stack traces, HTTP debug logs, or query metrics. Technical logs require a dedicated logging pipeline.

---

## 8. Centralized Logging Architecture Recommendation

### 8.1 Technology Evaluation

| Architecture Option | Resource Footprint (RAM / CPU) | Operational Complexity | Local Dev Suitability | Search & UI Capabilities | Recommendation Verdict |
|---|---|---|---|---|---|
| **Grafana + Loki + Promtail** | **Low** (~150MB RAM for Loki, ~50MB for Promtail, ~80MB for Grafana) | **Very Low** (Single container for Loki, simple YAML config) | **Excellent** (Fits effortlessly in existing Docker Compose) | **High** (LogQL queries, log streams, grep, Grafana dashboards) | **RECOMMENDED** |
| **Elasticsearch + Logstash + Kibana (ELK)** | **Very High** (Min. 4GB RAM for ES heap alone + 1GB Logstash + 1GB Kibana) | **High** (Cluster state, indices, JVM heap tuning, shards) | **Poor** (Will cause Docker Desktop OOM kills alongside 10 microservices) | **High** (Full-text tokenized inverted index) | **NOT RECOMMENDED** |
| **Kafka + OpenSearch / ClickHouse** | **Extreme** (Zookeeper/KRaft, Kafka brokers, consumer services, cluster) | **High** (Message retention, partitions, offsets, topic management) | **Unusable locally** (Too heavy for development laptop) | **High** (Real-time analytics) | **NOT RECOMMENDED** |

### 8.2 Recommended Architecture: Grafana + Loki

```mermaid
flowchart LR
    subgraph Java Microservices
        MS1["auth-service"]
        MS2["job-service"]
        MS3["candidate-service"]
        MS4["application-service"]
        MS5["Other Services..."]
    end

    subgraph Fast Logging Pipeline
        MS1 & MS2 & MS3 & MS4 & MS5 -->|Standard JSON Stdout| DOCKER["Docker Engine Logging"]
        DOCKER -->|Container Logs| PROMTAIL["Promtail Agent\n(:9080)"]
        PROMTAIL -->|Push Chunks HTTP| LOKI["Grafana Loki\n(:3100)"]
        LOKI -->|LogQL Query Engine| GRAFANA["Grafana UI\n(:3000)"]
        LOKI -->|API Query /api/v1/query_range| AG["API Gateway / Frontend UI"]
    end
```

### Why Loki is the Optimal Fit for Local Development
1. **Low Footprint**: Loki does not index the entire text of every log message; it only indexes metadata labels (`service`, `level`, `tenantId`, `environment`). Message payloads are compressed into chunks.
2. **Seamless Correlation ID Search**: Loki's query language (`LogQL`) enables rapid regex and substring filtering (e.g. `{service="job-service"} |= "a1b2c3d4-..."`) without needing an inverted index.
3. **No Heavy Dependencies**: Runs as a lightweight Go binary in a single Docker container.
4. **Separation of Concerns**:
   - **Audit Service (`audit_db`)**: Remains the authoritative, immutable source for compliance, user activity, and business changes.
   - **Loki Pipeline**: Ingests high-volume operational logs, HTTP request/response metrics, exceptions, stack traces, and slow queries.

---

## 9. Common Logging Schema

### 9.1 Structured JSON Log Format
All microservices should output structured JSON to `stdout` using a unified Logback encoder (`net.logstash.logback.encoder.LoggingEventCompositeJsonEncoder` or Logback JSON layout).

```json
{
  "timestamp": "2026-10-30T17:15:00.123+05:30",
  "service": "job-service",
  "module": "jobs",
  "level": "ERROR",
  "thread": "http-nio-8082-exec-4",
  "logger": "com.handigital.talenthiring.jobservice.exception.GlobalExceptionHandler",
  "correlationId": "87b807e1-477b-458b-90f7-64213d2f9ef0",
  "tenantId": "tenant-handigital-01",
  "userId": "usr_99812",
  "action": "JOB_UPDATE",
  "entityType": "JOB",
  "entityId": "1042",
  "httpMethod": "PUT",
  "apiEndpoint": "/api/v1/jobs/1042",
  "httpStatus": 409,
  "executionDurationMs": 42,
  "message": "Invalid job status transition from CLOSED to DRAFT",
  "exception": {
    "type": "com.handigital.talenthiring.jobservice.exception.InvalidJobStatusTransitionException",
    "message": "Cannot transition job 1042 from CLOSED to DRAFT",
    "stackTrace": "com.handigital.talenthiring.jobservice.exception.InvalidJobStatusTransitionException: Cannot transition...\n\tat com.handigital.talenthiring.jobservice.service.JobService.updateStatus(JobService.java:184)"
  }
}
```

### 9.2 Required MDC (Mapped Diagnostic Context) Keys
Every incoming HTTP request must pass through a standardized `MdcLoggingFilter` that populates:
- `correlationId`: Read from incoming `X-Correlation-Id` header (or generated if missing).
- `tenantId`: Extracted from the validated JWT token (`tenant_id` claim) or `X-Tenant-Id` internal header.
- `userId`: Extracted from JWT token subject / `userId` claim.
- `userRole`: Extracted from JWT authorities.
- `clientIp`: Extracted from `X-Forwarded-For` or remote host.

---

## 10. Frontend Gap Analysis

### 10.1 Current State of `Audit.jsx`
The existing React page [Audit.jsx](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx) (`http://localhost:8080/audit`) is a minimal prototype:
- **API Call**: Hardcoded to `api.get("/audit?limit=200")`.
- **Columns**: Displays only `When`, `Actor`, `Action`, `Entity`, `Detail`.
- **Filtering**: **Zero filters** exist in the UI.

### 10.2 Identified Frontend Gaps

| Capability | Current Frontend State | Requirement for Complete Observability UI |
|---|---|---|
| **Service Filter** | **NOT IMPLEMENTED** | Dropdown to filter by service (`job-service`, `application-service`, `candidate-service`, etc.). |
| **Log Level Filter** | **NOT IMPLEMENTED** | Filter by `INFO`, `WARN`, `ERROR`, `DEBUG`. |
| **Date Range Filter** | **NOT IMPLEMENTED** | Date/time pickers for `from` and `to` timestamps (supported by backend API, missing in UI). |
| **Actor / User Filter** | **NOT IMPLEMENTED** | Search input to filter by user name or ID. |
| **Correlation ID Search** | **NOT IMPLEMENTED** | Text input to search for a specific `correlationId` across the entire lifecycle. |
| **Tabs / Category Split** | **NOT IMPLEMENTED** | Tab bar separating **Business Activities** (from Audit Service) vs **Application Logs & Errors** (from Logging Service). |
| **Event Detail Drawer** | **NOT IMPLEMENTED** | Slide-out drawer or modal showing full JSON payload, previous/new value diffs, IP address, and stack traces. |
| **Server-Side Pagination** | **NOT IMPLEMENTED** | UI currently fetches 200 items in bulk; needs server-side pagination (`limit` & `offset`). |
| **Live Polling / Refresh** | **NOT IMPLEMENTED** | Auto-refresh toggle (e.g. 10s, 30s) or manual Refresh button. |

---

## 11. Security Logging Exclusions

In accordance with strict logging, authentication security, and privacy standards:

1. **Existing Security Logging Remains Intact**:
   - The existing security auditing infrastructure, specifically [SecurityEventLogger.java](file:///c:/test-67/talenthiring-java/services/auth-service/src/main/java/com/handigital/talenthiring/authservice/security/SecurityEventLogger.java) in `auth-service`, will **not** be removed, impaired, or altered.
   - It remains dedicated to security and compliance audits within its isolated boundary.
2. **Permanent Exclusions from Activity & Technical Logs**:
   The general Application Activity and Technical Monitoring system must **strictly omit**:
   - User login and logout events (`USER_LOGIN`, `USER_LOGOUT`).
   - Authentication failures and invalid password attempts (`LOGIN_FAILED`). (Note: The single legacy row in `audit_db` is preserved as historical data only).
   - Passwords, plaintext credentials, OTP codes, and password reset tokens.
   - JWT validation details, signature verification keys, and private key material.
   - Access control rejections (HTTP 401 Unauthorized, HTTP 403 Forbidden).
   - Security intrusion and anomaly detection signals.
3. **Sensitive Data Redaction**:
   - `Authorization` header values (`Bearer eyJ...`) must be redacted as `Bearer [REDACTED_TOKEN]`.
   - Cookie headers (`JSESSIONID`, `token`, `session`) must be sanitized.
   - Candidate resume document binary content and Base64 payloads must **never** be logged in full. Only metadata (file name, file size, checksum, mime type) may be logged.

---

## 12. Implementation Risks

1. **Performance Overhead & Latency**:
   - Synchronous disk I/O or synchronous HTTP logging will degrade API latency. Logging must use asynchronous appenders (`ch.qos.logback.classic.AsyncAppender`) with bounded ring buffers.
2. **Log Flooding & Disk Saturation**:
   - In verbose mode, chatty debug logs or rapid-fire pollers can fill disk partitions. Log files must enforce size-based rolling policies (e.g. max 50MB per file, max 10 history files) and minimum log level of `INFO` in non-local environments.
3. **Queue Dropping in AuditClient**:
   - 6 services currently buffer up to 5,000 audit events in memory. Under high throughput, `retryQueue.offer(...)` will saturate, dropping business audit events. These services must migrate to persistent transactional outboxes in future phases.
4. **PII and Secret Leakage**:
   - Unhandled exception stack traces or request payload loggers could accidentally expose candidate PII (phone numbers, addresses) or JWT tokens. All logger formatters must incorporate a sanitizing filter similar to [SensitiveDataSanitizingFilter](file:///c:/test-67/talenthiring-java/services/ai-service/app/core/logging.py).

---

## 13. Phased Implementation Roadmap

```mermaid
flowchart TD
    P1["Phase 1: Gap Analysis\n(Completed - Current State)"] --> P2["Phase 2: Standardized Logback & MDC Filters\n(Java & Python Microservices - Zero New Containers)"]
    P2 --> P3["Phase 3: Lightweight Loki & Promtail Setup\n(Single-Container Loki in Compose - Low RAM)"]
    P3 --> P4["Phase 4: Frontend Activity & Logs UI\n(Filters, Tabs, Details, Correlation Search)"]
    P4 --> P5["Phase 5: End-to-End Verification & Verification Tests\n(Verification Across All Services)"]
```

### Phase 2: Standardized Logback & MDC Infrastructure (Zero Infrastructure Overhead)
- Create uniform `logback-spring.xml` across all 9 downstream Java microservices.
- Implement `MdcLoggingFilter` across all Java microservices to capture `X-Correlation-Id`, `tenantId`, and `userId`.
- Add structured JSON formatting (`logstash-logback-encoder`) writing to standard stdout.
- Refine `GlobalExceptionHandler` classes:
  - Log 5xx and downstream failures at `ERROR`.
  - Log actionable domain/concurrency conflicts (409) at `WARN`.
  - Log validation failures (400) and missing resources (404) at `DEBUG` or concise single-line `INFO`.
  - Retain security event logging unchanged.

### Phase 3: Lightweight Centralized Pipeline (Loki + Promtail)
- Add a single lightweight Grafana Loki container (`grafana/loki:latest`, ~150MB RAM limit) to `compose.yaml`.
- Configure Promtail to scrape Docker container stdout logs, parse JSON fields, and tag them with `service`, `level`, and `tenantId`.
- Add Gateway proxy route `/api/v1/logs` forwarding to Loki query API for frontend consumption.
- Zero Kafka, zero Elasticsearch, zero heavy cluster dependencies.

### Phase 4: Frontend Observability UI Enhancement
- Enhance [Audit.jsx](file:///c:/test-67/talenthiring-java/frontend/src/pages/Audit.jsx) to include:
  - Top-level tabs: **Business Activities** (Audit Service) and **System & Error Logs** (Loki / Logging Service).
  - Multi-parameter filter bar: Service dropdown, Date Range picker, Actor search, Log Level dropdown.
  - Correlation ID search bar.
  - Slide-out Event Detail Drawer rendering full metadata, JSON payloads, and stack traces.
  - Server-side pagination.

### Phase 5: Verification & Testing
- Execute end-to-end integration tests verifying log emission, correlation ID continuity across service hops, and UI rendering.

---

## 14. Testing and Runtime Verification Strategy

To guarantee the reliability and accuracy of the logging system, the following verification strategy will be executed:

1. **Unit & Controller Tests**:
   - Verify that `GlobalExceptionHandler` logs warnings and errors for every caught exception type using `OutputCaptureExtension` in Spring Boot tests.
   - Verify that `MdcLoggingFilter` populates and cleans up MDC context keys on every request thread.
2. **End-to-End Distributed Trace Verification**:
   - Trigger a complex recruitment workflow: Job Creation -> Recruiter Assignment -> Application Submission -> Interview Scheduling -> Offer Generation.
   - Assert that the exact same `X-Correlation-Id` is present in:
     - The Gateway access log.
     - The Job Service log.
     - The Application Service transactional outbox.
     - The Interview Service log.
     - The Audit Service database record in `audit_events`.
3. **Exception Path Testing**:
   - Send intentionally malformed JSON to each microservice (e.g. invalid date format, missing mandatory recruiter ID).
   - Verify that HTTP 400 is returned AND a corresponding `DEBUG` / concise `INFO` log entry is captured without high-severity false alarms.
4. **Resilience & Outage Testing**:
   - Stop the Audit Service container and perform business operations in `application-service`.
   - Verify that business mutations succeed without failure.
   - Restart the Audit Service and verify that `AuditOutboxRelay` drains all events into `audit_events` without loss or duplication.
5. **UI Component Testing**:
   - Execute Vitest suite in `frontend/` testing filter interaction, tab switching, and detail drawer rendering.

---

*End of Phase 1 Application Logging Gap Analysis Report.*
