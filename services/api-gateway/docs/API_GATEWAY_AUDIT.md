# API Gateway Audit

**Branch:** `feature/api-gateway` (base commit `3433192`, plus the uncommitted changes in §8)
**Date:** 2026-10-12 (second revision: Spring Boot API Gateway as the only backend entry point)
**Decision this revision implements:** the Spring Boot API Gateway is the sole API gateway and reverse-proxy layer. No nginx or other reverse proxy in the application request path.
**Revision 2026-10-16 (`feature/api-gateway-eureka`):** discovery-based routing through Eureka with a read-only registry account and a per-service instance allowlist; see §11. Sections 1-10 are unchanged and describe static routing, still the default outside Docker.

Each finding is marked:

- **Verified (real):** a request against real running services on 2026-10-12.
- **Verified (test):** an automated test executed on 2026-10-12.
- **Verified (code):** read in the source or configuration.
- **Assumption:** not verified.

Commands and counts are in [API_GATEWAY_TEST_REPORT.md](API_GATEWAY_TEST_REPORT.md).

---

## 1. Architecture

### Development (implemented, verified)

```
Browser ──► Vite dev server :5173 ── /api/** (one rule) ──► Spring Boot API Gateway :8080
                 (serves the app)                               │
                                                                ├─► auth :8081  job :8082  candidate :8083
                                                                ├─► application :8084  document :8085
                                                                ├─► interview :8086  offer :8087
                                                                ├─► legacy Python :8000 (5 public APIs only)
                                                                └─► JSON 404 ENDPOINT_NOT_MIGRATED (everything else)
```

### Production target (implemented in the gateway, verified locally; NOT deployed)

```
Browser ──HTTPS──► Spring Boot API Gateway :443/:8080 (single public endpoint, one origin)
                     ├─ GET /, /assets/**, client routes ─► built frontend (GATEWAY_FRONTEND_LOCATION)
                     └─ /api/** ─► Java services and legacy backend on a private network
                   (management :8091 private; services and their databases private)
```

### Production today (unchanged, deliberately)

```
Browser ──► nginx web container (frontend/nginx.conf) ── all /api ──► legacy Python api:8000
```

The current production path is left untouched: no deployment of the gateway or the Java services exists yet (§7).

## 2. Service inventory and ports

Ports were confirmed in each module's `application.yaml`. *Verified (code)*

| Component | Module | Port | Health | Reached through the gateway | Real check |
|---|---|---|---|---|---|
| React frontend | `frontend/` | 5173 (dev) | — | Vite proxies `/api` → gateway; production: served by the gateway | Verified (real) |
| API Gateway | `services/api-gateway` | 8080, management 8091 | `:8091/actuator/health` only | — | Verified (real) |
| Auth Service | `services/auth-service` | 8081 | `/actuator/health` | `/api/v1/auth`, `/users`, `/roles` | Verified (real) |
| Job Service | `services/job-service` | 8082 | same | `/api/v1/jobs`, `/analytics/requirements-report` | Verified (real) |
| Candidate Service | `services/candidate-service` | 8083 (`SERVER_PORT`) | same | `/api/v1/candidates` | Verified (real) |
| Application Service | `services/application-service` | 8084 | same | `/api/v1/applications`, `/jd-confirmation`, `/application-logistics` | Verified (real) |
| Document Service | `services/document-service` | 8085 | same | `/api/v1/documents` | Verified (real) |
| Interview Service | `services/interview-service` | 8086 | same | `/api/v1/interviews` | Verified (real) |
| Offer Service | `services/offer-service` | 8087 | same | Offer rules (§3) | Verified (real) |
| Notification Service | `services/notification-service` | 8089 (`SERVER_PORT`) | same | **None, internal only** | Not started (no public route) |
| Legacy Python backend | `talent-hiring-portal/backend_python` (outside this repo), container `hanats-api` | 8000 | `/health` | 5 public APIs (§4) | Verified (real, read-only) |
| Rate Card, Audit services | — | — | — | Not implemented | — |

