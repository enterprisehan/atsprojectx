# API Gateway Test Report

**Date:** 2026-10-12, second revision (Spring Boot API Gateway as the only backend entry point)
**Branch:** `feature/api-gateway` (base `3433192` plus uncommitted changes)
**Machine:** Windows 11, JDK 21, Maven 3.9.16 (wrapper), Vite 5.4.21, Docker Desktop.

Everything in this report was **executed in this revision**. The first revision's counts (116 gateway, 308 frontend) are superseded and are not repeated as results here.

## 1. Automated suites

| # | Command (directory) | Result |
|---|---|---|
| 1 | `./mvnw -B test -Dtest='ForwardedHeadersIntegrationTest,LegacyRoutingIntegrationTest,FrontendHostingIntegrationTest,EdgeRejectionIntegrationTest'` (`services/api-gateway`), **first run** | 61 run, **2 failures**: path-traversal requests returned **400**, not the 404 my test expected (Tomcat rejects them before the application). Behaviour is safe; the test was corrected to accept 400 or 404 and to assert that the outside file is never served |
| 2 | `./mvnw -B test -Dtest=FrontendHostingIntegrationTest` | 19 run, 0 failed |
| 3 | `./mvnw -B clean test` (`services/api-gateway`) | **162 run, 0 failures, 0 errors, 0 skipped**, BUILD SUCCESS (12.7 s) |
| 4 | Each of the 18 gateway test classes alone (`./mvnw -B test -Dtest=<Class>`) | All pass in isolation; total 162 |
| 5 | `npx vitest run` (`frontend/`) | **34 files, 293 passed**, 0 failed. Fewer than the previous 308 because per-route Vite tests were replaced by one rule plus a source scan |
| 6 | `npx vite build` (`frontend/`) | Success, 2292 modules |
| 7 | `./mvnw -B -q clean test` (`services/candidate-service`) | **333 run, 0 failures, 0 errors, 0 skipped** (from the surefire XML) |

Gateway test classes: ApiGatewayApplicationTests 1, BinaryBody 3, EdgeRejection 18, UpstreamFailureResponses 7, **ForwardedHeaders 5** (includes peer IP and X-Correlation-Id generation/propagation), **FrontendHosting 19**, **LegacyRouting 23**, ManagementPort 5, MethodAndTrailingSlash 5, OfferRouting 23, QueryStringForwarding 8, RequestBodyEncoding 3, ResponseHeaderForwarding 2, RouteMapping 26, ServiceErrorPassthrough 8, UnavailableUpstream 3, UpstreamBodyStall 1, UpstreamTimeout 2. Total: 162.

**Not executed:** the suites of auth, job, application, document, interview, offer and notification services (unchanged); a dependency vulnerability scan; anything in a hosted environment.

## 2. Real-system checks

### Environment
- **Databases:** throwaway container `gw-it-postgres` (`postgres:16`, `127.0.0.1:15499`, seven service databases). No existing database was touched.
- **Services:** the seven Java services on `127.0.0.1:18081–18087`. The gateway on `127.0.0.1:8080/8091` with:
  - `LEGACY_API_URL=http://127.0.0.1:8000`: the existing `hanats-api` container, identified as the legacy backend by `/health` → "Talent Hiring Portal" and its live OpenAPI listing the 5 routed paths and methods. **Only read-only, public requests were sent to it.**
  - `GATEWAY_FRONTEND_LOCATION` pointing at the freshly built `frontend/dist`.
- All listeners bound to 127.0.0.1 (checked with `netstat`). Keys and secrets freshly generated in the git-ignored `local-dev/.keys/gw-it/`.
- **Not touched:** the existing auth on :8081, your Vite on :5173, the other containers.
- **Scripts** (session scratchpad): `gw-it-start.ps1`, `gw-it-checks.sh`, `gw-it-files.sh`. They print statuses and attributes only, never values.

### A. Production-like: the gateway alone serves app and API (`gw-it-checks.sh http://127.0.0.1:8080`): **53 passed, 0 failed**

