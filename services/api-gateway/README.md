# API Gateway

The single backend entry point of Talent Hiring, built on Spring Cloud Gateway
Server Web MVC (Spring Cloud 2025.1.3 / Gateway 5.0.3, Spring Boot 4.1.1,
Java 21). The frontend sends every `/api` request here; the gateway routes it to
the owning Java service or, for a few public legacy APIs, to the legacy Python
backend. It can also serve the built frontend itself, so no separate web server
or reverse proxy is needed in front of it.

**Status:** used by the frontend dev server (`frontend/vite.config.js`) and as
the single entry point of the local Docker stack ([docs/DOCKER.md](../../docs/DOCKER.md)).
Production routing is not switched yet: no hosted deployment of the gateway or
the Java services exists, and the current production web container still proxies
`/api` to the legacy backend. See [docs/API_GATEWAY_AUDIT.md](docs/API_GATEWAY_AUDIT.md) §7.

## Ports

| Port | Purpose |
|---|---|
| `8080` (`SERVER_PORT`) | Gateway traffic (and the frontend, when hosting is enabled) |
| `8091` (`MANAGEMENT_PORT`) | `/actuator/health` only. Never expose this port publicly |

## Routes

Paths are forwarded unchanged. Query strings are re-encoded from the decoded
parameters (same values, possibly different bytes; see
`QueryStringForwardingIntegrationTest`). The browser's `Host` header is kept.
Cookies, `Authorization`, `X-CSRF-Token`, `X-Tenant-Id` and `Set-Cookie` pass
through untouched. The gateway makes no authentication or authorization
decisions; each service still does.