## 3. Route matrix: frontend → gateway → service

**Sources:** all `api.*`, `publicApi.*` and `fetch` calls in `frontend/src` (80 distinct method+path patterns, tests excluded); `ServiceRoutesConfiguration`; every controller's `@*Mapping` on this branch; the legacy backend's routers and its live OpenAPI document.

**Auth:** each Java service checks the JWT (`auth_access` cookie or Bearer) and `@PreAuthorize` permissions itself.

**Status:**
- **Working:** a real request through the gateway reached the controller.
- **Routed:** the path is mapped and the controller exists (code), but no request was sent.

| API family | Frontend calls | Gateway → upstream | Controller | Status |
|---|---|---|---|---|
| Auth | POST `/auth/login`, `/logout`, `/refresh` (api.js), `/change_password`, `/candidate/activate` | auth :8081 | `AuthController` | **Working** (login, refresh, logout, change_password, signup-onetime) |
| Users | GET `/users/me`, `/users/staff`, `/users/recruiter-options`, `/users/hiring-manager-options`; POST `/users/staff`; PATCH `/users/staff/{id}` | auth | `UsersController` | **Working** (`/me`, `/staff`); others routed |
| Roles | GET `/roles`, `/roles/modules`; POST `/roles`; PUT/DELETE `/roles/{name}` | auth | `RolesController` | **Working** (GET `/roles`); others routed |
| Jobs | GET `/jobs`, `/jobs/{id}`, `/jobs/{id}/distributions`, `/jobs/{id}/report`; POST `/jobs`, `/jobs/{id}/…` (approval, distributions); PUT `/jobs/{id}`; PATCH `/jobs/{id}/status`; DELETE `/jobs/{id}` | job :8082 | `JobController` | **Working** (GET `/jobs`); others routed |
| Requirements report | GET `/analytics/requirements-report` | job | `AnalyticsController` | **Working** |
| Candidates | GET `/candidates/{id}`, `/search`, `/by-recruiter/{r}`, `/{id}/resume`, `/export`; POST `/candidates`, `/bulk`, `/transfer`; PUT `/candidates/{id}` | candidate :8083 | `CandidateController`, `…SearchController`, `…RecruiterController` | **Working**: create with base64 résumé, résumé download (byte-identical), search, CSV export with `X-Total-Rows`/`X-Missing-Ids` |
| Applications | GET `/applications`, `/by-candidate`, `/by-candidates`, `/by-job`, `/by-status`, `/queues`, `/my-applications…`; POST `/applications`, `/bulk-status`, `/my-applications/{id}/jd-confirmation`; PATCH `/{id}/status` | application :8084 | `ApplicationController`, `WorkQueueController` | **Working** (GET `/applications`, `/queues`); others routed |
| JD confirmation / logistics (public) | GET/POST `/jd-confirmation/{token}`, `/application-logistics/{token}` | application | `JdConfirmationController`, `LogisticsController` | Routed |
| Documents | None directly (uploads are base64 in candidate/job JSON) | document :8085 | `DocumentController` | **Working** (GET by owner; résumé storage via candidate-service) |
| Interviews | GET `/interviews`, `/interviews/my-interviews/by-application/{id}`; POST; DELETE `/{id}` | interview :8086 | `InterviewController` | **Working** (GET); outage → 502 verified |
| Offers (Java) | GET `?candidateId=`, `/{uuid}`, `/my-offers/…`; PATCH `/{uuid}/withdraw`; POST `/{uuid}/public-link`, `/my-offers/…/respond`, POST `/offers` + `X-Offer-Api: java`; public `/offers/public/review`, `/respond` | offer :8087 | `OfferController`, `PublicOfferController` | **Working** (`?candidateId=`; unknown UUID → `OFFER_NOT_FOUND` from offer-service) |
| **Careers (legacy, public)** | GET `/careers/jobs`; POST `/careers/apply` | **legacy :8000** | `careers.py` | **Working** (GET: body byte-identical to the legacy backend). POST routed, not sent to the real backend (it writes data) |
| **Rate-card response (legacy, token)** | GET `/rate-card-response/{token}`; POST `/{token}/accept`, `/{token}/request-revision` | **legacy :8000** | `rate_cards.py` `public_router` | **Working** (GET with unknown token: status and body identical to the legacy backend). POSTs routed, not sent |
| Analytics overview | GET `/analytics/overview` | gateway 404 `ENDPOINT_NOT_MIGRATED` | Python only, needs session | **Blocked** (§6) |
| Settings, Search, Audit, AI | GET/POST `/settings`; GET `/search`; GET `/audit`; POST `/ai/*` (5) | gateway 404 | Python only, need session | **Blocked** (§6) |
| Staff rate cards | GET/POST/PUT `/rate-cards*` | gateway 404 | Python only, needs session | **Blocked** (§6) |
| Legacy offers | GET `?candidate_id=`, `/employment-types`; PATCH `/{int}/status`; POST `/{int}/onboard`; unmarked POST `/offers` | gateway 404 | Python only, need session | **Blocked** (§6) |
| Notification / internal | None | `/internal/**` → 404 | service-token endpoints | **Internal by design**. Verified 404 |

