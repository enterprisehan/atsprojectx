# Auth Service

Authentication, authorization, and user/role management microservice for the
Talent Hiring platform.

## Overview

`auth-service` is a Spring Boot (4.1.1, Java 21) microservice responsible for:

- Issuing and validating JWT access/refresh tokens for login sessions
- Signup and email-based OTP verification flows
- Password reset / change flows
- Staff (internal user) management — create, update, disable, deactivate
- Role-Based Access Control (RBAC): built-in and custom roles, module-based
  permissions
- Profile image upload/retrieval/deletion for users

It is the platform's sole token issuer: every other service (`job-service`,
`candidate-service`, `application-service`, `document-service`) only ever
holds auth-service's **public** key and verifies tokens locally, never
issuing or re-signing one itself.

It is one of several independently deployable services in the
`talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16                                |
| Migrations          | Flyway                                       |
| Auth tokens         | JJWT (`io.jsonwebtoken`) — access + refresh JWTs |
| Mail                | Spring Boot Starter Mail (SMTP)              |
| Build               | Maven (wrapper included: `mvnw`)             |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../authservice/
├── AuthServiceApplication.java     # Spring Boot entry point
├── config/                         # CORS, JWT, Security configuration
├── controller/                     # REST controllers (Auth, Users, Roles)
├── core/                           # Cookie handling helpers
├── dto/                            # Request/response payloads
├── entity/                         # JPA entities (User, RefreshToken, RoleDef)
├── exception/                      # Domain exceptions + global handler
├── permissions/                    # Module/permission registry, default roles
├── repository/                     # Spring Data JPA repositories
├── security/                       # JWT filter, rate limiting, CSRF, user details
└── service/                        # Business logic (Auth, User, Permission, Email)

src/main/resources/
├── application.yaml                # Service configuration
└── db/migration/                   # Flyway SQL migrations (V1–V4)
```

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml).
Every value below is overridable via the listed environment variable; unset
values fall back to the local-dev defaults shown.

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | — | `8081` | HTTP port |
| `spring.datasource.url` | `AUTH_DB_URL` | `jdbc:postgresql://localhost:5432/auth_db` | Database connection |
| `spring.datasource.username` / `password` | `AUTH_DB_USERNAME` / `AUTH_DB_PASSWORD` | `auth_user` / `auth_password` | Database credentials |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `spring.flyway.locations` | — | `classpath:db/migration` | Migration scripts |
| `auth.frontend-base-url` | `AUTH_FRONTEND_BASE_URL` | `http://localhost:3000` | Base URL used in emailed links |
| `auth.cors.allowed-origins` | `AUTH_CORS_ALLOWED_ORIGINS` | — | Allowed CORS origins |
| `auth.cookie.same-site` | `AUTH_COOKIE_SAME_SITE` | `Lax` | Cookie `SameSite` attribute: `Strict`, `Lax` or `None` (anything else fails startup; `None` requires `Secure`) |
| `auth.cookie.secure` | `AUTH_COOKIE_SECURE` | *(unset = on under a `prod`/`production` profile, including profile groups; off otherwise)* | Cookie `Secure` attribute. `true` forces it on anywhere; `false` is refused under a production profile (startup fails). Deliberately left unbound so `CookieService` can treat "unset" as its own sentinel |
| `auth.jwt.private-key` / `public-key` | `AUTH_JWT_PRIVATE_KEY` / `AUTH_JWT_PUBLIC_KEY` | *(empty → dev keypair)* | RSA keypair for JWT signing/verification |
| `auth.jwt.access-token-expiration-minutes` | `AUTH_JWT_ACCESS_TOKEN_EXPIRATION_MINUTES` | (see yaml) | Access token TTL |
| `auth.jwt.verification-token-expiration-minutes` | `AUTH_JWT_VERIFICATION_TOKEN_EXPIRATION_MINUTES` | (see yaml) | Email-verification token TTL |
| `auth.refresh-token.expiration-days` | `AUTH_REFRESH_TOKEN_EXPIRATION_DAYS` | `30` | Refresh token TTL |
| `auth.rate-limit.limit` / `window-seconds` / `trusted-proxies` | `AUTH_RATE_LIMIT` / `AUTH_RATE_LIMIT_WINDOW_SECONDS` / `AUTH_RATE_LIMIT_TRUSTED_PROXIES` | (see yaml) | Login/OTP brute-force protection |
| `auth.mail.suppress-send` | — | `true` | Disables actually sending mail (dev default) |
| `spring.mail.host` / `port` | `MAIL_HOST` / `MAIL_PORT` | `localhost` / `1025` | SMTP target (e.g. MailHog) |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`auth-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

A local PostgreSQL instance for development can be started with the bundled
[`docker-compose.yml`](docker-compose.yml):

```bash
docker compose up -d
```

This starts a `postgres:16` container with database `auth_db`, user
`auth_user` / password `auth_password`, exposed on `5432`.

## Service registration (Eureka)

Same design as application-service, document-service and job-service
([job-service README](../job-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`AUTH-SERVICE`** with hostname `auth-service` and port 8081
(`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every 30 s;
callers should use `auth-service`, and the entry's `ipAddr` field is informational
only. A graceful shutdown deregisters it. Off by default, so native runs and tests
behave as before.