The upstream is a fixed URL or, in discovery mode, an allowlisted instance from
the Eureka registry; see [Upstream resolution](#upstream-resolution-static-or-discovery).

| Path | Upstream | Static URL variable (discovery service ID) |
|---|---|---|
| `/api/v1/auth/**`, `/api/v1/users/**`, `/api/v1/roles/**` | Auth | `AUTH_SERVICE_URL` (default `http://localhost:8081`); `auth-service` |
| `/api/v1/jobs/**`, `/api/v1/analytics/requirements-report` | Job | `JOB_SERVICE_URL` (8082); `job-service` |
| `/api/v1/candidates/**` | Candidate | `CANDIDATE_SERVICE_URL` (8083); `candidate-service` |
| `/api/v1/applications/**`, `/api/v1/jd-confirmation/**`, `/api/v1/application-logistics/**` | Application | `APPLICATION_SERVICE_URL` (8084); `application-service` |
| `/api/v1/documents/**` | Document | `DOCUMENT_SERVICE_URL` (8085); `document-service` |
| `/api/v1/interviews/**` | Interview | `INTERVIEW_SERVICE_URL` (8086); `interview-service` |
| `/api/v1/offers/my-offers/**`, `/api/v1/offers/public/**`, `/api/v1/offers/{uuid}[/**]`, `GET /api/v1/offers?candidateId=`, `POST /api/v1/offers` with `X-Offer-Api: java` | Offer | `OFFER_SERVICE_URL` (8087); `offer-service` |
| `GET /api/v1/careers/jobs`, `POST /api/v1/careers/apply`, `GET /api/v1/rate-card-response/{token}`, `POST /api/v1/rate-card-response/{token}/accept`, `POST /api/v1/rate-card-response/{token}/request-revision` | Legacy Python backend | `LEGACY_API_URL` (default `http://localhost:8000`); always static, never discovered |

The legacy routes are the legacy APIs the frontend still calls that work without
a session (public careers page, token-gated rate-card response), each listed by
exact method and path. Legacy APIs that need a logged-in user (settings, search,
audit, AI, staff rate cards, legacy offers, analytics overview) are **not**
routed: the legacy backend only accepts its own session cookie, rejects the Java
session with 401, and the frontend would treat that 401 as an expired session
and log the user out.

Everything else gets a JSON 404 from the gateway, in the services'
`ApiErrorResponse` shape (`timestamp, status, error, message, path, details`):

- `/internal/**` → `NOT_FOUND`. Service-to-service endpoints, including
  Notification Service's, are never exposed. Notification has no public route.
- Any other `/api/**` → `ENDPOINT_NOT_MIGRATED`.
- Anything else, including `/actuator/**` on port 8080 → `NOT_FOUND`, unless
  frontend hosting is enabled (below).

Rate Card and Audit get routes only once those services exist.

## Upstream resolution: static or discovery

Two modes, chosen by `gateway.discovery.enabled` (`GATEWAY_DISCOVERY_ENABLED`).
Paths, predicates, CSRF, `Host`, forwarded headers, correlation IDs, timeouts and
error responses are identical in both; only where a Java route's request goes
differs. The legacy route is always static (the legacy backend is not registered).

| | Static (default; native runs, `run-all.bat`, tests) | Discovery (the Docker Compose stack) |
|---|---|---|
| Java route upstream | `gateway.services.*` (`*_SERVICE_URL`) | An instance of the route's service ID from the Eureka registry, chosen per request (round robin), and only if allowlisted |
| Eureka client | Off (`EUREKA_CLIENT_ENABLED=false`): no registry traffic at all | On, read-only: fetches the registry with the `registry-reader` account; never registers |
| Registry down | Irrelevant | Last fetched registry keeps serving; before a first fetch, Java routes answer 502 |

The static URLs stay configured in discovery mode, unused by the Java routes;
`GATEWAY_DISCOVERY_ENABLED=false` (with `EUREKA_CLIENT_ENABLED=false`) routes by
them again. Discovery never falls back to them silently: that would bypass the
allowlist.

### Startup checks (`DiscoveryModeGuard`)

Before any bean exists, so a rejected configuration never contacts a registry:

- `eureka.client.register-with-eureka` must be `false`, always (Spring Cloud's
  default is `true`).
- `eureka.client.enabled` must be exactly `true` or `false`: Spring Cloud starts
  the client for `on`, `1`, blank or a missing value too, but the authenticated
  registry client applies only to `true`.
- With the client on: `EUREKA_REGISTRY_USERNAME` and `EUREKA_REGISTRY_PASSWORD`
  must be set, and every registry URL must be `http(s)` with a host and **no user
  info** (the Eureka client logs its endpoint URL on errors).
- With discovery on: the Eureka client must be on, and the allowlist must be
  complete and valid (below).

Messages name the property and never repeat a value. Spring Cloud still logs
`Registering application API-GATEWAY with eureka with status UP` at startup: that
only sets the local instance status (`EurekaServiceRegistry`); the Netflix client
logs `Not registering with Eureka server per configuration` and sends nothing.

### Registry account

The gateway reads the registry with discovery-server's **`registry-reader`**
account, which may only `GET /eureka/apps/**` (no register, heartbeat, status,
metadata or cancel, no other registry endpoint, no dashboard), never with the
services' `registry-client` account, which can register as any service. The
credentials are an HTTP Basic header on every registry call
(`EurekaRegistryClientConfig`), never part of `EUREKA_DEFAULT_ZONE`.

| Variable / file | Compose value |
|---|---|
| `EUREKA_CLIENT_ENABLED` | `true` |
| `EUREKA_DEFAULT_ZONE` | `http://discovery-server:8761/eureka/` |
| `EUREKA_REGISTRY_USERNAME` | `registry-reader` |
| `EUREKA_REGISTRY_PASSWORD` | file `config/eureka-registry.password` in the gateway's `dev-secrets` directory (config tree), generated by `dev-secrets` |

### The allowlist

The registry is **not trusted**: anyone holding a registry write account can add
an entry under any application name, with any host and port. A discovered
instance is used only if every one of these holds; otherwise it is ignored as if
it were not registered:

- it is registered under the route's service ID, and is `UP`;
- it is plain `http` (a secure port is rejected);
- its host and port, parsed strictly (DNS name or IPv4 and a port; no scheme,
  user info, path, IPv6, `%`, whitespace), are one of the route's allowlisted
  `host:port` pairs;
- its URI parses to exactly that host and port, with no user info, path or query.

The request then goes to `http://<allowlisted host>:<port>`, built from the
allowlist entry, never from registry strings, through the same `uri()` step the
static routes use. The check runs on the instance list before the load balancer
chooses (a poisoned entry can neither receive a request nor crowd out a valid
one) and again on the chosen instance. A rejection logs one WARN line with the
service ID and reason, at most once a minute, never the rejected host.

```yaml
gateway.discovery.routes:          # application.yaml; one entry per Java route, all required
  candidate:
    service-id: candidate-service  # spring.application.name of the service
    instances: candidate-service:8083   # comma-separated host:port list
```

The shipped entries are the Compose names and ports (`auth-service:8081` …
`offer-service:8087`). Override one with e.g.
`GATEWAY_DISCOVERY_ROUTES_CANDIDATE_INSTANCES=candidate-service:8083,candidate-service-2:8083`.
With discovery on, a missing route, an empty list, a malformed entry, a `legacy`
or unknown route, or two routes with one service ID stops startup.

### Failures and staleness

| Situation | Result |
|---|---|
| No admitted instance (none registered, none UP, all rejected) | 502 `UPSTREAM_UNAVAILABLE`, nothing of the request sent anywhere |
| Instance refuses connections / unknown host / no connection in 2 s | 502 `UPSTREAM_UNAVAILABLE` |
| Instance does not answer within the read timeout | 504 `UPSTREAM_TIMEOUT` |
| Registry unreachable after the first fetch | The last fetched registry keeps serving |

The registry is fetched every **10 s** (`eureka.client.registry-fetch-interval-seconds`;
Spring Cloud's default is 30 s), and the **load-balancer cache is off**
(`spring.cloud.loadbalancer.cache.enabled=false`): the discovery client already
answers from the Eureka client's in-memory copy, so a cache (default TTL 35 s)
would only add staleness. discovery-server adds its own response cache (up to
30 s) on top. So an instance is followed within roughly 10-40 s of a
registration change. Known limits:

- A dead instance that did not deregister stays listed until discovery-server
  evicts it (90 s lease plus eviction). Requests to it fail fast (502/504) and are
  **not retried** on another instance (no retries, so non-idempotent requests are
  never repeated).
- The services do not report their health to the registry: an instance whose
  database is down is still `UP` in Eureka.
- The allowlist pins addresses, not identities: an entry for an allowlisted
  address is accepted whoever registered it (it still reaches the real container,
  by its Compose DNS name).

## Upstream HTTP

The gateway proxies with Spring Boot's JDK HTTP client pinned to **HTTP/1.1**
(`UpstreamHttpClientConfiguration`). The client's default would ask every
upstream to switch to HTTP/2 (`Connection: Upgrade, HTTP2-Settings`,
`Upgrade: h2c`); the legacy backend's Uvicorn rejects such a request when it has
a body (`400 Invalid HTTP request received`), which broke the legacy POST routes
against the real backend. `UpstreamHttpVersionIntegrationTest` covers it.

## Correlation ID

`CorrelationIdFilter` picks one `X-Correlation-Id` per request. A client value is
kept only if it is a plain token (1-64 of `A-Z a-z 0-9 . _ : -`, starting with a
letter or digit); anything else is replaced by a new UUID, so a client cannot
inject log lines or oversized values. The chosen ID is returned on every gateway
response (proxied, gateway errors, frontend files), forwarded to the service, and
included in every gateway log line (`logging.pattern.correlation`). Services do
not log it yet.

## CSRF

The business services (job, candidate, application, document, interview, offer)
authenticate the `auth_access` cookie but have no CSRF check of their own, so the
gateway applies Auth Service's double-submit rule on their routes
(`CsrfProtection`): an unsafe request (not GET, HEAD, OPTIONS, TRACE) that carries
`auth_access` must send `X-CSRF-Token` equal to the readable `auth_csrf` cookie,
otherwise **403 `CSRF_TOKEN_INVALID`** and the service is never called.

- Requests without `auth_access` (Bearer API clients, anonymous public token
  links such as offer review or JD confirmation) are not affected.
- No path is exempt on those routes; the SPA sends the header on every unsafe
  request (`frontend/src/lib/api.js`).
- Auth routes (`/auth`, `/users`, `/roles`) are left to Auth Service's own
  `CsrfFilter`, which exempts its credential endpoints (login, refresh, logout, ...).
- Legacy routes are public and use the legacy backend's own session.
- Service-to-service calls never pass through the gateway.

## Client address

The gateway is the edge, so its TCP peer is the client. Every proxied request
carries `X-Forwarded-For: <peer address>`, and only that: anything the client
sent in `X-Forwarded-For` is discarded, and other client `X-Forwarded-*` /
`Forwarded` headers are dropped. Services honour the header only from their
trusted proxies, so add the gateway's address to Auth Service's
`AUTH_RATE_LIMIT_TRUSTED_PROXIES` (default: loopback) and the legacy backend's
`trusted_proxies` setting (`app/config/settings.py`). Otherwise every user
shares one rate-limit bucket.

## Serving the frontend

Set `GATEWAY_FRONTEND_LOCATION` to the built frontend (`npm run build` →
`frontend/dist`), e.g. `file:/app/frontend/`, and the gateway serves it on the
same origin as the API:

- existing files are served; `/assets/**` (content-hashed) with one-year
  immutable caching, everything else including `index.html` with `no-cache`;
- a path without a file extension (a client-side route such as
  `/candidates/12`) gets `index.html`;
- `/api`, `/internal`, `/actuator` and `/error` are never served from the
  frontend; path traversal is rejected;
- responses carry `X-Content-Type-Options: nosniff`, `X-Frame-Options:
  SAMEORIGIN` and `Referrer-Policy: strict-origin-when-cross-origin`.

Unset (the default), the gateway serves no static files.

## When a service cannot answer

Only for proxied routes, and only when no response was received. A response the
service did send, including its own 4xx/5xx, passes through unchanged.

| Situation | Status | `error` |
|---|---|---|
| Connection refused, connect timeout, unknown host, other I/O failure | 502 | `UPSTREAM_UNAVAILABLE` |
| Read timeout expires before the gateway has sent response headers to the client | 504 | `UPSTREAM_TIMEOUT` |

The body is the same JSON shape as the 404s, with a fixed message. It never
contains the upstream URL, host, port or exception details. Each failure logs one
WARN line with the route ID and exception class name only.

| Variable | Default | Property |
|---|---|---|
| `GATEWAY_CONNECT_TIMEOUT` | `2s` | `spring.http.clients.connect-timeout` |
| `GATEWAY_READ_TIMEOUT` | `120s` | `spring.http.clients.read-timeout` |

One value applies to every route (the Web MVC gateway has no per-route
timeouts).

### What the read timeout covers

`GATEWAY_READ_TIMEOUT` (default `120s`) sets the read timeout of the underlying
HTTP client. In practice it is a **total deadline for the whole upstream
exchange**, not just a wait for response headers. It can cover:

- establishing the connection,
- uploading the request body,
- waiting for the response headers,
- streaming the response body.

What happens when it expires depends on whether the gateway has already
committed response headers to the client:

- **Before headers are committed:** the route's error handler returns
  504 `UPSTREAM_TIMEOUT`.
- **After headers are committed:** the status has already been sent, so the
  response cannot be replaced with a 504. The timeout closes the upstream
  stream and the response body the client receives may be truncated.

The route's `onError` handler only sees failures raised while the request is
being proxied, up to the point the response is returned. It does not handle
failures that occur later, while the response body is being streamed to the
client; those produce no gateway error response and no
`Upstream request failed` log line. `UpstreamBodyStallIntegrationTest` covers
truncation of a `Content-Length` response; chunked responses and connection
resets mid-body are not covered.

Keep `GATEWAY_CONNECT_TIMEOUT` shorter than `GATEWAY_READ_TIMEOUT`: the read
deadline also runs while connecting, so a read timeout that expires first would
report a slow connection as 504 instead of 502.

## Audit and test reports

- [docs/API_GATEWAY_AUDIT.md](docs/API_GATEWAY_AUDIT.md): architecture, service inventory, route-to-controller matrix, security findings, production requirements.
- [docs/API_GATEWAY_TEST_REPORT.md](docs/API_GATEWAY_TEST_REPORT.md): commands, results and the real-service integration runs.

## Run and test

```bash
./mvnw spring-boot:run   # :8080, health :8091, static mode; needs the services for proxied routes
./mvnw test              # boots the gateway against in-process stub upstreams and registries
./mvnw test -Dtest='*DiscoveryModeTest,Discovery*Test'   # the discovery-mode tests only
```

16 routing and security test classes run twice: as `*IntegrationTest` (static)
and as `*DiscoveryModeTest` (`@DiscoveryMode`: the Java routes resolved through a
127.0.0.1 registry stub and the allowlist, their static URLs pointed at a closed
port). Three run in static mode only, because they bring their own upstream
setup: `FrontendHostingIntegrationTest` (static files, no upstream),
`UnavailableUpstreamIntegrationTest` (refused connections; in discovery mode the
same case is in `DiscoveryRoutingIntegrationTest`) and
`UpstreamBodyStallIntegrationTest` (a body that stalls after the headers: tested
in static mode only, as it happens after the upstream is chosen).
`DiscoveryRoutingIntegrationTest` covers mapping, multiple instances,
missing and refused instances, 17 kinds of poisoned registry entries, recovery
and registry outages.

Tests never reach a real registry or service: `TestIsolation` and
`TestIsolationGuard` (registered in `src/test/resources/META-INF/spring.factories`)
force the Eureka client off and every upstream to a closed port unless a test
opts in to its own 127.0.0.1 stubs, and refuse a context whose registry, upstream
or allowlist points anywhere else, or at a port the local stack uses.

## Docker

`Dockerfile` builds one image with the gateway **and** the built frontend
(`/app/frontend`, `GATEWAY_FRONTEND_LOCATION=file:/app/frontend/`). The frontend
comes from a second, named build context:

```bash
# from the repository root
docker compose build api-gateway
# or without Compose
docker build --build-context frontend-src=frontend -t talent-hiring/api-gateway:local services/api-gateway
```

The image runs as a non-root user, exposes 8080 (traffic) and 8091 (health
only; the image's `HEALTHCHECK` uses it, Compose never publishes it). In the
root `compose.yaml` the gateway is the only published application port
(`127.0.0.1:8080`), runs in **discovery mode** (it also joins the internal
`discovery` network and mounts its `dev-secrets` directory, which holds only the
registry-reader password), reaches the services by Compose name, and has a fixed
internal address (`GATEWAY_INTERNAL_IP`) that auth-service and the legacy API
trust for `X-Forwarded-For`. See [docs/DOCKER.md](../../docs/DOCKER.md).
