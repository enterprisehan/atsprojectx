# Job Service

Job requisition and internal job-lifecycle microservice for the
Talent Hiring platform.

## Overview

`job-service` is a Spring Boot (4.1.1, Java 21) microservice responsible for:

- Creating, updating, and versioning job requisitions
- Tracking the internal job lifecycle (`ACTIVE` / `HOLD` / `CLOSED`, plus
  the `ARCHIVED` soft delete); there is no approval workflow
- Assigning and managing recruiters against a job
- Attaching a job-description (JD) document to a job, stored via
  `document-service`
- Recording job versions and a status history of every lifecycle change
  (legacy approval history stays readable)

It is one of several independently deployable services in the
`talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16                                |
| Migrations          | Flyway                                       |
| Security / JWT      | Spring Security + JJWT (`io.jsonwebtoken`) — RS256 token verification |
| Inter-service HTTP  | Spring `RestClient` (to `document-service`)  |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../jobservice/
├── JobServiceApplication.java   # Spring Boot entry point
├── client/                      # DocumentServiceClient — JD document upload/validate/delete
├── config/                      # RestClient, JWT, Security configuration
├── controller/                  # REST controller (JobController)
├── dto/                         # Request/response payloads
├── entity/                      # JPA entities (Job, JobVersion, JobRecruiter, ...)
├── exception/                   # Domain exceptions + global handler
├── mapper/                      # Entity <-> DTO mapping (JobMapper)
├── repository/                  # Spring Data JPA repositories
├── security/                    # JWT verification filter, AuthenticatedUser principal
└── service/                     # Business logic (JobService, JdDocumentTypeSniffer)

src/main/resources/
├── application.yaml             # Service configuration
├── keys/                        # auth-service public key (dev fixture)
└── db/migration/                # Flyway SQL migrations (V1–V9)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | — | `8082` | HTTP port |
| `spring.datasource.url` / `username` / `password` | `JOB_DB_URL` / `JOB_DB_USERNAME` / `JOB_DB_PASSWORD` | `jdbc:postgresql://localhost:5432/job_db` / `job_user` / `job_password` | Database connection |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `spring.flyway.locations` | — | `classpath:db/migration` | Migration scripts |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | *(empty → bundled dev key)* | auth-service's RSA public key, used to verify incoming access tokens |
| `document-service.base-url` | `DOCUMENT_SERVICE_URL` | `http://localhost:8085` | Base URL for the JD-document upload/validate/delete client |
| `application-service.base-url` | `APPLICATION_SERVICE_URL` | `http://localhost:8084` | Per-job pipeline counts for the requirements report |
| `auth-service.base-url` | `AUTH_SERVICE_URL` | `http://localhost:8081` | User display names for the requirements report |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`job-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

No bundled `docker-compose.yml` is provided for this service; point it at a
local or shared PostgreSQL instance with a `job_db` database and matching
`job_user` / `job_password` credentials (or override via `spring.datasource.*`).

## Service registration (Eureka)

Same design as application-service
([its README](../application-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`JOB-SERVICE`** with hostname `job-service` and port 8082
(`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every 30 s;
callers should use `job-service`, and the entry's `ipAddr` field is informational
only. A graceful shutdown deregisters it. Off by default, so native runs and tests
behave as before.

- **Registration only.** It does not fetch the registry. The three outbound
  clients (document-service, application-service, auth-service) keep their
  configured base URLs and timeouts and forward the caller's `Authorization`
  header exactly as before; none of them is load-balanced or carries the
  registry's credentials (`OutboundClientsUnaffectedByEurekaTest`).
- **No startup dependency.** The service starts and stays healthy whether or not
  the registry is reachable; the client retries in the background. Registry state
  never changes `/actuator/health` (the `eureka` and discovery health indicators
  are off), because this health check gates the gateway's start.
- **Credentials.** discovery-server's *client* account, never its dashboard
  account. With registration on and either value missing, startup fails naming
  the variable (no defaults). In Docker the password is the file
  `config/eureka-registry.password` from `dev-secrets`, read through the config
  tree; it is in no environment variable, Compose file or image. The Basic header
  is added only by the Eureka client's own transport (`EurekaRegistryClientConfig`).