- **Registration only.** It does not fetch the registry. Outbound clients
  (such as notification-service) keep their configured base URLs and timeouts
  exactly as before; none of them is load-balanced or carries the registry's
  credentials (`OutboundClientsUnaffectedByEurekaTest`).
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
- **Tests** never reach a real registry: `TestDatabaseIsolation` turns Eureka off
  and points it nowhere unless a test sets `test-support.eureka-stub=true` with a
  `127.0.0.1` stub (`testsupport/EurekaStub`). This module runs its test classes
  in one JVM, so every Eureka-enabled test class is `@DirtiesContext`: its context,
  and with it the Eureka client, is closed when the class ends.

## Running Locally

```bash
# from services/auth-service
docker compose up -d          # start Postgres
./mvnw spring-boot:run        # run the service (port 8081)
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_users.sql` | `users` table |
| `V2__create_refresh_tokens.sql` | `refresh_tokens` table |
| `V3__add_tenant_and_refresh_session_columns.sql` | Multi-tenant support + refresh session columns |
| `V4__create_role_defs.sql` | `role_defs` table for custom/per-tenant roles |
| `V5__rename_builtin_roles_to_canonical_names.sql` | Renames built-in roles to the canonical uppercase names (custom roles untouched); `users.user_type` is not updated |
| `V6__add_candidate_role_and_activation_tokens.sql` | Adds candidate role and activation token schema |
| `V7__add_candidate_id_to_users.sql` | Adds `candidate_id` reference to `users` |
| `V8__candidate_activation_notifications.sql` | Candidate activation notification tracking |
| `V9__candidate_provisioning_events.sql` | Idempotent candidate provisioning events table |

## API

Base path: `/api/v1`

### Authentication — `/api/v1/auth`

| Method | Path | Description |
|---|---|---|
| POST | `/login` | Standard login (email/password) → access + refresh tokens |
| POST | `/login/recruiter` | Login scoped to recruiter role |
| POST | `/login/management` | Login scoped to management/admin roles |
| POST | `/refresh` | Exchange a refresh token/cookie for a new access token |
| POST | `/signup` | Register a new user (sends verification email) |
| POST | `/signup-onetime` | One-time/invite-based signup |
| GET | `/verify/{token}` | Verify a signup email token (HTML response) |
| POST | `/generate_otp` | Generate and email an OTP (e.g. for password reset) |
| POST | `/reset_password` | Reset password using an OTP |
| POST | `/change_password` | Change password for the authenticated user |
| POST | `/logout` | Invalidate the current session/refresh token |
| POST | `/candidate/provision` | Provision candidate account (requires `candidate.screen` or `candidate.create`) |
| POST | `/candidate/activate` | Activate candidate account using activation token and set password |

### Internal Service-to-Service Endpoints — `/internal/v1`

| Method | Path | Description |
|---|---|---|
| POST | `/candidate-accounts/provision` | Provision candidate account from Application Service outbox (requires Service Principal token) |
| POST | `/candidate-activation-links/resolve` | Resolve opaque activation link reference for Notification Service (requires Service Principal token) |

