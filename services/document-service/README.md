# Document Service

Centralized, tenant-aware document storage microservice for the Talent
Hiring platform.

## Overview

`document-service` owns document metadata and the physical file storage
(currently local filesystem) for every document type across the
platform — resumes, KYC documents, offer letters, job descriptions, and
more. It was extracted out of `application-service` (which used to store
resume bytes locally) so document bytes live in exactly one place instead
of being duplicated per owning service; `candidate-service` and
`job-service` also call it directly. Documents are keyed by a generic
`(ownerType, ownerId)` pair rather than foreign keys into other services'
tables, since cross-service database access is disallowed. It authenticates
and authorizes every request itself — it never trusts a service-account
identity, only the caller's own JWT.

It is one of several independently deployable services in the
`talent-hiring` platform (see the [repository root](../../README.md)).

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Java 21                                      |
| Framework           | Spring Boot 4.1.1 (Web MVC, Security, JPA)   |
| Database            | PostgreSQL 16                                |
| Migrations          | Flyway                                       |
| Security / JWT      | Spring Security + JJWT — RS256 verification only (no issuance) |
| Storage             | Local filesystem, behind a `DocumentStorageProvider` abstraction |
| Build               | Maven (wrapper included: `mvnw`), Lombok      |
| Observability       | Spring Boot Actuator                         |

## Project Structure

```
src/main/java/.../documentservice/
├── DocumentServiceApplication.java   # Spring Boot entry point
├── config/                           # JWT, Security configuration
├── controller/                       # DocumentController
├── dto/                              # DocumentResponse, DocumentDownloadResponse, DocumentUploadRequest
├── exception/                        # Domain exceptions + global handler
├── model/                            # DocumentMetadata (entity), DocumentType (enum)
├── repository/                       # DocumentMetadataRepository
├── security/                         # JWT verification, AuthenticatedUser
├── service/                          # DocumentService, DocumentOwnerAuthorization
└── storage/                          # DocumentStorageProvider + FileSystemDocumentStorageProvider

src/main/resources/
├── application.yaml                   # Service configuration
├── keys/                             # auth-service public key (dev fixture)
└── db/migration/                     # Flyway SQL migrations (V1)
```

No `client/` or `mapper/` package exists — this service makes no outbound
inter-service calls and needs no DTO↔domain mapping layer beyond its own DTOs.

## Configuration

Default configuration lives in [`application.yaml`](src/main/resources/application.yaml):

