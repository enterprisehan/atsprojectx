# Interview Service

Interview scheduling and feedback microservice for the Talent Hiring platform.

## Overview

`interview-service` is a Spring Boot (4.1.1, Java 21) microservice responsible for:

- Scheduling interview rounds (L1, L2, HR, Managerial, etc.) for candidate applications
- Managing interview attendees (interviewers, panelists, hiring managers, candidates)
- Tracking interview lifecycle and status (`SCHEDULED`, `COMPLETED`, `CANCELLED`, `RESCHEDULED`, `NO_SHOW`)
- Providing candidate-facing interview access for the Candidate Portal (`/my-interviews/by-application/{applicationId}`)
- Recording interview cancellation reasons and audit details

It is one of several independently deployable services in the `talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16 (Timezone: `Asia/Kolkata`)     |
| Migrations          | Flyway                                       |
| Security / JWT      | Spring Security + JJWT — RS256 token verification only (no issuance) |
| Inter-service HTTP  | Spring `RestClient` (to `application-service`) |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../interviewservice/
├── InterviewServiceApplication.java   # Spring Boot entry point
├── client/                            # ApplicationServiceClient — resolves application details
├── config/                            # RestClient, JWT, Security configuration
├── controller/                        # InterviewController
├── dto/                               # Request/response payloads (CreateInterviewRequest, InterviewResponse, ...)
├── entity/                            # Interview, InterviewAttendee, InterviewMode, InterviewStatus
├── exception/                         # Domain exceptions + global handler
├── mapper/                            # Entity <-> DTO mapping (InterviewMapper)
├── repository/                        # Spring Data JPA repositories
├── security/                          # JWT verification filter, AuthenticatedUser, TokenResolver
└── service/                           # Business logic (InterviewService)

src/main/resources/
├── application.yaml                   # Service configuration
├── keys/                              # auth-service public key (dev fixture)
└── db/migration/                      # Flyway SQL migrations (V1–V5)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8086` | HTTP port |
| `spring.datasource.url` | `INTERVIEW_DB_URL` | `jdbc:postgresql://localhost:5432/interview_db?options=-c%20TimeZone=Asia%2FKolkata` | Database connection (`interview_user`) |
| `spring.datasource.username` / `password` | `INTERVIEW_DB_USERNAME` / `INTERVIEW_DB_PASSWORD` | `interview_user` / `interview_password` | Database credentials |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `spring.flyway.locations` | — | `classpath:db/migration` | Migration scripts |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | *(empty → bundled dev key)* | auth-service's RSA public key, used to verify incoming access tokens |
| `application-service.base-url` | `APPLICATION_SERVICE_URL` | `http://localhost:8084` | Base URL to resolve application details (candidateId, jobId) |
| `auth-service.base-url` | `AUTH_SERVICE_URL` | `http://localhost:8081` | Base URL to auth-service |
| `candidate-service.base-url` | `CANDIDATE_SERVICE_URL` | `http://localhost:8083` | Base URL to candidate-service |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`interview-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

Same design as application-service, auth-service, candidate-service, document-service,
job-service, notification-service and offer-service ([job-service README](../job-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`INTERVIEW-SERVICE`** with hostname `interview-service` and port 8086
(`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every 30 s; callers
should use `interview-service`, and the entry's `ipAddr` field is informational only. A
graceful shutdown deregisters it. Off by default, so native runs and tests behave as
before.

- **Registration only.** It does not fetch the registry. The three outbound clients
  (`application-service`, `auth-service` and `candidate-service`) keep their configured
  base URLs, timeouts and headers exactly as before; none of them is load-balanced or
  carries the registry's credentials (`OutboundClientsUnaffectedByEurekaTest`).