### Users & Staff — `/api/v1/users`

| Method | Path | Description |
|---|---|---|
| GET | `/me` | Current authenticated user's profile |
| GET | `/staff` | List staff users (paged) |
| POST | `/staff` | Create a staff user |
| PATCH | `/staff/{userId}` | Update a staff user |
| GET | `/recruiters` | List recruiters |
| GET | `/recruiter-options` | Recruiter dropdown/options list |
| GET | `/hiring-manager-options` | Hiring manager dropdown/options list |
| GET | `/names?ids=1,2,3` | Display names for user ids in the caller's tenant (authentication only; see below) |
| POST | `/disable` | Disable a user account |
| POST | `/active` | Query active-user status |
| POST | `/deactivate` | Deactivate a user account |
| POST | `/{userId}/image` | Upload a profile image |
| GET | `/{userId}/image` | Retrieve a profile image |
| POST | `/{userId}/image/delete` | Delete a profile image |

`/staff` (list, create, update) and the account toggles require `user.manage`.
The pickers, `/recruiters`, `/names` and `/me` require authentication only.

**`GET /users/names`** resolves user ids to display names for other services
and screens that store user ids (job-service's requirements report uses it
for hiring managers, recruiters and job creators).

- Returns a bare list `[{ "id": 5, "name": "Meera Iyer" }]`, in the order
  requested, duplicates collapsed. The name falls back to the username when
  no name is set.
- Ids that do not exist or belong to another tenant are omitted, so the
  response never confirms another tenant's ids.
- Returns nothing else: no username, email, role or status.
- Missing or empty `ids` → 400; non-numeric ids → 400; more than 500 ids → 400.

### Roles & Permissions — `/api/v1/roles`

The whole controller requires `user.manage`.

| Method | Path | Description |
|---|---|---|
| GET | `/modules` | List all available permission modules |
| GET | `` | List roles for the caller's tenant |
| POST | `` | Create a custom role |
| PUT | `/{name}` | Update a role's modules/label/description |
| DELETE | `/{name}` | Delete a custom role (built-in roles are refused with 400); returns 204 |

### Request and response shapes

auth-service returns **bare JSON bodies** (no `{status, data}` envelope),
with camelCase field names. The shapes the frontend depends on:

| Endpoint | Shape |
|---|---|
| `GET /users/staff?page&size` | `PagedResponse { items, total, page, size, pages }` of `StaffResponse { id, username, name, email, userType, roleLabel, active, verified, department }`; `page` starts at 1. Without `page`, a plain list. |
| `POST /users/staff` | Request `CreateStaffRequest { username, name, email, userType, password, department }` (all required except `department`; password ≥ 6). Response `StaffResponse`. |
| `GET /users/recruiter-options`, `/hiring-manager-options`, `/attendee-options` | `{ options: [{ id, name, username, email, active, department }], matchedDepartment }`. Inactive users are included with `active: false`. `/attendee-options` lists all platform users except candidate accounts. |
| `GET /roles` | `RoleResponse[] { name, label, description, modules, admin, builtin, active, permissions }` |
| `GET /roles/modules` | `ModuleResponse[] { key, label, description, nav }` |
| `POST /roles`, `PUT /roles/{name}` | Request `RoleUpsertRequest { name, label, description, modules, admin }` (`name` is used on create only) |
| `POST /auth/change_password` | Request `ChangePasswordRequest { oldPassword, newPassword, confirmPassword }`; the account comes from the session. Response `{ message }`. |

Unknown request keys are ignored rather than rejected, so a snake_case key
such as `user_type` is silently dropped and the request then fails
validation on the missing camelCase field.

### Built-in Roles

Seeded per tenant on first access (see `DefaultRoles` / `PermissionService`).
The role `name` is what is stored in `users.user_type` and issued as the
JWT `userType` claim, so other services and the frontend compare against
these exact uppercase strings:

