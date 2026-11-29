# Offer Service

Job offer generation, candidate review/response, and lifecycle management microservice for the Talent Hiring platform.

## Overview

`offer-service` is a Spring Boot (4.1.1, Java 21) microservice responsible for:

- Creating, viewing, and managing formal job offers (`Offer`) for candidate applications
- Supporting offer lifecycle states (`DRAFT`, `PENDING`, `ACCEPTED`, `DECLINED`, `WITHDRAWN`, `EXPIRED`)
- Generating tokenized public candidate review links (no staff login required)
- Candidate offer review and response handling (accept/decline with candidate signatures and decline reasons)
- Durable, transactional outbox relays to:
  - Notify `application-service` of offer outcomes (`ACCEPTED`, `DECLINED`, `WITHDRAWN`)
  - Relay offer review notification events to `notification-service`

It is one of several independently deployable services in the `talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16 (Timezone: `Asia/Kolkata`)     |
| Migrations          | Flyway                                       |
| Security / JWT      | RS256 token verification (staff) + HS256 public candidate links + RS256 service tokens |
| Inter-service HTTP  | Spring `RestClient` (to `application-service`, `candidate-service`, `job-service`, `notification-service`) |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../offerservice/
├── OfferServiceApplication.java      # Spring Boot entry point
├── client/                           # REST clients for Application, Candidate, Job, Notification services
├── config/                           # RestClient, JWT, Outbox/Notification relay configs
├── controller/                       # OfferController (staff), PublicOfferController (candidate review)
├── dto/                              # CreateOfferRequest, OfferResponse, PublicOfferReviewResponse, ...
├── entity/                           # Offer, OfferStatus, OfferOutboxEvent, OfferNotificationOutboxEvent, ...
├── exception/                        # Domain exceptions + global exception handler
├── mapper/                           # Entity <-> DTO mapping (OfferMapper)
├── repository/                       # Spring Data JPA repositories
├── security/                         # JWT verification, AuthenticatedUser, PublicOfferTokenService, ServiceTokenIssuer
└── service/                          # OfferService, PublicOfferService, OfferOutcomeRelay, OfferNotificationRelay

src/main/resources/
├── application.yaml                  # Service configuration
├── keys/                             # auth-service public key & offer service private key (dev fixtures)
└── db/migration/                     # Flyway SQL migrations (V1–V6)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | — | `8087` | HTTP port |
| `spring.datasource.url` | `OFFER_DB_URL` | `jdbc:postgresql://localhost:5432/offer_db?options=-c%20TimeZone=Asia%2FKolkata` | Database connection (`offer_user`) |
| `spring.datasource.username` / `password` | `OFFER_DB_USERNAME` / `OFFER_DB_PASSWORD` | `offer_user` / `offer_password` | Database credentials |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | *(empty → bundled dev key)* | auth-service's RSA public key to verify staff tokens |
| `offer.public-token.secret` | `OFFER_PUBLIC_TOKEN_SECRET` | `local-development-...` | HS256 secret for candidate review links (must override in production) |
| `offer.public-token.expiry` | `OFFER_PUBLIC_TOKEN_EXPIRY` | `14d` | Review link token lifetime |
| `offer.outbox.relay.enabled` | `OFFER_OUTBOX_RELAY_ENABLED` | `true` | Enables outbox relay to `application-service` |
| `offer.notification-outbox.relay.enabled` | `OFFER_NOTIFICATION_RELAY_ENABLED` | `true` | Enables notification outbox relay to `notification-service` |
| `offer-service.jwt.private-key` | `OFFER_SERVICE_JWT_PRIVATE_KEY` | *(empty → bundled dev key)* | RS256 private key used by Offer Service to sign service tokens |
| `application-service.base-url` | `APPLICATION_SERVICE_URL` | `http://localhost:8084` | Application Service base URL |
| `candidate-service.base-url` | `CANDIDATE_SERVICE_URL` | `http://localhost:8083` | Candidate Service base URL |
| `job-service.base-url` | `JOB_SERVICE_URL` | `http://localhost:8082` | Job Service base URL |
| `notification-service.base-url` | `NOTIFICATION_SERVICE_URL` | *(empty)* | Notification Service base URL |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`offer-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

Same design as application-service, auth-service, document-service, job-service and
notification-service ([job-service README](../job-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`OFFER-SERVICE`** with hostname `offer-service` and port 8087
(`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every 30 s; callers
should use `offer-service`, and the entry's `ipAddr` field is informational only. A
graceful shutdown deregisters it. Off by default, so native runs and tests behave as
before.