- **Health:** 7 services UP; gateway :8091 UP; :8080 `/actuator/health` → 404.
- **Login** → 200 with three cookies (attributes as in the audit §5). `/users/me` by cookie → 200 (`user.tenantId = gw-it-local`); by Bearer → 200; without credentials → 401.
- **CSRF:** without the header → 403 `CSRF_TOKEN_INVALID`; with it → 400 "Invalid old password." (CSRF passed, nothing changed).
- **Tenant header:** mismatch → 403; matching → 200.
- **Real controllers through the gateway:** `/roles`, `/users/staff`, `/jobs`, `/analytics/requirements-report`, `/candidates/search`, `/applications`, `/applications/queues`, `/documents/owners/CANDIDATE/1`, `/interviews`, `/offers?candidateId=1` → all 200.
- **Offers:** unknown UUID → `OFFER_NOT_FOUND` from offer-service; `/offers/42` → `ENDPOINT_NOT_MIGRATED`.
- **Legacy, real backend:**
  - `GET /api/v1/careers/jobs` → 200, **body identical (SHA-256)** to calling the legacy backend directly;
  - `GET /api/v1/rate-card-response/{unknown}` → **404, same body** as direct.
- **Session-bound legacy, with a Java session:** `/settings`, `/audit`, `/search`, `/analytics/overview`, `/offers/employment-types` → `ENDPOINT_NOT_MIGRATED` (no 401, so no logout). Evidence: the legacy backend directly, with the Java token → **401**.
- **Blocked:** `/internal/v1/notifications`, `/internal/v1/candidate-accounts/provision` → 404. Direct to job and candidate without a token → 401.
- **Refresh / logout:** refresh → 200; logout → `Max-Age=0`; then 401.
- **Frontend hosted by the gateway:** `GET /` → the built `index.html`, `no-cache`; a hashed asset → 200 `immutable`; `/candidates` → `index.html`.
- **Bundle scan:** 55 files (54 JS + `index.html`), **0** contain a backend host:port; the only API base is the relative `/api/v1`.

### B. Development path, browser → Vite (127.0.0.1:5174, new single-rule config) → gateway (`gw-it-checks.sh http://127.0.0.1:5174`): **47 passed, 0 failed**
Same checks without section A's frontend-hosting block. Legacy calls are now decided by the gateway (public ones routed, session-bound ones 404).

### C. Uploads, downloads, query parameters (`gw-it-files.sh`): **9/9 via the gateway, 9/9 via Vite**
- `POST /api/v1/candidates` with a ~300 KB binary résumé as base64 JSON (400 KB body), as the frontend sends it → 201/200. candidate-service stored it via document-service.
- `GET /api/v1/candidates/{id}/resume` → 200, `application/pdf`, `Content-Disposition`, 300,016 bytes, **SHA-256 identical** to the upload.
- `/candidates/search?q=<name with space>&size=5&page=1` finds the candidate.
- `/candidates/export?ids=<id>,999999` → 200, `X-Total-Rows: 1`, `X-Missing-Ids: 999999`, CSV contains the candidate.
- Résumé without a session → 401.

### D. JWT expiry and integrity (a token minted with the local test key)
| Request | Result |
|---|---|
| Valid token (control) | 200 |
| Expired token: auth (Bearer), auth (cookie), job, candidate | 401, 401, 401, 401 |
| Signature with one character changed | 401 |
| `tenantId` claim changed, original signature | 401 |
| Refresh → new token differs and works | 200, yes, 200 |

