# Notification Service

Centralized, multi-channel notification and template delivery microservice for the Talent Hiring platform.

## Overview

`notification-service` is a Spring Boot (4.1.1, Java 21) microservice responsible for:

- Managing and validating notification intake across internal services (`auth-service`, `offer-service`, etc.)
- Enforcing strict service-to-service authentication and permission scopes via RS256 service tokens
- Resolving secure link references at delivery time (e.g. candidate activation links, offer review links) against allowed host policies
- Rendering notifications from structured templates with locale fallback
- Dispatching messages across supported channels (`logging` and `smtp` email)
- Tracking delivery attempts, idempotency keys, and handling bounded retry backoff for transient failures

It is one of several independently deployable services in the `talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16 (Timezone: `Asia/Kolkata`)     |
| Migrations          | Flyway                                       |
| Security / JWT      | RS256 service-token verification with per-scope authorization |
| Mail Provider       | Jakarta Mail (SMTP) / Logging provider       |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../notificationservice/
├── NotificationServiceApplication.java   # Spring Boot entry point
├── client/                               # Outbound link resolvers (AuthServiceActivationLinkResolver)
├── config/                               # Channel provider, dispatch, template, and security configs
├── controller/                           # NotificationController (internal intake)
├── dto/                                  # NotificationIntakeRequest, NotificationIntakeResponse, ...
├── entity/                               # Notification, DeliveryAttempt, NotificationStatus, ...
├── exception/                            # Domain exceptions + global handler
├── provider/                             # ChannelProvider, SmtpEmailProvider, LoggingProvider
├── repository/                           # Spring Data JPA repositories
├── securelink/                           # SecureLinkResolver, URL policies for activation and offers
├── security/                             # ServiceTokenAuthenticationFilter, ServicePrincipal, verifiers
├── service/                              # NotificationIntakeService, NotificationDispatcher, DispatchScheduler
└── template/                             # TemplateCatalog, TemplateRenderer, TemplateResolver

src/main/resources/
├── application.yaml                      # Service configuration
└── db/migration/                         # Flyway SQL migrations (V1–V3)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | `SERVER_PORT` | `8089` | HTTP port |
| `spring.datasource.url` | `NOTIFICATION_DB_URL` | `jdbc:postgresql://localhost:5432/notification_db?options=-c%20TimeZone=Asia%2FKolkata` | Database connection (`notification_user`) |
| `spring.datasource.username` / `password` | `NOTIFICATION_DB_USERNAME` / `NOTIFICATION_DB_PASSWORD` | `notification_user` / `notification_password` | Database credentials |
| `notification.provider` | `NOTIFICATION_PROVIDER` | `logging` | Active delivery channel (`logging` or `smtp`) |
| `notification.dispatch.scheduler.enabled` | `NOTIFICATION_DISPATCH_ENABLED` | `false` | Enable background dispatching |
| `notification.secure-links.offer-review.allowed-hosts` | `NOTIFICATION_OFFER_REVIEW_ALLOWED_HOSTS` | *(empty)* | Allowed hosts for offer review links |
| `notification.secure-links.candidate-activation.allowed-hosts` | `NOTIFICATION_CANDIDATE_ACTIVATION_ALLOWED_HOSTS` | *(empty)* | Allowed hosts for candidate activation links |
| `auth-service.service-token.public-key` | `AUTH_SERVICE_TOKEN_PUBLIC_KEY` | *(empty)* | Public key to verify service tokens from `auth-service` |
| `notification-service.service-token.private-key` | `NOTIFICATION_SERVICE_TOKEN_PRIVATE_KEY` | *(empty)* | Private key for Notification Service to authenticate outbound calls |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`notification-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

Same design as application-service, auth-service, document-service and job-service
([job-service README](../job-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`NOTIFICATION-SERVICE`** with hostname `notification-service`
and port 8089 (`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every
30 s; callers should use `notification-service`, and the entry's `ipAddr` field is
informational only. A graceful shutdown deregisters it. Off by default, so native
runs and tests behave as before.

- **Registration only.** It does not fetch the registry. Producers (auth-service,
  offer-service) keep calling `NOTIFICATION_SERVICE_URL`, and the one outbound
  client, the auth-service activation-link resolver, keeps its `AUTH_SERVICE_URL`,
  timeouts and RS256 service token exactly as before; it never carries the
  registry's credentials (`OutboundClientsUnaffectedByEurekaTest`).
- **No startup dependency.** The service starts, stays healthy and keeps accepting
  notifications whether or not the registry is reachable; the client retries in
  the background (`EurekaUnreachableRegistryTest`). Registry state never changes
  `/actuator/health` (the `eureka` and discovery health indicators are off),
  because that health check is the container's readiness signal.
- **Credentials.** discovery-server's *client* account, never its dashboard
  account. With registration on and either value missing, startup fails naming
  the variable (no defaults). In Docker the password is the file
  `config/eureka-registry.password` from `dev-secrets`, read through the config
  tree; it is in no environment variable, Compose file or image. The Basic header
  is added only by the Eureka client's own transport (`EurekaRegistryClientConfig`).
- **Never in the URL.** The Netflix Eureka client logs its endpoint URL, user info
  included, whenever a registry call fails, so `defaultZone` stays
  credential-free.
- **Security boundary unchanged.** Registration is outbound only. The service still
  answers only `GET /actuator/health` and the service-token `/internal/**` API, so
  the registry entry's status and info links lead nowhere else.
- **Tests** never reach a real registry: `TestDatabaseIsolation` turns Eureka off
  and points it nowhere unless a test sets `test-support.eureka-stub=true` with a
  `127.0.0.1` stub (`testsupport/EurekaStub`). Each test class already runs in its
  own JVM (`reuseForks=false`), and every Eureka-enabled class is also
  `@DirtiesContext`, so its Eureka client shuts down when the class ends.

## Running Locally

```bash
# from services/notification-service
./mvnw spring-boot:run   # runs on port 8089
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_notifications.sql` | `notifications` table (idempotency key, producer, recipient, event type, status, payload) |
| `V2__create_delivery_attempts.sql` | `delivery_attempts` table tracking each send attempt with status and latency |
| `V3__notification_delivery_retry.sql` | Adds retry management and indexes for background dispatcher polling |

## Internal API

Base path: `/internal/v1/notifications`

| Method | Path | Required Scope | Description |
|---|---|---|---|
| POST | `` | Service-specific scope (e.g. `notification.intake`) | Enqueues a notification request with payload validation, secure link reference handling, and deduplication |

### Request Payload Example

```json
{
  "idempotencyKey": "9b1deb4d-3b7d-4bad-9bdd-2b0d7b3dcb6d",
  "eventType": "OFFER_EXTENDED",
  "recipient": {
    "type": "CANDIDATE",
    "email": "candidate@example.com",
    "name": "Alex Smith"
  },
  "parameters": {
    "jobTitle": "Senior Software Engineer",
    "offerReviewLinkRef": "ref-offer-12345"
  }
}
```

## Security & Service-to-Service Authorization

- **Zero Public Surface:** Endpoints live under `/internal/**` and are not exposed directly to end users or browsers.
- **Service Tokens Only:** Requests require a verified RS256 service token issued by registered service producers (`auth-service`, `offer-service`). User Bearer JWTs are rejected.
- **Strict Tenant Derivation:** The tenant ID is extracted exclusively from the verified service token and cannot be overridden in the request body.
