# Application Service

Candidate-application pipeline microservice for the Talent Hiring platform.

## Overview

`application-service` owns the `Application` entity — the record of a
specific candidate applying to a specific job — and drives it through a
large recruiting-workflow state machine (screening, interview rounds,
offer, onboarding, and terminal/administrative states). It does not store
resume bytes, job data, or candidate data itself: it calls out to
`candidate-service`, `job-service`, and `document-service` over REST for
those, forwarding the caller's own bearer token so each downstream service
enforces its own tenant/permission checks under the original caller's
identity (never a service account).

It also exposes two public, token-authenticated (not JWT) candidate-facing
flows that don't require a staff login: JD confirmation and interview
logistics submission.

It is one of several independently deployable services in the
`talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16                                |
| Migrations          | Flyway                                       |
| Security / JWT      | Spring Security + JJWT — RS256 verification of staff tokens; a separately-keyed HS256 scheme for public candidate tokens |
| Inter-service HTTP  | Spring `RestClient` (to `candidate-service`, `job-service`, `document-service`) |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../applicationservice/
├── ApplicationServiceApplication.java   # Spring Boot entry point
├── client/                              # CandidateServiceClient, JobServiceClient, DocumentServiceClient
├── config/                              # RestClient, JWT, Security configuration
├── controller/                          # ApplicationController, LogisticsController
├── document/exception/                  # DocumentNotFoundException
├── dto/                                 # Request/response payloads
├── entity/                              # Application, ApplicationStatusHistory
├── event/                               # Domain events (logged, not published to a broker)
├── exception/                           # Domain exceptions + global handler
├── mapper/                              # Entity <-> DTO mapping (ApplicationMapper)
├── repository/                          # Spring Data JPA repositories
├── security/                            # JWT verification, AuthenticatedUser, PublicTokenService
└── service/                             # Business logic (ApplicationService, ApplicationStatus, ResumeTypeSniffer)

src/main/resources/
├── application.yaml                     # Service configuration
├── keys/                                # auth-service public key (dev fixture)
└── db/migration/                        # Flyway SQL migrations (V1–V9)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | — | `8084` | HTTP port |
| `spring.datasource.url` | `APPLICATION_DB_URL` | `jdbc:postgresql://localhost:5432/application_db` | Database connection (`application_user`) |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `spring.flyway.locations` | — | `classpath:db/migration` | Migration scripts |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | *(empty → bundled dev key)* | auth-service's RSA public key, used to verify staff access tokens |
| `application.public-token.secret` | `APPLICATION_PUBLIC_TOKEN_SECRET` | *(dev-only placeholder — must be overridden)* | HMAC secret for the public logistics/JD-confirmation tokens (deliberately separate from the staff JWT keypair) |
| `candidate-service.base-url` | `CANDIDATE_SERVICE_URL` | `http://localhost:8083` | Candidate lookup client |
| `job-service.base-url` | `JOB_SERVICE_URL` | `http://localhost:8082` | Job lookup client |
| `document-service.base-url` | `DOCUMENT_SERVICE_URL` | `http://localhost:8085` | Resume upload/download client |
| `auth-service.base-url` | `AUTH_SERVICE_URL` | `http://localhost:8081` | Caller display-name lookup for recruiter work queues |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`application-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`APPLICATION-SERVICE`** with hostname
`application-service` and port 8084 (`EUREKA_INSTANCE_HOSTNAME`, never the
container ID), and renews every 30 s. Callers should use `application-service`,
the hostname that every registry URL in the entry carries. The entry's `ipAddr`
field, which Eureka always fills in (here the container's address on one of its
networks), is informational only. A graceful shutdown deregisters it. It only
registers: it does not fetch the registry, and no call of this service goes
through discovery. Off by default, so native runs and tests behave as before.

- **No startup dependency.** The service starts and stays healthy whether or not
  the registry is reachable; the client retries in the background. Registry state
  never changes `/actuator/health` (the `eureka` and discovery health indicators
  are off), because this health check gates the gateway's start.
- **Credentials.** discovery-server's *client* account, never its dashboard
  account. With registration on and either value missing, startup fails naming
  the variable (no defaults). In Docker the password is the file
  `config/eureka-registry.password` from `dev-secrets`, read through the config
  tree; it is in no environment variable, Compose file or image.
- **Never in the URL.** The Netflix Eureka client logs its endpoint URL, user info
  included, whenever a registry call fails, so `EurekaRegistryClientConfig` sends
  the account as a Basic header instead and `defaultZone` stays credential-free.
  `EurekaUnreachableRegistryTest` exercises that log line and checks it.
- **Tests** never reach a real registry: `TestDatabaseIsolation` turns Eureka off
  and points it nowhere unless a test sets `test-support.eureka-stub=true` with a
  `127.0.0.1` stub (`testsupport/EurekaStub`).

## Running Locally

```bash
# from services/application-service
./mvnw spring-boot:run   # run the service (port 8084)
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_applications_table.sql` | `applications` table (candidate/job reference, status, JSONB answers/screening/logistics) |
| `V2__align_application_fields.sql` | `source` required, `status` defaults to `SCREENING`, resume column converted to `BYTEA` |
| `V3__add_tenant_id_to_applications.sql` | Adds `tenant_id`, backfilled, made required |
| `V4__tenant_aware_application_unique_constraint.sql` | Unique constraint becomes tenant-aware `(tenant_id, candidate_id, job_id)` |
| `V5__document_reference_migration.sql` | Local `documents` table + `resume_document_id`; migrates existing binary resumes into it, drops the old `resume` column |
| `V6__create_application_status_history.sql` | `application_status_history` audit trail table |
| `V7__partial_unique_duplicate_constraint.sql` | Replaces the full unique constraint with a partial index excluding duplicate-flagged rows |
| `V8__drop_local_documents_table.sql` | Drops the local `documents` table now that `document-service` owns it |
| `V9__add_candidate_and_job_display_snapshot.sql` | Adds `candidate_name`/`job_title` snapshot columns for the public, tokenless candidate pages |
| `V10__create_candidate_account_provisioning_outbox.sql` | `candidate_account_provisioning_outbox` transactional outbox table for candidate portal user provisioning |
| `V11__add_job_description_snapshot.sql` | Adds `job_description` and `jd_document_id` snapshot columns for the public JD confirmation page |

## Domain Model

- **`Application`** — `candidateId`, `tenantId`, `jobId`, `source`,
  `candidateName`/`jobTitle` (display snapshot), `status`,
  `resumeDocumentId` (reference into `document-service`, no FK),
  `answers`/`aiScreeningResult`/`logistics` (JSONB), `logisticsSubmittedAt`,
  `jdConfirmedAt`, `duplicate`.
- **`ApplicationStatusHistory`** — immutable audit row per transition:
  from/to status, action, reason, actor, correlation id.
- **`ApplicationStatus`** — the pipeline state machine: `SCREENING`,
  `SCREEN_REJECTED`, `SCREENING_SELECTED`, `HIRING_MANAGER_REVIEW`,
  `JD_SHARED`, `JD_CONFIRMED`, `JD_DECLINED`, `L1_SCHEDULE`, `L1_FEEDBACK`,
  `L1_SELECTED`, `L1_REJECTED`, `L2_SCHEDULE`, `L2_FEEDBACK`,
  `L2_SELECTED`, `L2_REJECTED`, `HR_ROUND`, `MANAGERIAL_ROUND`,
  `NEGOTIATION`, `SELECTED`, `OFFER_REJECTED`, `OFFER_DECLINED`,
  `CANDIDATE_RESCHEDULE`, `PANEL_RESCHEDULE`, `NO_SHOW`,
  `CANDIDATE_NO_SHOW`, `HOLD`, `CANDIDATE_HOLD`, `DROP`, `DUPLICATE`,
  `OFFER_ACCEPTED`, `RATE_CARD_SENT`, `RATE_CARD_ACCEPTED`, `ON_BOARDED`,
  `MOVED_TO_HRMS`, `MOVED_TO_FREELANCER`.

## API

### Applications — `/api/v1/applications` (staff, JWT-authenticated)

| Method | Path | Permission | Description |
|---|---|---|---|
| POST | `` | `candidate.create` | Create a new application |
| GET | `/{applicationId}` | `candidate.view` | Get an application by id |
| GET | `` | `candidate.view` | List all applications |
| PATCH | `/{applicationId}/status` | resolved per-transition | Advance the workflow (`{action, reason}`, or legacy `{status}`) |
| GET | `/{applicationId}/actions` | `candidate.view` | Transitions available to the caller: `[{ action, target, permission, reasonRequired }]` |
| GET | `/{applicationId}/timeline` | `candidate.view` | Status history for one application |
| GET | `/{applicationId}/resume` | `candidate.view` | Download the application's resume (proxied from `document-service`) |
| GET | `/by-candidate/{candidateId}/job/{jobId}` | `candidate.view` | The application for one candidate and job |
| GET | `/by-candidate/{candidateId}` | `candidate.view` | All applications of a candidate |
| GET | `/by-candidates?ids=1,2,3` | `candidate.view` | Applications for several candidates (the Candidates list joins on this) |
| GET | `/by-job/{jobId}` | `candidate.view` | Applications for a job |
| GET | `/by-status/{status}` | `candidate.view` | Applications in a status |
| POST | `/bulk-status` | `bulk.manage` | `{ applicationIds, status }` across several applications |
| GET | `/queues` | `candidate.view` | Work-queue counts, scoped when the JWT `userType` is exactly `RECRUITER` or `HIRING_MANAGER` |
| GET | `/queues/{key}?page&size` | `candidate.view` | One work queue's items (paged) |
| GET | `/job-summary` | `analytics.view` | Pipeline counts per job (see below) |

Staff endpoints wrap their body in `{ "status": "success", "message": null, "data": ... }`.
The public JD-confirmation and logistics endpoints below return bare bodies.
Every query is scoped to the tenant in the caller's token.

### Per-job pipeline counts — `GET /api/v1/applications/job-summary`

Backs job-service's requirements report. One grouped query
(`countByJobAndStatus`: job, status, count) for the caller's tenant; no
application rows are loaded. Returns
`[{ jobId, total, inPipeline, progressed, rejected, hired }]`, sorted by
`jobId`. Jobs with no applications are absent.

Each status is classified by `PipelineOutcome`, a port of the Python
`app/domain/funnel.py`:

| Outcome | Statuses |
|---|---|
| progressed | `SCREENING_SELECTED`, `JD_CONFIRMED`, `L1_SELECTED`, `L2_SELECTED`, `SELECTED`, `RATE_CARD_ACCEPTED`, `OFFER_ACCEPTED`, `ON_BOARDED`, `MOVED_TO_HRMS`, `MOVED_TO_FREELANCER` |
| rejected | status contains `REJECT`, `DECLINE`, `DROP`, `DUPLICATE` or `NO SHOW` (underscores are read as spaces, so `NO_SHOW` and `CANDIDATE_NO_SHOW` match) |
| hired | `OFFER_ACCEPTED`, `ON_BOARDED`, `MOVED_TO_HRMS`, `MOVED_TO_FREELANCER` (a subset of progressed) |
| in pipeline | everything else, including unknown statuses |

Every status lands in exactly one of progressed / rejected / in pipeline, so
`inPipeline = total − progressed − rejected` (never negative).
`PipelineOutcomeTest` pins the expected outcome of every `ApplicationStatus`
value and fails if a new value is added without a decision.

### JD Confirmation — `/api/v1/jd-confirmation` (public, token-authenticated)

| Method | Path | Description |
|---|---|---|
| GET | `/{token}` | View JD confirmation details |
| POST | `/{token}` | Confirm or decline the shared JD |

### Logistics — `/api/v1/application-logistics` (public, token-authenticated)

| Method | Path | Description |
|---|---|---|
| GET | `/{token}` | Get logistics details for a candidate link |
| POST | `/{token}` | Submit logistics information |

Both bodies are bare and camelCase:

- `GET` → `LogisticsResponse { applicationId, candidateName, jobTitle, alreadySubmitted, logistics, logisticsSubmittedAt, status }`.
  `logistics` is the stored submission as a **JSON string** (camelCase keys).
- `POST` takes `LogisticsSubmitRequest { hasLaptop, engagementType, availabilityHoursPerWeek, workMode, connectivityConfirmed, notes, wifiBandwidthMbps, powerBackupAvailable, dedicatedWorkspace, laptopRamGb, laptopOs }`.
  The first five are required. For `engagementType: "freelance"` with
  `workMode` `wfh` or `hybrid`, the five remote-readiness fields are required
  too. Returns `PublicActionResponse { applicationId, status, message }`.
  The validation messages still use the Python snake_case field names.

## Security Model

- **Staff endpoints**: RS256 JWT verification only (public key, no
  issuance), same pattern as `job-service`.
- **Public candidate endpoints**: `PublicTokenService` issues/verifies
  HS256 tokens (`type=logistics` / `type=jd_confirm`, 14-day expiry) signed
  with `application.public-token.secret` — a key deliberately different
  from the staff JWT keypair. `/api/v1/application-logistics/**` and
  `/api/v1/jd-confirmation/**` are `permitAll`; every other endpoint
  requires authentication.

## Error Handling

`GlobalExceptionHandler` returns a consistent `{timestamp, status, error,
message[, details]}` JSON shape for `ApplicationNotFoundException`,
`ApplicationPermissionDeniedException`, `DuplicateApplicationException`,
`ExternalServiceException`, `InvalidApplicationReferenceException`,
`InvalidPublicTokenException`, and `InvalidStatusTransitionException`.

## Integration Notes

`application-service` never stores job/candidate/document data of record —
it validates and enriches references by calling `job-service`,
`candidate-service`, and `document-service` over REST, always forwarding
the original caller's bearer token rather than a service account, so tenant
and permission checks happen under the real caller's identity at every hop.

job-service calls `GET /applications/job-summary` with the caller's token to
build the requirements report.

Domain events (`ApplicationCreatedEvent`, `ApplicationStatusChangedEvent`,
...) are currently only logged by `DomainEventLogger`; no status-change email
is sent yet (the Python backend sent one).

## Recent changes

- **Per-job pipeline counts:** new `GET /applications/job-summary`
  (`JobPipelineSummaryController`, `JobPipelineSummaryService`,
  `JobPipelineSummaryResponse`), the `PipelineOutcome` classifier, and the
  grouped `ApplicationRepository.countByJobAndStatus` query. No schema
  change. Tests: `PipelineOutcomeTest` (every status) and
  `JobPipelineSummaryIntegrationTest` (grouping, tenant isolation, empty
  result, 401/403).
- The frontend now reaches the public logistics endpoints through the Vite
  route `/api/v1/application-logistics` and sends the camelCase payload
  above; no application-service change was needed for that.
