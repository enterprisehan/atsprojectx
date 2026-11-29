# Discovery Server

A standalone Netflix Eureka service registry (Spring Cloud 2025.1.3, Spring Boot
4.1.1, Java 21) with Spring Security in front of it. It does not register with,
fetch from, or replicate to any peer registry.

**Status:** `application-service`, `auth-service`, `candidate-service`,
`document-service`, `interview-service`, `job-service`, `notification-service` and `offer-service` register with it (see [Clients](#clients)). The API Gateway reads it, with its own read-only account, to route the Java services by discovery in the Docker stack ([API Gateway](#api-gateway-read-only)). It runs in the local Docker stack ([Docker](#docker)).
Authentication is in place; it is **not production-ready** (see
[Before production](#before-production)).

## Running locally

The server refuses to start until the client and dashboard credentials are set.
The read-only registry-reader account is optional (below). There are no
defaults, in any profile. Generate your own values on each machine, keep them out
of the repository, and never reuse them anywhere else.

Bash:

```bash
export DISCOVERY_SERVER_CLIENT_USERNAME=local-client
export DISCOVERY_SERVER_CLIENT_PASSWORD="$(openssl rand -hex 24)"
export DISCOVERY_SERVER_DASHBOARD_USERNAME=local-admin
export DISCOVERY_SERVER_DASHBOARD_PASSWORD="$(openssl rand -hex 24)"
# Optional: the read-only account for an API Gateway in discovery mode (set both or neither).
export DISCOVERY_SERVER_REGISTRY_READER_USERNAME=local-reader
export DISCOVERY_SERVER_REGISTRY_READER_PASSWORD="$(openssl rand -hex 24)"
./mvnw spring-boot:run
```

PowerShell:

```powershell
function New-Secret { $b = New-Object byte[] 24; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); -join ($b | ForEach-Object { $_.ToString('x2') }) }
$env:DISCOVERY_SERVER_CLIENT_USERNAME = 'local-client'
$env:DISCOVERY_SERVER_CLIENT_PASSWORD = New-Secret
$env:DISCOVERY_SERVER_DASHBOARD_USERNAME = 'local-admin'
$env:DISCOVERY_SERVER_DASHBOARD_PASSWORD = New-Secret
# Optional: the read-only account for an API Gateway in discovery mode (set both or neither).
$env:DISCOVERY_SERVER_REGISTRY_READER_USERNAME = 'local-reader'
$env:DISCOVERY_SERVER_REGISTRY_READER_PASSWORD = New-Secret
./mvnw spring-boot:run
```

In an IDE, set the same variables in the run configuration. Clients send their
account as an HTTP Basic header and **never put credentials in the registry URL**
(see [Clients](#clients)); the API Gateway refuses to start with user info in its
registry URL.

**Reader account and the gateway.** Without the two `REGISTRY_READER` variables
the server runs normally and simply has no read-only account; nothing can log in
as one. An API Gateway with its Eureka client on (required for discovery routing)
refuses to start unless its own `EUREKA_REGISTRY_USERNAME` and
`EUREKA_REGISTRY_PASSWORD` are set, and it can then read the registry only if they
match this server's reader account (wrong values: every fetch is 401, so its Java
routes answer 502 until fixed). Give the gateway the reader account, never the
client account. In the Docker stack `dev-secrets` generates and mounts all of this.

| Variable | Default | Purpose |
|---|---|---|
| `DISCOVERY_SERVER_CLIENT_USERNAME` / `_PASSWORD` | none (required) | Account for Eureka clients, registry API only |
| `DISCOVERY_SERVER_DASHBOARD_USERNAME` / `_PASSWORD` | none (required) | Account for people, dashboard only |
| `DISCOVERY_SERVER_REGISTRY_READER_USERNAME` / `_PASSWORD` | none (optional) | Read-only account (`GET /eureka/apps/**`), for the API Gateway. Both unset: the account does not exist; only one set: startup fails |
| `SERVER_PORT` | `8761` | HTTP port |
| `DISCOVERY_SERVER_ADDRESS` | `127.0.0.1` | Bind address |
| `DISCOVERY_SERVER_HOSTNAME` | `localhost` | This server's own name; keeps it from treating itself as a replication peer |

Startup rules, checked before the server accepts requests: every required value
set, and the reader's two values both set or both unset; passwords 16 characters
to 72 bytes (the bcrypt limit); usernames without `:`; every pair of accounts
with different usernames ignoring case (logins are case-insensitive, so `Admin`
and `admin` are the same account) and different passwords. Error messages name
the variable and never print a value.

Instead of environment variables, each credential can be a file whose name is the
property name, imported with Spring's config tree, the same mechanism the other
services use in Docker (`SPRING_CONFIG_IMPORT=optional:configtree:/run/secrets/talent-hiring/config/`):
`discovery-server.security.client.username`, `discovery-server.security.client.password`,
`discovery-server.security.dashboard.username`, `discovery-server.security.dashboard.password`,
`discovery-server.security.registry-reader.username`, `discovery-server.security.registry-reader.password`.
Never bake them into an image.

## Docker

In the local stack ([compose.yaml](../../compose.yaml), guide:
[docs/DOCKER.md](../../docs/DOCKER.md#discovery-server-eureka)) the image is built
from this directory ([Dockerfile](Dockerfile)) and runs as `discovery-server`:

- On its own internal `discovery` network, which its clients join too; it is on
  no other application network. Clients use
  `http://discovery-server:8761/eureka/` (`DISCOVERY_SERVER_HOSTNAME=discovery-server`).
- `DISCOVERY_SERVER_ADDRESS=0.0.0.0` inside the container (the image default
  stays `127.0.0.1`), with the port published to the host on `127.0.0.1:18761`
  only, for the dashboard.
- Usernames `registry-client`, `registry-admin` and `registry-reader` from
  `compose.yaml`; the passwords are generated per machine by the `dev-secrets`
  service and read from files (config tree), so they are in no committed file,
  image, environment variable or `docker inspect` output. The reader password
  is also placed in the API Gateway's directory, and nowhere else.
- Health check: `GET /actuator/health`, the only endpoint without a login.

## Endpoints and access

| Path | Who | How |
|---|---|---|
| `GET /actuator/health`, `/actuator/health/**` | anyone | `UP`/`DOWN` and the probe group names only, no details |
| `/`, `/lastn`, `/eureka/css/**`, `/eureka/js/**`, `/eureka/fonts/**`, `/eureka/images/**` | dashboard account | form login at `/login`, session cookie, CSRF protected |
| `/eureka/apps/**` (all methods), `GET /eureka/vips/**`, `/eureka/svips/**`, `/eureka/instances/**` | client account | HTTP Basic on every request, no session |
| `GET /eureka/apps/**` only (the listing, its delta, one application, one instance) | registry-reader account | HTTP Basic on every request, no session. Every other method there (register, heartbeat, status, metadata, cancel; also `HEAD`, `OPTIONS`) and every other endpoint: 403 |
| any other `/eureka/**` (peer replication, ASG, server info) | nobody | denied: this server has no peers |
| any other `/actuator/**` | nobody | not exposed (404 even when signed in) |

Each account works only on its own boundary: the client and reader accounts get
403 on the dashboard and the dashboard account gets 403 on the registry API.

**Why CSRF is off on the registry API only.** Eureka clients send HTTP Basic on
every call (register `POST`, heartbeat and status `PUT`, cancel `DELETE`) and have
no session or CSRF token, so CSRF protection would block them. Turning it off there
is safe because nothing ambient authenticates on that boundary: it is stateless, so
a dashboard session cookie counts for nothing, and its 401 responses send no
`WWW-Authenticate` challenge, so a browser never prompts for, or caches, Basic
credentials for this server. The dashboard uses form login (not Basic) for the
same reason and keeps CSRF protection, including on login and logout.

## Clients

Registered so far: **application-service**
([README](../application-service/README.md#service-registration-eureka)),
**auth-service** ([README](../auth-service/README.md#service-registration-eureka)),
**candidate-service** ([README](../candidate-service/README.md#service-registration-eureka)),
**document-service** ([README](../document-service/README.md#service-registration-eureka)),
**interview-service** ([README](../interview-service/README.md#service-registration-eureka)),
**job-service** ([README](../job-service/README.md#service-registration-eureka)),
**notification-service** ([README](../notification-service/README.md#service-registration-eureka))
and **offer-service** ([README](../offer-service/README.md#service-registration-eureka)).

Registered services (`APPLICATION-SERVICE:8084`, `AUTH-SERVICE:8081`, `CANDIDATE-SERVICE:8083`,
`DOCUMENT-SERVICE:8085`, `INTERVIEW-SERVICE:8086`, `JOB-SERVICE:8082`, `NOTIFICATION-SERVICE:8089`
and `OFFER-SERVICE:8087`) register only (`fetch-registry: false`): service-to-service calls
keep their configured static base URLs.

**Never put the credentials in the registry URL** (`http://user:password@host/eureka/`),
although Spring Cloud accepts that form. The Netflix Eureka client (2.0.6) logs its
endpoint at INFO whenever a request fails (`RedirectingEurekaHttpClient`:
`Request execution error. endpoint=DefaultEndpoint{ serviceUrl='…'}`), and the
endpoint prints the URL as configured, user info included. A registry that is
not reachable yet, which is routine at startup, would put the password in the
logs.

Instead, a client keeps `defaultZone` credential-free
(`http://discovery-server:8761/eureka/`) and sends the client account as a Basic
header from its own `RestClientDiscoveryClientOptionalArgs` bean (Spring Cloud's
default backs off for it), as the `EurekaRegistryClientConfig` of each registered service
does. Its password comes from a file (config tree) generated by `dev-secrets`;
clients never get the dashboard account.

### API Gateway (read only)

In the Docker stack the API Gateway resolves the seven Java services' instances
from this registry ([its README](../api-gateway/README.md#upstream-resolution-static-or-discovery)).
It uses the **registry-reader** account, never the client account: it fetches
`GET /eureka/apps/**` only and never registers, so its credentials cannot be used
to add, re-point or remove an instance. Like the services, it keeps
`defaultZone` credential-free and sends the account as a Basic header; its
password is the file `config/eureka-registry.password`, which `dev-secrets`
generates (`discovery_server_reader_password`) and places only in the gateway's
and this server's directories.

The gateway does not trust what it reads: it uses an instance only if its host
and port are on its per-service allowlist (the Compose names and ports), so even
a registration made with the client account cannot send gateway traffic
anywhere else.

## Why the registry must stay private

Anyone holding the client account can register, re-point, take out of service or
remove any instance of any service. The gateway's allowlist limits where that can
redirect traffic, but a removed or out-of-service instance is still an outage.
The dashboard shows every instance's host, IP and port. So the registry belongs
on a private network that only the gateway and the services can reach: never a
published port, never a gateway route.

## Before production

Not done yet, all required:

- **TLS.** Basic credentials travel in clear text over HTTP. Terminate TLS at the
  server or keep all registry traffic on a trusted, encrypted network.
- **Network isolation.** Bind to a private interface only (`DISCOVERY_SERVER_ADDRESS`),
  on a network limited to the registry's clients; do not publish the port.
- **Secret management.** Production credentials from a secret store or mounted
  files, generated for that environment, with a rotation procedure (rotation
  currently needs a restart of the server and every client).
- **Per-client identity.** All registering clients share one account, so any
  client can change any other client's registration (the gateway's separate
  account is read-only). Per-service credentials or mutual TLS,
  with authorization per application name, would limit that.
- **Brute-force protection and auditing.** There is no lockout or rate limit,
  and authentication failures are not audited.
- **Availability.** A single standalone node. Peer replication would need its own
  credentials, and the peer endpoints are currently denied.