| Property | Env var | Default | Description |
|---|---|---|---|
| `server.port` | — | `8085` | HTTP port |
| `spring.datasource.url` | `DOCUMENT_DB_URL` | `jdbc:postgresql://localhost:5432/document_db` | Database connection (`document_user`) |
| `spring.jpa.hibernate.ddl-auto` | — | `validate` | Schema is managed by Flyway, not Hibernate |
| `auth.jwt.public-key` | `AUTH_JWT_PUBLIC_KEY` | *(empty → bundled dev key)* | auth-service's RSA public key, used to verify access tokens |
| `document.storage.type` | — | `local` | Storage backend (only `local` implemented today) |
| `document.storage.local.root-dir` | `DOCUMENT_STORAGE_ROOT` | `./storage` | Filesystem root for stored files |
| `eureka.client.enabled` | `EUREKA_CLIENT_ENABLED` | `false` | Register with discovery-server (on in Docker); see [Service registration](#service-registration-eureka) |
| `eureka.client.service-url.defaultZone` | `EUREKA_DEFAULT_ZONE` | `http://localhost:8761/eureka/` | Registry URL; **never with credentials in it** |
| `eureka.instance.hostname` | `EUREKA_INSTANCE_HOSTNAME` | `localhost` | Name registered for callers (`document-service` in Docker) |
| `eureka-registry.username` / `.password` | `EUREKA_REGISTRY_USERNAME` / `EUREKA_REGISTRY_PASSWORD` | *(none; required when registration is on)* | discovery-server's client account |

## Service registration (Eureka)

Same design as application-service
([its README](../application-service/README.md#service-registration-eureka)).
With `EUREKA_CLIENT_ENABLED=true` (the Docker stack) the service registers with
discovery-server as **`DOCUMENT-SERVICE`** with hostname `document-service` and
port 8085 (`EUREKA_INSTANCE_HOSTNAME`, never the container ID), and renews every
30 s; callers should use `document-service`, and the entry's `ipAddr` field is
informational only. A graceful shutdown deregisters it. It only registers: it
does not fetch the registry, and it makes no outbound service calls. Off by
default, so native runs and tests behave as before.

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
- **Tests** never reach a real registry: `TestDatabaseIsolation` turns Eureka off
  and points it nowhere unless a test sets `test-support.eureka-stub=true` with a
  `127.0.0.1` stub (`testsupport/EurekaStub`).

## Running Locally

```bash
# from services/document-service
./mvnw spring-boot:run   # run the service (port 8085)
```

Run tests:

```bash
./mvnw test
```

## Database Schema (Flyway Migrations)

| Version | Description |
|---|---|
| `V1__create_documents_table.sql` | `documents` table (id, tenant_id, owner_type, owner_id, document_type, original_filename, storage_key, content_type, file_size, checksum, uploaded_by, timestamps), with indexes on tenant_id, `(tenant_id, owner_type, owner_id)`, and `(tenant_id, document_type)` |

## Domain Model

- **`DocumentMetadata`** — `id`, `tenantId`, `ownerType`, `ownerId`,
  `documentType`, `originalFilename`, `storageKey`, `contentType`,
  `fileSize`, `checksum`, `uploadedBy`, timestamps. `ownerType`/`ownerId`
  are plain scalar strings (e.g. `CANDIDATE`/`<id>`, `APPLICATION`/`<id>`,
  `JOB`/`<id>`, `OFFER`/`<id>`) — never a foreign key into another
  service's database.
- **`DocumentType`** — `RESUME`, `PROFILE_PHOTO`, `AADHAAR`, `PAN`,
  `PASSPORT`, `EDUCATION_CERTIFICATE`, `EXPERIENCE_LETTER`,
  `OFFER_LETTER`, `JOINING_DOCUMENT`, `BANK_DOCUMENT`, `KYC_DOCUMENT`,
  `CONTRACT`, `INVOICE`, `PAYSLIP`, `JOB_DESCRIPTION`, `OTHER`.

## API

Base path: `/api/v1/documents`

| Method | Path | Description |
|---|---|---|
| POST | `` | Upload a document (JSON body, base64-encoded `data`) |
| POST | `/upload` (multipart/form-data) | Upload a document as a file part + `documentType`/`ownerType`/`ownerId` |
| GET | `/{documentId}` | Get document metadata |
| GET | `/{documentId}/view` | Stream the file inline (`Content-Disposition: inline`) |
| GET | `/{documentId}/download` | Stream the file as an attachment |
| GET | `/owners/{ownerType}/{ownerId}` | List all documents for a given owner |
| DELETE | `/{documentId}` | Delete a document |

Every operation resolves `tenantId` from the authenticated JWT (401 if
missing) and checks the caller's actual JWT permission set against the
document's `ownerType` via `DocumentOwnerAuthorization` — not a single
static `@PreAuthorize`, since the correct permission depends on whether
the document belongs to a candidate, application, job, or offer.

## Security Model

- RS256 JWT verification only — document-service never holds a private
  key, only verifies tokens issued by auth-service, from
  `AUTH_JWT_PUBLIC_KEY` or the bundled **dev-only** public key under
  [`src/main/resources/keys/`](src/main/resources/keys/README.md).
- `SecurityConfig`: stateless sessions, CSRF disabled, only
  `/actuator/health` is `permitAll`; everything else requires
  authentication.
- Authorization is per-document via `DocumentOwnerAuthorization`, mapping
  `ownerType` to the required permission from the caller's JWT.

## Error Handling

`GlobalExceptionHandler` returns a `{timestamp, status, error, message[,
details]}` JSON shape for `DocumentNotFoundException` (404),
`DocumentAccessDeniedException` (403), `DocumentStorageException` (500),
plus standard Spring Security and validation exceptions.

## Integration Notes

`document-service` has no outbound inter-service calls — it is purely a
callee, invoked today by `application-service`, `candidate-service`, and
`job-service`, each of which forwards the original caller's bearer token
rather than a service account so this service can authenticate and
authorize every request independently.

The React frontend does not call document-service directly: résumé downloads
go through `GET /api/v1/candidates/{id}/resume`. The Vite dev server still
routes `/api/v1/documents` here (port 8085) for completeness. Production
nginx does not route to Java yet (see the root README).

## Recent changes

None in the latest migration steps; document-service's API and schema are
unchanged.