**Every frontend API call** maps to a gateway route with an existing controller, or to the gateway's explicit `ENDPOINT_NOT_MIGRATED` response. No call is routed to an arbitrary service, and no frontend code addresses a backend host or port. *Verified (test + real bundle scan)*

## 4. Legacy APIs integrated

| Method and path | Legacy handler | Auth | Evidence |
|---|---|---|---|
| `GET /api/v1/careers/jobs` | `careers.open_jobs` | Public | Router has no auth dependency; live OpenAPI lists `get`; real response identical through the gateway |
| `POST /api/v1/careers/apply` | `careers.apply` | Public, rate-limited, CAPTCHA | Router: `public_form_rate_limit` only; OpenAPI `post`; gateway stub test. **Not sent to the real backend** (it would create a candidate in its data) |
| `GET /api/v1/rate-card-response/{token}` | `rate_cards.view_rate_card` | Token | `public_router` (rate limit only); real response identical through the gateway |
| `POST /api/v1/rate-card-response/{token}/accept` | `candidate_accept` | Token | `public_router`; OpenAPI `post`; stub test |
| `POST /api/v1/rate-card-response/{token}/request-revision` | `candidate_request_revision` | Token | `public_router`; OpenAPI `post`; stub test |

The legacy CSRF middleware applies only when its own `ats_access` cookie is present (`app/core/csrf.py`), so these public POSTs aren't blocked by the Java cookies the browser also sends. *Verified (code)*

## 5. Security verification

