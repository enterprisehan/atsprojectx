# Candidate Service

Candidate profile data microservice for the Talent Hiring platform.

## Overview

`candidate-service` is the system of record for `Candidate` profile data —
contact info, skills, experience, CTC, recruiter assignment, status, and a
wide set of legacy-schema fields. It supports CRUD, recruiter-facing
bulk/transfer operations, filtered search with trigram indexes, and CSV
export. It no longer stores resume bytes for new candidates: resumes are
uploaded to `document-service` and referenced via `resumeDocumentId`, with a
restartable migration path (`CandidateResumeMigrationService`) to move
legacy inline resumes out.

It is one of several independently deployable services in the
`talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16 (HikariCP pool tuned: max 10 / min-idle 2) |
| Migrations          | Flyway (`baseline-on-migrate: true`)         |
| Security / JWT      | Spring Security + JJWT — RS256 verification only (no issuance) |
| Inter-service HTTP  | Spring `RestClient` (to `document-service`)  |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../candidateservice/
├── CandidateServiceApplication.java   # Spring Boot entry point
├── client/                            # DocumentServiceClient — resume upload/download
├── config/                            # RestClient, Security configuration
├── controller/                        # CandidateController, CandidateRecruiterController, CandidateSearchController
├── dto/                                # request/, response/, search/, export/ payloads
├── entity/                            # Candidate, DeletedCandidate
├── event/                             # Domain events (created/updated/deleted/transferred)
├── exception/                         # Domain exceptions + handler/GlobalExceptionHandler
├── mapper/                            # CandidateDtoMapper
├── repository/                        # Spring Data JPA repositories (+ custom search impl)
├── security/                          # JWT verification, AuthenticatedUser, TenantResolver
└── service/                           # CandidateService, CandidateExportService, CandidateResumeMigrationService

src/main/resources/
├── application.yaml                    # Service configuration
├── keys/                              # auth-service public key (dev fixture)
└── db/migration/                      # Flyway SQL migrations (V1–V5)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8083` | HTTP port |
| `spring.datasource.url` | `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/candidate_db` | Database connection (`candidate_user`) |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `spring.flyway.baseline-on-migrate` | — | `true` | Migration behavior |
| `spring.servlet.multipart` | — | 15MB/file, 20MB/request | Resume upload size limits |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | `classpath:keys/public_key.pem` | auth-service's RSA public key, used to verify access tokens |
| `document-service.base-url` | `DOCUMENT_SERVICE_URL` | `http://localhost:8085` | Resume upload/download client |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`candidate-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

Same design as application-service, auth-service, document-service, job-service,
notification-service and offer-service ([job-service README](../job-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`CANDIDATE-SERVICE`** with hostname `candidate-service` and port 8083
(`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every 30 s; callers
should use `candidate-service`, and the entry's `ipAddr` field is informational only. A
graceful shutdown deregisters it. Off by default, so native runs and tests behave as
before.

- **Registration only.** It does not fetch the registry. The outbound client
  (`document-service`) keeps its configured base URL, timeouts and headers exactly as
  before; it is not load-balanced and never carries the registry's credentials
  (`OutboundClientsUnaffectedByEurekaTest`).