- **Never in the URL.** The Netflix Eureka client logs its endpoint URL, user info
  included, whenever a registry call fails, so `defaultZone` stays
  credential-free.
- **Tests** never reach a real registry or a real downstream service:
  `TestDatabaseIsolation` turns Eureka off and points it nowhere unless a test
  sets `test-support.eureka-stub=true` with a `127.0.0.1` stub
  (`testsupport/EurekaStub`), and forces the downstream URLs to `127.0.0.1:9`
  unless a test sets `test-support.downstream-stubs=true` with `127.0.0.1`
  recorders. This module runs its test classes in one JVM, so every
  Eureka-enabled test class is `@DirtiesContext`: its context, and with it the
  Eureka client, is closed when the class ends.

## Running Locally

```bash
# from services/job-service
./mvnw spring-boot:run   # run the service (port 8082)
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_jobs.sql` | `jobs` table |
| `V2__create_job_requirements.sql` | `job_requirements` table |
| `V3__extend_jobs_for_lifecycle_and_workflow.sql` | Adds lifecycle/workflow columns to `jobs` |
| `V4__create_job_interview_round_configurations.sql` | `job_interview_round_configurations` table |
| `V5__create_job_recruiters.sql` | `job_recruiters` join table |
| `V6__create_job_versions.sql` | `job_versions` table (version history/audit) |
| `V7__create_job_approval_history.sql` | `job_approval_history` table |
| `V8__add_required_skills_to_job_versions.sql` | Adds `required_skills` to `job_versions` (previously dropped from version snapshots) |
| `V9__add_jd_document_id_to_jobs.sql` | Adds `jd_document_id` (UUID, no FK) to `jobs` — references a document owned by `document-service` |
| `V10__add_client_to_jobs.sql` | Adds `client` to `jobs` |
| `V11__add_client_to_job_versions.sql` | Adds `client` to `job_versions` |
| `V12__make_job_hiring_manager_optional.sql` | `jobs.hiring_manager_user_id` becomes nullable (a hiring manager can be assigned later) |
| `V13__create_job_distributions.sql` | `job_distributions` table (per-job publishing state per channel) |
| `V14__default_jobs_published.sql` | Updates default job status column value to `PUBLISHED` and sets existing active drafts to `PUBLISHED` |
| `V15__job_lifecycle_active_hold_closed.sql` | Stage 1 lifecycle: maps `DRAFT`/`PENDING_APPROVAL`/`APPROVED`/`PUBLISHED` → `ACTIVE` and `ON_HOLD` → `HOLD` (`CLOSED`, `ARCHIVED` unchanged); new status constraint and default `ACTIVE`; keeps the old `published_at` unchanged as `legacy_published_at` and adds `activated_at` = `created_at` (a job is ACTIVE from creation); creates `job_status_history` with a `MIGRATED` row (holding the legacy value) for every changed job |

### Rollout (V15)

V15 changes the `jobs` schema and status values in a way older builds cannot
handle, so this release is forward-only:

- **What V15 changes:** `published_at` is renamed to `legacy_published_at`, a
  new `activated_at` column is added, and `status` accepts only `ACTIVE`,
  `HOLD`, `CLOSED` and `ARCHIVED` (`DRAFT`, `PENDING_APPROVAL`, `APPROVED`,
  `PUBLISHED` and `ON_HOLD` are rejected by the check constraint).
- **The previous job-service image cannot run against a migrated `job_db`.**
  Its schema validation expects `published_at`, and it cannot read the new
  status values. Redeploying the previous image does not undo V15.
- **Back up `job_db` before rollout.** Recovery is restore-based: to go back,
  restore the pre-V15 backup and redeploy the previous images together.
- **Deploy job-service and the API Gateway together**, both built from the
  same commit. The API Gateway image contains the built frontend, and the UI
  and backend must match: an older frontend sends `PUBLISHED` / `ON_HOLD`,
  which the new job-service rejects with `400 MALFORMED_REQUEST_BODY` (and its
  job pickers, which look for `PUBLISHED`, would show no jobs). The same
  applies to a Vite dev frontend run against a job-service of another version.