| Requirement | Result | Basis |
|---|---|---|
| Authentication | Missing or invalid credentials → 401 at every service checked (auth, job, candidate; direct access too) | Verified (real) |
| JWT expiry | A correctly signed token with `exp` in the past → 401 at auth (Bearer and cookie), job, candidate | Verified (real) |
| JWT integrity | One changed signature character → 401; `tenantId` claim changed with the original signature → 401 | Verified (real) |
| Refresh | Refresh cookie (`Path=/api/v1/auth/refresh`) works through the gateway, issues a different access token, which works | Verified (real) |
| Logout | `Max-Age=0` on cookies; afterwards 401 | Verified (real) |
| Cookie attributes | `auth_access` `Path=/api` HttpOnly SameSite=Lax; refresh HttpOnly; `auth_csrf` `Path=/` readable; no `Secure` over local http (production needs `AUTH_COOKIE_SECURE=true` or a `prod` profile) | Verified (real) / code |
| CSRF | auth-service: cookie POST without `X-CSRF-Token` → 403 `CSRF_TOKEN_INVALID`; with it → passes. Other Java services have no CSRF filter | Verified (real) / code |
| CORS / preflight | Same-origin in both dev (Vite keeps Host, gateway preserves it) and production (gateway serves the app), so no CORS is needed. Only auth-service has a CORS config; the gateway answers preflights without CORS headers | Verified (real, test) |
| Client IP / rate limiting | **Changed:** the gateway now sends `X-Forwarded-For: <TCP peer>` and discards client-supplied values (spoofed `203.0.113.9` never reaches a service). Services must list the gateway as trusted proxy | Verified (test). Not observable in the real run: every local client is 127.0.0.1 |
| Cross-tenant access | Tenant B gets 404 for tenant A's candidate and résumé and 0 search results; `X-Tenant-Id` spoof → 403 | Verified (real) |
| Authorization | Stays in the services (`@PreAuthorize`); the gateway makes no decisions; direct calls still require a token | Verified (real) / code |
| Internal endpoints | `/internal/**`, `/actuator/**` → 404 on :8080; management on :8091 only; Notification has no route | Verified (real, test) |
| Safe errors | Fixed messages, no query, host, port or exception details (502 verified on a real outage, both through Vite and directly) | Verified (real) |
| Logs | No access token, refresh token, CSRF value or password in any service or gateway log after login, CSRF failure, 502 and failed login | Verified (real) |
| Static hosting | Path traversal (`/../`, `%2e%2e`) rejected (400/404), never served; `/api`, `/internal`, `/actuator` never return `index.html`; `nosniff`, `SAMEORIGIN` headers | Verified (test) |
| Secrets and private keys | Gateway holds none. Real runs used freshly generated keys (git-ignored `local-dev/.keys/gw-it/`); no committed key was used. **8 private keys remain committed** in the repo; rotation status unknown. *Update 2026-10-16:* in the Docker stack the gateway now holds one secret, discovery-server's read-only `registry-reader` password (file `config/eureka-registry.password`, generated per machine by `dev-secrets`, mounted read-only, 0400); it is never committed, in an image, an environment variable or a URL. Natively (static mode) it still holds none. See §11 | Verified (repo); update Verified (real) |

## 6. Blocked: legacy APIs that need a session

The legacy backend authenticates with its own `ats_access` cookie (HS256, its own secret and user IDs). A Java session gets **401** there; this was observed: direct `GET /api/v1/settings` with a valid Java token → 401. In `frontend/src/lib/api.js`, a 401 triggers a refresh, a second 401, and then the logout handler. Routing these APIs through the gateway would therefore **log users out**. They keep the gateway's 404 `ENDPOINT_NOT_MIGRATED`, which shows an error but keeps the session.

**Affected:** settings, search, audit, AI (5), staff rate cards (10), legacy offers (`?candidate_id=`, `/employment-types`, `/{int}/status`, `/{int}/onboard`, unmarked POST), analytics overview.

**Options (each needs an owner decision; none implemented):**
1. Implement them in Java services (the migration path).
2. Change the legacy backend to verify the Java RS256 token with Auth Service's public key and map users (a legacy code change outside this repo).
3. A gateway token exchange: rejected for now, because it changes the identity architecture.

## 7. Production deployment without nginx: requirements

The gateway now supports serving the frontend (`GATEWAY_FRONTEND_LOCATION`), which removes the need for any web server or reverse proxy in front of it. Verified locally: the built `frontend/dist` served by the gateway on :8080, plus login, API and legacy calls on the same origin (53 real checks). **Not deployed or verified in any hosted environment.**