| Role | Label | Admin | Modules |
|---|---|---|---|
| `SYSTEM_ADMIN` | System Administrator | yes | All modules |
| `MANAGEMENT` | Management | yes | All modules |
| `HR_MANAGER` | HR Manager | yes | All modules |
| `RECRUITER` | Recruiter | no | dashboard, requirements, candidates, add_candidate, rate_cards, profile_analysis, analytics, calendar, candidate_portal, screening, hm_review |
| `HIRING_MANAGER` | Hiring Manager | no | dashboard, requirements, candidates, profile_analysis, analytics, calendar, candidate_portal, hm_review, jd_approval |
| `INTERVIEW_PANELIST` | Interview Panelist | no | dashboard, candidates, calendar, candidate_portal |

These replaced the earlier lowercase names (`admin`, `management`,
`hr_admin`, `recruiter`, `hiring_manager`, `interviewer`). Migration
`V5__rename_builtin_roles_to_canonical_names.sql` renames the built-in
`role_defs` rows but **does not update `users.user_type`**. Existing accounts
still holding a lowercase value resolve to no role, so they get no
permissions until their `user_type` is migrated to the uppercase name (a
follow-up migration is still needed).

## Security Model

- **Authentication**: JWT access tokens (short-lived, sent as `Authorization: Bearer`)
  plus a longer-lived refresh token, managed via `JwtService` /
  `RefreshTokenService` and validated per-request in `JwtAuthenticationFilter`.
- **Permissions claim**: on every login (standard, recruiter, and management)
  and on every `/refresh`, `AuthService` resolves the caller's tenant/role
  permission set via `PermissionService` and embeds it as a `permissions`
  claim on the access token — an array of canonical, dot-lowercase,
  namespaced permission strings (e.g. `candidate.screen`, `job.approve`),
  never `UPPER_SNAKE` identifiers. This lets downstream services authorize
  requests locally, from the token alone, without calling back to
  auth-service.
- **Authorization**: `SecurityConfig` wires Spring Security with
  `CustomUserDetailsService`; fine-grained access is enforced via the
  `permissions` package (modules + `Perm` checks per role).
- **CSRF**: Custom `CsrfFilter` for cookie-based flows.
- **Rate limiting**: `RateLimitFilter` + `OtpAttemptTracker` protect
  login/OTP endpoints from brute-force abuse.
- **Multi-tenancy**: Requests are tenant-scoped; a `TenantMismatchException`
  guards cross-tenant access.
- **Keys**: RSA key pair for JWT signing lives under
  [`src/main/resources/keys/`](src/main/resources/keys/README.md)
  (`private_key.pem` / `public_key.pem`) — this is a **dev/test-only
  fixture**, checked in so a fresh clone boots with zero setup. Any real
  (staging/production) deployment must set `AUTH_JWT_PRIVATE_KEY` /
  `AUTH_JWT_PUBLIC_KEY` from a secrets manager instead. auth-service is the
  only service that ever holds the private half of this pair — every
  downstream service is given the public key only.

## Error Handling

All domain exceptions (`AuthException`, `BadRequestException`,
`ConflictException`, `NotFoundException`, `PermissionDeniedException`,
`RateLimitException`, `TenantMismatchException`) are translated to
consistent `ApiErrorResponse` JSON payloads by `GlobalExceptionHandler`:
`{ timestamp, status, error, message, path, details }`. Bean-validation
failures return 422 with `message: "Validation failed"` and the per-field
reasons in `details`.

## Health

`/actuator/health` aggregates a mail health check (from
`spring-boot-starter-mail`). When nothing is listening on
`MAIL_HOST:MAIL_PORT` (default `localhost:1025`) the service reports `DOWN`
with HTTP 503, even though it is serving requests. Login and token refresh
do not use mail; signup, one-time signup, OTP, password reset and password
change do. Run a local mail catcher such as MailHog or Mailpit on `:1025`
for those flows.

## Recent changes

- Added `GET /users/names` (`UserNameResponse`, `UserService.getUserNames`,
  `UserRepository.findByTenantIdAndIdIn`) for job-service's requirements
  report. Tests: `UserNamesEndpointTest`.
- No other auth-service code changed during the frontend migration; the
  Users, Add User, Change Password and Roles screens were fixed on the
  frontend side to match the contracts above.