- job-service applies V15 automatically on startup (Flyway), so starting the
  new image against a database migrates it.

### Key Domain Model

**Job** — the core requisition entity (tenant-scoped), including:
title, description, `status`, `employmentType`, `workMode`, location,
department, experience range, salary range/currency, shift timings, notice
period, contract duration, number of positions, an optional `jdDocumentId`
reference, and more.

| Enum | Values |
|---|---|
| `JobStatus` | `ACTIVE`, `HOLD`, `CLOSED` (business lifecycle), `ARCHIVED` (soft delete only) |
| `JobStatusAction` (on `JobStatusHistory`) | `CREATED`, `HOLD`, `RESUME`, `CLOSE`, `REOPEN`, `ARCHIVE`, `MIGRATED` |
| `EmploymentType` | `FULL_TIME`, `PART_TIME`, `CONTRACT`, `INTERNSHIP`, `TEMPORARY` |
| `WorkMode` | `ONSITE`, `REMOTE`, `HYBRID` |
| `HiringLevel` | `FRESHER`, `EXPERIENCED` |
| `RequirementType` (on `JobRequirement`) | `REQUIRED`, `PREFERRED` |
| `ApprovalAction` (on `JobApprovalHistory`, legacy, read-only) | `SUBMITTED`, `APPROVED`, `CHANGES_REQUESTED` |

Related entities: `JobRequirement`, `JobRecruiter` (recruiter assignment),
`JobVersion` (point-in-time snapshot for history, now including
`requiredSkills`), `JobStatusHistory` (every internal status change: action,
previous/new status, optional reason, actor, time), `JobApprovalHistory`
(legacy approval records, read-only; statuses kept as stored strings),
`JobInterviewRoundConfiguration`.

## API

Base path: `/api/v1/jobs`

| Method | Path | Permission | Description |
|---|---|---|---|
| POST | `` | `job.manage` | Create a new job (persisted as `ACTIVE`; any client-supplied status is ignored), optionally attaching a JD document |
| GET | `/{jobId}` | authenticated | Get a job by id |
| GET | `/{jobId}/role` | authenticated | Get the job's role summary |
| GET | `` | authenticated | List/search jobs (paged, filterable) |
| PUT | `/{jobId}` | `job.manage` | Update a job (only while editable); replaces/clears the JD document |
| PATCH | `/{jobId}/status` | `job.manage` | Hold, resume or close: `{ "status": "HOLD" \| "ACTIVE" \| "CLOSED", "reason": "optional" }` |
| POST | `/{jobId}/reopen` | `job.manage` | Reopen a `CLOSED` job (the only way back to `ACTIVE`); optional `{ "reason": "..." }` |
| DELETE | `/{jobId}` | `job.manage` | Archive a job (soft-delete) |
| GET | `/{jobId}/recruiters` | authenticated | List recruiters assigned to a job |
| POST | `/{jobId}/recruiters` | `job.manage` | Assign a recruiter to a job |
| DELETE | `/{jobId}/recruiters/{userId}` | `job.manage` | Remove a recruiter from a job |
| GET | `/{jobId}/versions` | authenticated | List version history (paged) |
| GET | `/{jobId}/versions/{versionNumber}` | authenticated | Get a specific historical version |
| GET | `/{jobId}/approval-history` | authenticated | Legacy approval records from before the workflow was retired (paged, read-only) |
| GET | `/{jobId}/report` | `job.manage`, the job's hiring manager, or an assigned recruiter | Per-job report: the job, its recruiters, and a list of sections not migrated yet (pipeline totals, offers, activity) |
| GET | `/{jobId}/distributions` | authenticated | Publishing state per channel (`HAN_CAREERS`, `LINKEDIN`) |
| POST | `/{jobId}/distributions/publish` | `job.manage` | Publish to `{ "channels": [...] }` |
| POST | `/{jobId}/distributions/withdraw` | `job.manage` | Withdraw from `{ "channels": [...] }` |