| # | Requirement | Status |
|---|---|---|
| 1 | Build artefact: `npm run build` → copy `dist/` next to the gateway (e.g. `/app/frontend`); set `GATEWAY_FRONTEND_LOCATION=file:/app/frontend/` | **Packaged:** `services/api-gateway/Dockerfile` builds the gateway image with the built frontend at `/app/frontend`. Verified in the local Docker stack ([docs/DOCKER.md](../../../docs/DOCKER.md)) |
| 2 | TLS terminated **by the gateway** (Spring Boot `server.ssl.*` / SSL bundle with the certificate and key from a secret store), listening on 443 or behind a plain TCP (L4) port mapping | Not configured; certificate source to decide |
| 3 | DNS: the public hostname (A/AAAA) points only at the gateway host | Infrastructure task |
| 4 | Network: services (8081–8089), their databases, the legacy backend and gateway management (8091) on a private network, not publicly reachable | Infrastructure task. Services already reject unauthenticated calls, but must not be public |
| 5 | Cookies: `AUTH_COOKIE_SECURE=true` (or a `prod` profile) so cookies get `Secure` over HTTPS | Configuration |
| 6 | Client IP: gateway address in `AUTH_RATE_LIMIT_TRUSTED_PROXIES` and the legacy `trusted_proxies` setting. If anything is ever placed in front of the gateway, the forwarding filter must be revisited | Configuration |
| 7 | Service URLs: `AUTH_SERVICE_URL` … `OFFER_SERVICE_URL`, `LEGACY_API_URL` set to private addresses | Configuration |
| 8 | Keys and secrets from a secret store; rotate the committed keys first | **Blocker** |
| 9 | Deployment artefacts for the 8 Java services and the gateway (images or packages, startup, health probes on management ports) | **Images exist:** one Dockerfile per service (non-root, health checks, no keys in the image) and a local Compose stack. No registry, CI/CD or hosted deployment |
| 10 | Cut-over: retire `frontend/nginx.conf` / `frontend/Dockerfile` only after 1–9 are verified | Not started; the production path is unchanged |

If an L7 load balancer, CDN or ingress controller is wanted later for TLS or scaling, it would be another proxy in the request path. That conflicts with this decision and needs explicit approval.

## 8. Files changed (uncommitted on `feature/api-gateway`) and why

| File | Change | Why |
|---|---|---|
| `frontend/vite.config.js` | One proxy rule `/api` → gateway (`VITE_GATEWAY_TARGET`, default :8080); removed per-area routes, the offer regex/header split and the `VITE_API_TARGET` fallback | The gateway is the only entry point and owns all routing decisions |
| `frontend/src/lib/viteProxy.test.js` | Asserts the single gateway rule, and **scans all frontend source for direct backend hosts or ports** | Guards "no call bypasses the gateway" |
| `frontend/src/lib/offerApi.test.js` | Vite offer-split tests replaced by "all offer calls go to the gateway"; the split is tested in the gateway (`OfferRoutingIntegrationTest`) | The split moved |
| `services/api-gateway/.../config/ServiceRoutesConfiguration.java` | Added the `legacy` route: 5 public legacy APIs by exact method and path | Supported legacy APIs through the gateway |
| `services/api-gateway/.../config/GatewayServicesProperties.java`, `application.yaml` | `gateway.services.legacy` (`LEGACY_API_URL`, default `http://localhost:8000`); documented `GATEWAY_FRONTEND_LOCATION` | Configuration |
| `services/api-gateway/.../filter/ClientAddressForwardingFilter.java` (new) | `X-Forwarded-For` = TCP peer; client values discarded | Without it, every user shares one rate-limit bucket in auth and legacy, and spoofing must stay impossible |
| `services/api-gateway/.../config/FrontendHostingConfiguration.java` (new) | Optional static hosting of the built SPA, with caching and security headers | Production without nginx |
| Gateway tests | New `LegacyRoutingIntegrationTest` (23), `FrontendHostingIntegrationTest` (19); `ForwardedHeadersIntegrationTest` rewritten (3); `EdgeRejectionIntegrationTest`: 2 rows changed from "unmigrated" to wrong-method cases; `GatewayIntegrationTest`, `UnavailableUpstreamIntegrationTest`, `UpstreamBodyStallIntegrationTest` register the legacy upstream | Cover the new behaviour; the two edge rows' old meaning became intentionally false |
| `run-all.bat` | Starts the gateway before the frontend (previous revision) | Dev startup |
| `README.md`, `frontend/README.md`, `services/api-gateway/README.md` | Gateway-only routing, legacy routes, frontend hosting, production status | Docs matched the earlier routing |
| `services/candidate-service/pom.xml` | `-Duser.timezone=Asia/Kolkata` for `spring-boot:run` (previous revision) | Startup failed against PostgreSQL without legacy zone aliases |
| `services/api-gateway/src/test/.../RequestBodyEncodingIntegrationTest.java` (new, previous revision) | Form, multipart and 20 MB bodies | Coverage |
| `services/api-gateway/docs/*.md` | This audit and the test report | Deliverables |