- **Registration only.** It does not fetch the registry. The four outbound clients
  (application, candidate, job and notification service) keep their configured base
  URLs, timeouts and headers exactly as before; none of them is load-balanced or
  carries the registry's credentials (`OutboundClientsUnaffectedByEurekaTest`).
- **How the API Gateway reaches it.** Natively (the gateway's static mode, its
  default) by `OFFER_SERVICE_URL` (default `http://localhost:8087`). In the Docker
  stack (discovery mode) by the Eureka service ID `offer-service`, and only at its
  allowlisted address `offer-service:8087` (`gateway.discovery.routes.offer` in the
  gateway's `application.yaml`); the gateway ignores an instance registered under
  any other host or port, so `EUREKA_INSTANCE_HOSTNAME` and the port must stay as
  they are in `compose.yaml`
  ([gateway README](../api-gateway/README.md#upstream-resolution-static-or-discovery)).
  In both modes only the offer requests listed in the gateway README's route table
  reach this service; any other `/api/v1/offers` request (legacy integer IDs,
  `candidate_id=`, an unmarked `POST`) gets the gateway's JSON 404
  `ENDPOINT_NOT_MIGRATED`.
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
  `127.0.0.1` stub (`testsupport/EurekaStub`). Likewise the four downstream base URLs
  stay on an unreachable port unless a test sets `test-support.downstream-stubs=true`
  and points them at `127.0.0.1` recorders. Each test class already runs in its own
  JVM (`reuseForks=false`), and every Eureka-enabled class is also
  `@DirtiesContext`, so its Eureka client shuts down when the class ends.

## Running Locally

```bash
# from services/offer-service
./mvnw spring-boot:run   # runs on port 8087
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_offers.sql` | `offers` table (salary, joining bonus, designation, dates, status, tenant_id) |
| `V2__one_pending_offer_per_application.sql` | Partial unique index ensuring at most one pending offer per application |
| `V3__create_offer_outbox.sql` | `offer_outbox` transactional outbox table for delivering outcomes to application-service |
| `V4__create_offer_review_link_refs.sql` | `offer_review_link_refs` table for opaque tokenized review link resolution |
| `V5__create_offer_notification_outbox.sql` | `offer_notification_outbox` table for delivering notifications to notification-service |
| `V6__add_offer_decline_reason.sql` | Adds `decline_reason` column to `offers` |

## API

### Staff Endpoints — `/api/v1/offers` (JWT-authenticated)

| Method | Path | Permission | Description |
|---|---|---|---|
| POST | `` | `offer.create` | Create a new offer for an application |
| GET | `/{offerId}` | `offer.view` | Get offer details by UUID |
| GET | `?candidateId={id}` | `offer.view` | List offers for a candidate |
| GET | `?applicationId={id}` | `offer.view` | List offers for an application |
| PATCH | `/{offerId}/withdraw` | `offer.manage` | Withdraw a pending offer |
| POST | `/{offerId}/public-link` | `offer.manage` | Generate or refresh a candidate review link |
| GET | `/my-offers/by-application/{applicationId}` | `candidate_portal.view` | Candidate portal: list candidate's offers for an application |

### Public Candidate Review Endpoints — `/api/v1/offers/public` (Token-authenticated)

| Method | Path | Description |
|---|---|---|
| GET | `/{token}` | View offer details via public token |
| POST | `/{token}/respond` | Accept or decline the offer (`{ "decision": "ACCEPT" | "DECLINE", "candidateNotes": "...", "declineReason": "..." }`) |

## Transactional Outbox & Notification Relays

1. **Outcome Relay (`offer_outbox`):**
   - When an offer transitions to `ACCEPTED`, `DECLINED`, or `WITHDRAWN`, an outbox event is persisted in the same transaction.
   - The background relay scheduler sends the outcome to `application-service`'s internal endpoint with an RS256 service token.
2. **Notification Relay (`offer_notification_outbox`):**
   - Dispatches candidate notification requests to `notification-service` (`POST /internal/v1/notifications`).
   - Uses exponential backoff retry (up to 28 attempts over ~24 hours).