**Response shapes.** `GET /{jobId}`, `POST ""`, `PUT /{jobId}`,
`PATCH /{jobId}/status`, `POST /{jobId}/reopen` and `DELETE /{jobId}` return a
bare `JobResponse`. The list, report, distributions and analytics endpoints
wrap their body in `{ "status": "success", "message": null, "data": ... }`.
`JobResponse` is camelCase (`title`, `status`, `hiringManagerUserId`,
`recruiters[].recruiterUserId`, ...); job ids are UUIDs.

**Assignments.** Create and update take `hiringManagerUserId` (integer or
`null`) and `recruiterUserIds` (integer array). On update, `null` clears the
hiring manager and `recruiterUserIds` replaces the whole recruiter set.

### Requirements report — `GET /api/v1/analytics/requirements-report`

The migrated Python `GET /analytics/requirements-report`: one row per job in
the caller's tenant, with its owners and pipeline counts. Served by
`AnalyticsController` / `RequirementsReportService`.

- **Permission:** `analytics.view`. Tenant-wide: no per-job recruiter or
  hiring-manager filtering, matching the Python report.
- **Order:** `updatedAt` descending, then id. Not paged.
- **Row** (`RequirementReportRow`, snake_case because the frontend Reports
  page reads these keys): `id`, `role`, `client`, `department`,
  `hiring_manager`, `recruiter`, `posted_by`, `job_status`,
  `no_of_positions`, `date_created` (`YYYY-MM-DD`), `candidates`,
  `in_pipeline`, `progressed`, `rejected`, `hired`.
- **Owners** are display names. Ids are collected from all jobs and resolved
  in **one** call to auth-service `GET /users/names`; an id that does not
  resolve shows as `User #<id>`. A job with no hiring manager or recruiters
  gets `""`; multiple recruiters are joined with `", "`.
- **Counts** come from **one** call to application-service
  `GET /applications/job-summary`. A job with no applications gets zeros.
- **Failure:** if either downstream call fails, or there is no caller token
  to forward, the request fails with **502 `DOWNSTREAM_UNAVAILABLE`**
  (`DownstreamDataUnavailableException`) rather than showing zeros or blank
  owners. A tenant with no jobs returns `[]` without any downstream call.
- `no_of_positions` is `Job.numberOfPositions` (total openings); Python
  stored the seats still open.

### Internal Job Lifecycle

```
(create) --> ACTIVE <--PATCH--> HOLD
               |                  |
               +--PATCH--> CLOSED <--PATCH
                             |
                             +--POST /reopen--> ACTIVE
```

- A job is `ACTIVE` as soon as it is created. There is no approval workflow;
  the former `submit-for-approval`, `approve` and `request-changes` actions
  are retired (they now answer 404) and nothing writes `job_approval_history`
  any more. Its old rows stay readable through `GET /{jobId}/approval-history`.
- `PATCH /{jobId}/status` allows `ACTIVE → HOLD | CLOSED` and
  `HOLD → ACTIVE | CLOSED`. `CLOSED → ACTIVE` is only possible through
  `POST /{jobId}/reopen`. Any other move is `409 INVALID_STATUS_TRANSITION`;
  an unknown or retired status value (`PUBLISHED`, `ON_HOLD`, ...) is
  `400 MALFORMED_REQUEST_BODY`.
- Asking for the job's current status (or reopening an `ACTIVE` job) is a
  successful no-op and adds no history.
- `closedAt` is set when a job is closed and cleared when it is reopened.
  `activatedAt` is when the job became `ACTIVE`, i.e. its creation time.
- Edits, status changes, reopen and archive read the job with a pessimistic
  write lock (`@Lock(PESSIMISTIC_WRITE)`), which Hibernate 7 on PostgreSQL
  issues as `SELECT ... FOR NO KEY UPDATE`. Two such locks on the same job
  conflict, so concurrent writes to one job run one after the other and an
  edit can never write back a stale status. The lock does not block inserts
  into child tables (recruiters, versions, history) that only reference the
  job. A waiting writer has no lock timeout of its own; it waits until the
  holder's transaction ends.
- `ARCHIVED` is not a lifecycle status: only `DELETE /{jobId}` sets it, and an
  archived job never changes status again.