The first attempt at the tampered-signature check produced an *empty* signature (`rev` isn't installed); it was redone with a one-character change.

### E. Cross-tenant isolation (second throwaway tenant `gw-it-other`)
- **Owner** `GET /candidates/1` → 200.
- **Other tenant:** `/candidates/1` → **404**, `/candidates/1/resume` → **404**, search → 0 of the owner's candidates, `X-Tenant-Id: gw-it-local` → **403**.

### F. Real outage
Test interview-service stopped. `GET /api/v1/interviews` via the gateway and via Vite → **502 `UPSTREAM_UNAVAILABLE`**, fixed message, `path` without query, no host, port or exception text. The gateway log has `Upstream request failed: route=interview cause=java.net.ConnectException`; `/jobs` still 200.

### G. Logs
After a login, a normal call, a CSRF rejection, a 502 and a failed login: **0** log files contain the access token, refresh token, CSRF value or password. As a sanity check, the username appears in 1 file (auth's failed-login security event).

**Correction:** this revision's processes were started with PowerShell 5 redirection, which wrote the logs as **UTF-16**. The log scan inside `gw-it-checks.sh` therefore could not match and was a **false pass**. The result above comes from rescanning after converting the logs to UTF-8. The first revision's logs were UTF-8 and its scan was valid. Similarly, the first run of the bundle scan used a wrong relative path, a false pass; it was redone with the absolute path (55 files, 0 matches).

## 3. Cleanup
- **Stopped** (each verified by port, main class and start time): gateway (pid 59064), auth 50460, job 62692, candidate 78808, application 81372, document 67368, interview 61796, offer 62972, my Vite on 5174 (pid 15376).
- `gw-it-postgres` stopped, data kept. Remove with `docker rm -f gw-it-postgres`.
- Test keys stay in the git-ignored `local-dev/.keys/gw-it/`. Test users exist only in the container: `gw-it-admin` (`gw-it-local`), `gw-it-other-admin` (`gw-it-other`), and candidate 1.

## 4. Limitations
- Production deployment (TLS on the gateway, DNS, private networking, secrets) is **not verified**. Only the local production-like mode is.
- Legacy POSTs (`careers/apply`, rate-card accept and request-revision) were checked against stubs only. Sending them to the running legacy backend would write to its data.
- Locally every client is `127.0.0.1`, so the per-client effect of `X-Forwarded-For` on rate limits isn't observable. The header itself is verified by tests.
- Your Vite on :5173 (pid 38336) reloads `vite.config.js` automatically and now sends all `/api` to :8080; it needs a running gateway.

---

## Service discovery (2026-10-16, `feature/api-gateway-eureka`)

```bash
cd services/api-gateway && ./mvnw clean test       # 621 tests, 0 failures
cd services/discovery-server && ./mvnw clean test  # 57 tests, 0 failures
```

| Suite / class | What it proves |
|---|---|
| `*DiscoveryModeTest` (16 classes, 180 tests) | The routing and security tests again with every Java route resolved through a registry stub and the allowlist, static URLs pointed at a closed port |
| `DiscoveryRoutingIntegrationTest` (34) | Service-ID mapping, legacy fixed, round robin over two instances, missing and refusing instances, 17 poisoned entry kinds, CSRF before resolution, recovery within one fetch, registry outage |
| `DiscoveryAllowlistTest`, `DiscoveryRoutingPropertiesTest` | The admission rules and the allowlist validation, including the shipped Compose allowlist |
| `DiscoveryModeGuardTest` | Every refused startup configuration, no values in messages |
| `RegistryReaderClientIntegrationTest`, `RegistryUnreachableTest`, `DiscoveryRegistryUnreachableTest`, `NoRegistryTrafficTest`, `DiscoveryDisabledByDefaultTest` | Reader Basic header, GET only, no credentials in URLs or logs, unreachable registries, no registry traffic in static mode |
| `TestIsolationGuardTest` | No test can reach a real registry, service, or allowlisted address on the stack's ports |
| discovery-server `RegistryReaderSecurityIntegrationTest`, `RegistryReaderAccountStartupTest` | The reader account: GET only on the real server, optional, all-or-nothing, distinct |

Focused classes were also run one per fresh JVM (the Host header permission and
the HTTP client setup are per JVM): `RouteMappingIntegrationTest`,
`RouteMappingDiscoveryModeTest`, `DiscoveryModeActiveTest`,
`DiscoveryDisabledByDefaultTest`, `DiscoveryRegistryUnreachableTest`,
`CsrfProtectionDiscoveryModeTest`, `ForwardedHeadersDiscoveryModeTest`,
`QueryStringForwardingDiscoveryModeTest`, `BinaryBodyDiscoveryModeTest`,
`UpstreamHttpVersionDiscoveryModeTest`, `UpstreamTimeoutDiscoveryModeTest`,
`LegacyRoutingDiscoveryModeTest`, `DiscoveryRoutingIntegrationTest`: all passed.

Runtime checks on the real Docker stack: [docs/DOCKER.md §14](../../../docs/DOCKER.md#14-verification-record-2026-10-16-api-gateway-discovery-routing).