**API compatibility:** no request or response contract changed for any working API. Changes in behaviour:
- Legacy pages that need a session now get a JSON 404 instead of being sent to the legacy backend (where they got a 401 and a logout).
- The public careers and rate-card-response APIs are now served through the gateway.

## 9. Local startup

```bash
# Windows, everything (services → gateway → frontend):
run-all.bat

# or individually, each from its module directory:
cd services/<service> && ./mvnw spring-boot:run          # 8081–8087, 8089
cd services/api-gateway && ./mvnw spring-boot:run         # :8080, health :8091
#   optional: LEGACY_API_URL=http://localhost:8000 (default)
#   optional: GATEWAY_FRONTEND_LOCATION=file:///<repo>/frontend/dist/  (serve the built app)
cd frontend && npm run dev                                # :5173 → /api → :8080
```

## 10. Remaining security issues and blockers

1. **Committed private keys** (8, including auth's user-JWT signing key): rotate and move to a secret store. Separate track.
2. **Session-bound legacy APIs blocked** (§6): needs an owner decision.
3. **Production not deployed** (§7, items 2, 3, 4, 8, 9).
4. **CSRF** only in auth-service; the other services rely on `SameSite=Lax` and same-origin.
5. **Gateway limits and correlation headers configured:** Gateway body/multipart limits added (multipart 15MB/25MB, post/swallow 25MB) and `X-Correlation-Id` generation/forwarding implemented. Gateway-level rate limiting remains service-level (auth login limiter).
6. **Legacy backend `trusted_proxies`** must include the gateway, or its public-form rate limit sees one client.
7. **Not tested:** candidate-portal flows with a candidate account; writes on job, application, interview and offer. Legacy POSTs were sent to a real legacy backend in the Docker stack (its own throwaway `legacy_db`) with validation-failing / invalid-token bodies only: they reach the application (404/422). That run found and fixed an `Upgrade: h2c` request the gateway's HTTP client added, which Uvicorn rejected for every request with a body (see the gateway README, "Upstream HTTP"). A successful `careers/apply` was not sent.
8. **No CI** runs these suites. *Update 2026-10-16: no longer true.*
   `.github/workflows/ci.yml` runs on every push and pull request: the
   `test-api-gateway` job (`./mvnw -B test` in `services/api-gateway`), the
   `test-services` matrix, which includes `discovery-server` and the eight business
   services, and a `secret-scan` job (Gitleaks, pinned image, full history,
   `.gitleaks.toml` + `.gitleaksignore`). Not covered by CI: the runtime checks
   against the Docker stack (docs/DOCKER.md §14).

---

## 11. Service discovery (2026-10-16)

### Design

- **Two modes**, `gateway.discovery.enabled`: static (default; `gateway.services.*`)
  or discovery (the Docker stack): each Java route resolves an instance of its
  Eureka service ID per request. The legacy route is always static. Paths,
  predicates, CSRF, Host, forwarded headers, correlation IDs, timeouts and error
  responses are identical in both modes. Verified (test): 16 routing and
  security test classes run in both modes (`*IntegrationTest`, `*DiscoveryModeTest`);
  the frontend-hosting, refused-upstream and stalled-body classes run in static
  mode only (the refused case is covered for discovery by
  `DiscoveryRoutingIntegrationTest`).
- **Registry access:** read-only `registry-reader` account (discovery-server
  allows it `GET /eureka/apps/**` only), HTTP Basic header, never in the URL.
  The gateway never registers. Verified (real) against the running
  discovery-server; Verified (test).
- **The registry is not trusted:** a per-route allowlist of `host:port` (the
  Compose names) decides which discovered instances may receive traffic; the URL
  is built from the allowlist entry. Poisoned entries (foreign host, other
  spelling, other port, https, user info or path in the host, IPv6, `%`, not UP,
  other application) never receive a request. Verified (test), 17 entry kinds.
- **Not Spring Cloud Gateway's `lb()` filter:** it answers a missing instance
  with a bare 503 exception and builds the URL from the registry entry. A small
  resolver (`DiscoveredUpstreams`) answers the established JSON 502 instead and
  runs after the CSRF check (a rejected request never selects an instance).
  Verified (code, test).
- **Fail closed:** `DiscoveryModeGuard` refuses, before any bean exists:
  registration on; `eureka.client.enabled` other than exactly `true`/`false`
  (`on` would start an unauthenticated client); missing registry credentials;
  user info in a registry URL; discovery without the Eureka client; a missing,
  malformed or extra allowlist entry. Verified (test); Verified (real) with the
  Compose image.
- **Freshness:** registry fetch every 10 s, load-balancer cache off (it would
  only add a 35 s TTL on top of the in-memory registry). Measured (real): a
  restarted service is routed again 16-27 s after it is healthy.
- **Found and fixed during the work:** the Eureka client brings Apache
  httpclient5, after which Spring Cloud Gateway no longer allowed the JDK client
  to send `Host` (the routes silently sent the upstream's host instead of the
  browser's). Fixed with `spring.http.clients.imperative.factory: jdk`; a test
  asserts it, and the Host tests pass in isolated JVMs.

### Results

| Check | Result | Basis |
|---|---|---|
| Gateway suite | 621 tests, 0 failures | Verified (test) |
| discovery-server suite | 57 tests, 0 failures | Verified (test) |
| Reader permissions | GET only; every write 403, registry unchanged | Verified (real), Verified (test) |
| Mapping of each Java route | Each service stopped in turn: only its route 502, then recovered | Verified (real) |
| No eligible instance | Fixed JSON 502, no host or registry data in the body | Verified (real), Verified (test) |
| Registry down after start | Last fetched registry keeps serving | Verified (real), Verified (test) |
| Gateway start without registry | Healthy; Java routes 502 (no static fallback); routable within 44 s of the registry's start | Verified (real) |
| Secrets | Reader password only in the gateway's and discovery-server's files, 0400, uid 10001; 0 occurrences in logs, config, inspect output, working tree | Verified (real) |

Full runtime record: [docs/DOCKER.md §14](../../../docs/DOCKER.md#14-verification-record-2026-10-16-api-gateway-discovery-routing).

### Remaining issues

1. A dead instance that does not deregister stays listed until discovery-server
   evicts it (90 s lease); requests to it fail fast (502/504) and are not retried.
2. The services do not report their health to Eureka: an instance whose
   database is down is still `UP`.
3. The allowlist pins addresses, not identities; the shared `registry-client`
   account can still register, take out of service or remove any service's
   instance (an outage, though no longer a redirection).
4. Registry traffic is plain HTTP on the internal `discovery` network (no TLS).
5. Service-to-service calls still use static URLs (out of scope).