- Every status change (including creation, recorded as `null → ACTIVE`, and
  archiving) adds a `job_status_history` row with the actor from the JWT and
  the optional reason. Content edits add `job_versions` rows.
- Internal status is independent of external publication: an `ACTIVE` job is
  not published anywhere until it is distributed (see `/distributions`).

### JD Document Attachment

`CreateJobRequest` / `UpdateJobRequest` accept either:

- `jdDocument` — an inline base64-encoded file (max 10MB). `JdDocumentTypeSniffer`
  detects PDF/DOC/DOCX/plain-text from magic bytes (the field has no
  filename/content-type of its own), then `JobService` uploads it to
  `document-service` under the job's id and stores the returned
  `jdDocumentId`, or
- `jdDocumentId` — a reference to a document already uploaded elsewhere,
  which is validated (`document-service`'s tenant check) before being
  accepted.

On update, replacing or omitting the field uploads the new document (or
clears the reference) and deletes the previous one from `document-service`;
deletion failures are logged but never fail the request.

## Security Model

- **Authentication**: `JwtService` verifies RS256 access tokens issued by
  `auth-service` using its public key (loaded by `JwtConfig` from
  `AUTH_JWT_PUBLIC_KEY`, falling back to the bundled dev key under
  [`src/main/resources/keys/`](src/main/resources/keys/README.md)).
  job-service never issues tokens and never holds a private key.
  `JwtAuthenticationFilter` builds an `AuthenticatedUser` principal
  (userId, username, userType, tenantId, permissions) from the token's
  claims. Legacy `X-Tenant-Id` / `X-User-Id` headers are no longer trusted
  or read anywhere.
- **Authorization**: `SecurityConfig` requires authentication on every
  endpoint except `/actuator/health`; mutating endpoints are additionally
  gated with `@PreAuthorize("hasAuthority('job.manage')")` or
  `hasAuthority('job.approve')`, checked against the `permissions` claim
  auth-service embedded in the token.
- **Cross-tenant isolation**: reads for a job outside the caller's tenant
  return `404 Not Found`, not `403 Forbidden`.

## Error Handling

Domain exceptions (`JobNotFoundException`, `JobVersionNotFoundException`,
`JobRecruiterNotFoundException`, `JobNotEditableException`,
`InvalidJobStatusTransitionException`, `InvalidRequestParameterException`,
`DuplicateRecruiterAssignmentException`, `ExternalServiceException`) are
translated to consistent `ApiErrorResponse` JSON payloads by
`GlobalExceptionHandler`, alongside standard Spring Security exceptions
(`AccessDeniedException` → 403, `InsufficientAuthenticationException` → 401).

## Integration Notes

`job-service` verifies auth-service-issued JWTs in-process (no outbound HTTP
call to auth-service for that) and calls `document-service` over HTTP to
upload, validate, and delete JD documents, forwarding the caller's own
bearer token rather than a service account so document-service enforces its
own tenant/permission checks under the original caller's identity.

For the requirements report it also calls application-service
(`ApplicationServiceClient`) and auth-service (`AuthUserLookupClient`) the
same way. A failure in either is a 502 for that report only;
`ExternalServiceException` from the document client keeps its 503 mapping.

## Recent changes

- **Requirements report** (`GET /api/v1/analytics/requirements-report`): new
  `AnalyticsController`, `RequirementsReportService`, `RequirementReportRow`,
  the two clients above, `DownstreamDataUnavailableException` (→ 502), and
  repository queries `JobRepository.findByTenantIdOrderByUpdatedAtDescIdAsc`
  and `JobRecruiterRepository.findByTenantIdOrderByAssignedAtAsc`. No schema
  change. Tests: `RequirementsReportServiceTest`, `ReportClientsTest`,
  `AnalyticsControllerTest`, `AnalyticsDownstreamUnavailableTest`.
- `TestDatabaseIsolation` also points `application-service.base-url` and
  `auth-service.base-url` at an unreachable port during tests.
- The frontend now reads the bare `GET /jobs/{id}` body correctly; no
  job-service change was needed for that.