- **How the API Gateway reaches it.** Natively (the gateway's static mode, its
  default) by `INTERVIEW_SERVICE_URL` (default `http://localhost:8086`). In the Docker
  stack (discovery mode) by the Eureka service ID `interview-service`, and only at its
  allowlisted address `interview-service:8086` (`gateway.discovery.routes.interview`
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
  `127.0.0.1` stub (`testsupport/EurekaStub`). Likewise downstream base URLs
  stay on an unreachable port unless a test sets `test-support.downstream-stubs=true`
  and points them at `127.0.0.1` recorders. `TestIsolationGuard` enforces final-value
  isolation before any singleton bean can be created. Each test class runs in its own
  JVM (`reuseForks=false`), and every Eureka-enabled class is `@DirtiesContext` to
  ensure its Eureka client shuts down cleanly when the class ends.

## Running Locally

```bash
# from services/interview-service
./mvnw spring-boot:run   # runs on port 8086
```

Health check:

```bash
curl http://localhost:8086/actuator/health
```

Run tests:

```bash
./mvnw test

# run focused Eureka tests only:
./mvnw test -Dtest="*Eureka*,OutboundClientsUnaffectedByEurekaTest"
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_interviews.sql` | `interviews` and `interview_attendees` tables with indexes on `tenant_id`, `application_id`, `candidate_id`, `job_id`, and `status` |
| `V2__prevent_concurrent_duplicate_interviews.sql` | Allows only one active (`SCHEDULED`) interview per tenant, application and round |
| `V3__create_interview_feedback.sql` | `interview_feedback` table for structured scorecards |
| `V4__panelist_specific_feedback.sql` | One feedback record per tenant, interview and author, not one per interview |
| `V5__interview_outbox.sql` | `interviews.panel_closed_at`, the `interview_outbox` table and its trigger, which keeps identity, payload and finished rows from changing |

### Key Domain Enums

| Enum | Values |
|---|---|
| `InterviewStatus` | `SCHEDULED`, `COMPLETED`, `CANCELLED`, `RESCHEDULED`, `NO_SHOW` |
| `InterviewMode` | `ONLINE`, `IN_PERSON`, `PHONE` |

## API

Base path: `/api/v1/interviews`

| Method | Path | Permission | Description |
|---|---|---|---|
| POST | `` | `interview.schedule` and `candidate.view` | Schedule an interview for an application |
| GET | `` | `interview.schedule` or `interview.feedback` | List/search interviews (paged, filterable by `applicationId`, `candidateId`, `jobId`, `status`) |
| GET | `/{interviewId}` | `interview.schedule` or `interview.feedback` | Get interview details |
| DELETE | `/{interviewId}` | `interview.schedule` | Soft-cancel an interview (records optional `?reason=`) |
| GET | `/my-interviews/by-application/{applicationId}` | `candidate_portal.view` | Candidate portal: list interviews for a candidate's application |
| POST | `/{interviewId}/feedback` | `interview.feedback`, and an attendee | Create or update the caller's own scorecard |
| PUT | `/{interviewId}/feedback` | `interview.feedback`, and an attendee | Edit the caller's own scorecard |
| GET | `/{interviewId}/feedback` | `interview.feedback` or `interview.schedule`, and an attendee | Read the caller's own scorecard |
| GET | `/{interviewId}/feedbacks` | `interview.feedback` or `interview.schedule`, and an authorized reader | Read every panelist's scorecard |
| GET | `/{interviewId}/panel-outcome` | `interview.schedule`, and the creator, an authorized role or the assigned hiring manager | See whether the panel's application-status event was delivered |
| POST | `/{interviewId}/panel-outcome/retry` | Same | Requeue a `FAILED` event with its payload unchanged, or create one for an open panel that has feedback. Refused for `DELIVERED` and `ALREADY_SATISFIED` |

### Response shapes

Interviews wrap responses in `{ "status": "success", "message": "...", "data": ... }`. Field names are **camelCase** (`applicationId`, `candidateId`, `jobId`, `scheduledAt`, `interviewMode`, `meetingLink`, `attendees`).

## Security & Integration Notes

- **Panelist Feedback**: There is one scorecard per tenant, interview and author (`creator_user_id`). Attendee matching uses the stored user ID; email is a fallback only for an attendee row with no user ID. Authorized readers of `/feedbacks` are the interview's creator, `SYSTEM_ADMIN`, `MANAGEMENT`, `HR_MANAGER` and the job's assigned hiring manager; being an attendee grants nothing there. The hiring-manager check calls `job-service` (`GET /api/v1/jobs/{id}`) with the caller's JWT and fails closed. On the list and detail endpoints, the feedback summary fields show the latest scorecard to the creator and the three roles above, and only the caller's own to everyone else. Rollout: `docs/deployment/P1_PANELIST_FEEDBACK_RUNBOOK.md`.
- **Panel Outcome**: The first feedback on an L1 or L2 interview closes its panel (`panel_closed_at`) and writes one `InterviewPanelCompleted` event to `interview_outbox`, in the same transaction as the feedback. A relay then delivers the stored payload to application-service with a service token signed by this service's own key (`INTERVIEW_SERVICE_JWT_PRIVATE_KEY`), retrying on 5s, 30s, 2m, 10m and then hourly, 28 attempts in all. Submitting feedback never calls application-service. Settings are under `interview.outbox.relay.*`; startup refuses a `claim-timeout` that does not exceed `batch-size` x (connect + read timeout). Set `INTERVIEW_OUTBOX_RELAY_ENABLED=false` to stop delivery; events wait as `PENDING`. `DELIVERED` means application-service applied this exact event ID; `ALREADY_SATISFIED` means the application got there another way, and is final. A row whose claims end with no recorded result is delivered alone, and after `max-abandoned-claims` in a row (default 5) it goes `FAILED` instead of being sent again.
- **JWT Verification**: Verifies RS256 tokens issued by `auth-service` using its public key. No tokens are issued by this service.
- **Application Validation**: On scheduling, `interview-service` calls `application-service` (`GET /api/v1/applications/{id}`) forwarding the caller's JWT to validate application existence and retrieve `candidateId` and `jobId`.
- **Candidate Portal Access**: Candidates accessing `/my-interviews/by-application/{id}` must possess the `candidate_portal.view` authority; the service verifies that the application belongs to the candidate identified in the token.