- **How the API Gateway reaches it.** Natively (the gateway's static mode, its
  default) by `CANDIDATE_SERVICE_URL` (default `http://localhost:8083`). In the Docker
  stack (discovery mode) by the Eureka service ID `candidate-service`, and only at its
  allowlisted address `candidate-service:8083` (`gateway.discovery.routes.candidate`
  in the gateway's `application.yaml`); the gateway ignores an instance registered
  under any other host or port, so `EUREKA_INSTANCE_HOSTNAME` and the port must stay
  as they are in `compose.yaml`
  ([gateway README](../api-gateway/README.md#upstream-resolution-static-or-discovery)).
- **No startup dependency.** The service starts, stays healthy and keeps serving its
  API whether the registry is unreachable or rejects its credentials; the client
  retries in the background (`EurekaUnreachableRegistryTest`,
  `EurekaRegistrationRecoveryIntegrationTest`). Registry state never changes
  `/actuator/health` (the `eureka` and discovery health indicators are off), because
  this health check gates the gateway's start.
- **Credentials.** discovery-server's *client* account, never its dashboard
  account. With registration on and either value missing, startup fails naming
  the variable (no defaults). In Docker the password is the file
  `config/eureka-registry.password` from `dev-secrets`, read through the config
  tree; it is in no environment variable, Compose file or image. The Basic header
  is added only by the Eureka client's own transport (`EurekaRegistryClientConfig`).
- **Never in the URL.** The Netflix Eureka client logs its endpoint URL, user info
  included, whenever a registry call fails, so `defaultZone` stays
  credential-free.
- **Tests** never reach a real registry: `TestDatabaseIsolation` turns Eureka off
  and points it nowhere unless a test sets `test-support.eureka-stub=true` with a
  `127.0.0.1` stub (`testsupport/EurekaStub`). Likewise the downstream base URL
  stays on an unreachable port unless a test sets `test-support.downstream-stubs=true`
  and points it at a `127.0.0.1` recorder. `TestIsolationGuard` enforces final-value
  isolation before any singleton bean can be created.

## Running Locally

```bash
# from services/candidate-service
./mvnw spring-boot:run   # run the service (port 8083)
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_candidates.sql` | `pg_trgm` extension + the `candidates` table, with B-tree and GIN trigram search indexes |
| `V2__create_deletedcandidate.sql` | `deletedcandidate` soft-delete audit table |
| `V3__tenant_isolation_and_boundary_cleanup.sql` | Adds `tenant_id`, tenant indexes, drops obsolete workflow-specific indexes |
| `V4__candidate_deduplication_unique_constraint.sql` | Unique constraint + normalized-email dedup index on `(tenant_id, email)` |
| `V5__add_resume_document_id.sql` | Adds `resume_document_id` (UUID) to `candidates` |

## Domain Model

- **`Candidate`** — a wide, largely flat entity (legacy-schema carryover):
  name, mobile, email, client, current/preferred location, `resume`
  (`byte[]`, lazy) and `resumeDocumentId` (UUID reference), skills,
  qualifications, experience, CTC fields, notice period, recruiter,
  management, status, comments, references, and more. Status/recruiter/
  client/profile are plain `String` fields, not Java enums.
- **`DeletedCandidate`** — soft-delete audit snapshot: who deleted, name,
  email, client, profile, status.

## API

All three controllers share base path `/api/v1/candidates`.

| Method | Path | Permission | Description |
|---|---|---|---|
| POST | `` | `candidate.create` | Create a candidate (optional resume upload) |
| GET | `/{candidateId}` | `candidate.view` | Get a candidate by id |
| GET | `/{candidateId}/resume` | `candidate.view` | Download a candidate's resume |
| PUT | `/{candidateId}` | `candidate.edit` | Update a candidate |
| DELETE | `/{candidateId}` | `candidate.delete` | Soft-delete a candidate (audited) |
| POST | `/migrate-resumes?batchSize=50` | `candidate.delete` | One-batch legacy resume → document-service migration; call repeatedly until `migrated == 0` |
| GET | `/by-recruiter/{recruiter}` | `candidate.view` | List candidate summaries for a recruiter |
| POST | `/transfer` | `candidate.edit` | Bulk-transfer candidates between recruiters |
| POST | `/bulk` | `bulk.manage` | Generic bulk action/update over a set of candidate ids |
| GET | `` | `candidate.view` | Paginated list of all candidates |
| GET | `/search` | `candidate.view` | Filtered/paginated search (`q`, `recruiter`, `client`, `ids`, experience band/range) |
| GET | `/export` (`text/csv`) | `candidate.view` | CSV export of filtered candidates (`X-Total-Rows`, `X-Missing-Ids` headers) |

### Internal Service-to-Service Endpoints — `/internal/v1`

| Method | Path | Required Scope | Description |
|---|---|---|---|
| GET | `/candidates/{candidateId}/account-contact` | `candidate.account-contact:read` | Returns `{ candidateId, name, email }` for Application Service candidate account provisioning (Service token authenticated) |

Every endpoint resolves the effective tenant via `TenantResolver` from the
JWT principal; an optional `X-Tenant-ID` header is only cross-checked, never
trusted as the source of truth — a mismatch throws `AccessDeniedException`.

### Request and response shapes

- JSON bodies are wrapped in `{ "status": "success", "message": null, "data": ... }`.
- Field names are **camelCase** (`currentCompany`, `currentJobLocation`,
  `preferredJobLocation`, `relevantExperience`, `reasonForJobChange`,
  `currentCtc`, `expectedCtc`, `servingNoticePeriod`, `lastWorkingDate`,
  `periodOfNotice`, `holdingOffer`, `totalOffers`, `highestPackage`, ...).
  The one exception is `linkedinUrl`, which is read and written as
  `linkedin`.
- **Unknown request keys are ignored, not rejected.** A snake_case key such
  as `current_ctc` is silently dropped with no error, which is how the
  frontend candidate form lost data until it was fixed.
- On create, `totalOffers` / `highestPackage` (strings) are parsed into the
  response fields `total` (integer) and `packageInLpa` (number).
- On update, `null` or missing fields leave the stored value unchanged.
- The "serving notice?" yes/no answer is `servingNoticePeriod`. Records
  migrated from Python may carry it in `noticePeriod` instead, where Python
  stored it; the frontend falls back to that when loading.
- `CandidateResponse` has **no pipeline status and no job**. Both belong to
  applications in application-service; a candidate can have several
  applications. A `job_id` sent on create is ignored; the frontend creates the
  application separately with `POST /api/v1/applications`.

### Recruiter operations

Recruiter ownership is stored as the recruiter's **display name**, as in
Python, not as a user id:

- `POST /bulk` `{ action: "assign" | "delete", ids, value }` — `assign` sets
  `recruiter = value` (a name).
- `POST /transfer` takes `CandidateTransferRequest { fromRecruiter, toRecruiter, ids }`
  (both names required; `ids: null` moves every candidate of
  `fromRecruiter`). Returns `{ affected, from, to }`. Errors such as
  "No candidates found for recruiter: …" come back as the error `message`.
- `GET /by-recruiter/{recruiter}` matches on the same name.

## Security Model

- RS256 JWT verification only (no token issuance), public key from
  `AUTH_JWT_PUBLIC_KEY` or the bundled dev fixture.
- `SecurityConfig`: stateless sessions, CSRF disabled, `/actuator/health`
  permitAll, everything else authenticated. Method security (`@PreAuthorize`)
  throughout.

## Error Handling

`exception/handler/GlobalExceptionHandler` returns a typed `ApiErrorResponse`
for `CandidateNotFoundException`, `ResumeNotFoundException` (404),
`ExternalServiceException` (503), `CandidateExportException`,
`DuplicateCandidateException`, `ExportLimitExceededException`,
`InvalidRecruiterTransferException`, `ResumeSizeLimitExceededException`,
plus standard validation/type-mismatch/data-integrity handlers.

## Integration Notes

`candidate-service` never stores new resume bytes itself — the only way it
reaches resume content is via `DocumentServiceClient` calling
`document-service`, forwarding the caller's own bearer token so tenant is
derived from that same JWT rather than a service account.

There is no candidate-level timeline in Java (Python had
`GET /candidates/{id}/timeline`); history is recorded per application in
application-service (`GET /applications/{id}/timeline`).

## Recent changes

No candidate-service code changed during the latest frontend migration
steps. The frontend was fixed to match the contract above: the candidate
form (camelCase create/update and edit loading), the transfer dialog
(`fromRecruiter`/`toRecruiter`), the candidate detail modal (`resumePresent`;
no status or timeline taken from the candidate), and the salary modal (no job
lookup, since candidates have no job).
