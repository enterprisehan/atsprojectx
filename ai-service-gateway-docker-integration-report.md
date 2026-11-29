# AI Service Docker Integration, API Gateway Routing, and Frontend Verification Report

## Executive Summary

The final verification and security cleanup of the AI Service integration within the Talent Hiring platform development stack has been successfully completed. Verification was executed against the active local development environment, verifying all 13 Docker containers, API Gateway routing, the Vite frontend dev proxy, authentication, security controls, automated test suites, and live Gemini AI capabilities.

In accordance with strict security and task directives:
1. **Gemini API Key Preserved:** The existing Gemini API key was strictly preserved in both configuration files (`.env` and `services/ai-service/.env`) along with `GEMINI_MODEL=gemini-flash-lite-latest`. The key was not rotated, regenerated, modified, or printed. Because the key was visible in earlier execution outputs, it is documented herein as an **accepted security risk** per explicit task requirements.
2. **Private Key Extraction Eliminated:** All integration and test scripts (`scratch/test_canonical_audit.py`, `scratch/test_docker_integration.py`, `scratch/test_vite_to_ai.py`, `scratch/test_gateway_all_endpoints.py`) have been sanitized to eliminate all retrieval or reading of the Auth Service RSA private signing key from containers or disk. Authentication proceeds exclusively through the supported Auth Service login endpoint (`POST /api/v1/auth/login`), capturing real `auth_access`, `auth_refresh`, and `auth_csrf` cookies.
3. **No JWT Key Rotation in this Task:** The development JWT keys were verified as correctly mounted and functioning across all services. The historical exposure risk from earlier test scripts is reported with a recommendation for a separate remediation task.
4. **All Verification Checks & Automated Tests Passed:** All five migrated AI endpoints, security negative cases, and automated test suites passed without failure (1,179 total automated tests executed and passed).

---

## 1. Environment & Architecture

### Environment Specification
- **Operating System:** Windows 11 (Docker Desktop with WSL2 backend)
- **Docker Engine Version:** 29.4.3
- **Docker Compose Version:** v5.1.3
- **Python Runtime:** Python 3.13.12 (Host & `python:3.13-slim` container)
- **Java Runtime:** Eclipse Temurin 21 (JDK & JRE Noble)
- **Node.js / Vite:** Node.js v20+, Vite 5.4.14
- **Git Branch:** `feature/AI-service`
- **Working-Tree Status:** Modified gateway routes/tests, ignored `.env` files, zero committed secrets.

### Network & Routing Topography

```
Browser / Client (Host)
       |
       |  http://localhost:5173/api/v1/ai/... (Vite Dev Proxy)
       v
+-------------------------------+
|  Vite Dev Server (:5173)      |  (Proxy: /api -> http://localhost:8080)
+-------------------------------+
       |
       |  http://localhost:8080/api/v1/ai/... (Published on 127.0.0.1:8080)
       v
======================== DOCKER INTERNAL NETWORK ========================
+-----------------------------------------------------------------------+
| api-gateway (Spring Boot 4.1.1, :8080 / management :8091)            |
| - Double-submit CSRF validation & Bearer token header forwarding      |
| - Dynamic Eureka discovery with static fallback                       |
| - Route: /api/v1/ai/** -> http://ai-service:8088                      |
+-----------------------------------------------------------------------+
                                  |
               http://ai-service:8088/api/v1/ai/...
                                  v
+-----------------------------------------------------------------------+
| ai-service (FastAPI / Uvicorn, port 8088)                             |
| - RS256 JWT verification via /run/secrets/talent-hiring/              |
| - Live Google Gemini integration (gemini-flash-lite-latest)           |
+-----------------------------------------------------------------------+
        |                         |                         |
        v                         v                         v
+------------------+     +------------------+     +--------------------+
| job-service      |     | candidate-service|     | document-service   |
| (:8082, internal)|     | (:8083, internal)|     | (:8085, internal)  |
+------------------+     +------------------+     +--------------------+
```

---

## 2. Docker Compose Stack Health Audit

All 13 project containers are running and healthy on the `backend` Docker network (`docker compose ps`):

| Container Name | Service | Image | Status | Ports |
|---|---|---|---|---|
| `talent-hiring-ai-service-1` | `ai-service` | `talent-hiring/ai-service:local` | Up (healthy) | 8088/tcp |
| `talent-hiring-api-gateway-1` | `api-gateway` | `talent-hiring/api-gateway:local` | Up (healthy) | 127.0.0.1:8080->8080/tcp |
| `talent-hiring-application-service-1` | `application-service` | `talent-hiring/application-service:local` | Up (healthy) | 8084/tcp |
| `talent-hiring-auth-service-1` | `auth-service` | `talent-hiring/auth-service:local` | Up (healthy) | 8081/tcp |
| `talent-hiring-candidate-service-1` | `candidate-service` | `talent-hiring/candidate-service:local` | Up (healthy) | 8083/tcp |
| `talent-hiring-discovery-server-1` | `discovery-server` | `talent-hiring/discovery-server:local` | Up (healthy) | 127.0.0.1:18761->8761/tcp |
| `talent-hiring-document-service-1` | `document-service` | `talent-hiring/document-service:local` | Up (healthy) | 8085/tcp |
| `talent-hiring-interview-service-1` | `interview-service` | `talent-hiring/interview-service:local` | Up (healthy) | 8086/tcp |
| `talent-hiring-job-service-1` | `job-service` | `talent-hiring/job-service:local` | Up (healthy) | 8082/tcp |
| `talent-hiring-mailpit-1` | `mailpit` | `axllent/mailpit:v1.20` | Up (healthy) | 127.0.0.1:18025->8025/tcp |
| `talent-hiring-notification-service-1` | `notification-service` | `talent-hiring/notification-service:local` | Up (healthy) | 8089/tcp |
| `talent-hiring-offer-service-1` | `offer-service` | `talent-hiring/offer-service:local` | Up (healthy) | 8087/tcp |
| `talent-hiring-postgres-1` | `postgres` | `postgres:16-alpine` | Up (healthy) | 127.0.0.1:15432->5432/tcp |

---

## 3. Secret Protection & Exposure Risk Audit

### 1. Gemini API Key Preservation & Exposure Status
- **Preservation:** The existing key in `.env` and `services/ai-service/.env` was preserved without alteration. The configured model remains `gemini-flash-lite-latest`.
- **Git Ignore Status:** Both `.env` and `services/ai-service/.env` are confirmed untracked and covered by `.gitignore` (`git check-ignore -v .env services/ai-service/.env`).
- **Accepted Security Risk:** Because this key was visible in earlier terminal execution output in prior sessions, it cannot be considered uncompromised. Per explicit instructions, the key is maintained as-is without rotation, and this is formally logged as an accepted development security risk.
- **Redaction Controls:** Test scripts, reports, and logs now redact secret values, outputting only `[PRESENT]` or `[REDACTED]` rather than character fragments or values.

### 2. Elimination of Private Key Extraction from Integration Tests
- **Historical Practice:** Earlier integration scripts (`scratch/test_docker_integration.py`, `scratch/test_vite_to_ai.py`, `scratch/test_gateway_all_endpoints.py`) executed `docker compose exec auth-service cat .../auth_jwt_private_key.pem` or read `services/auth-service/.../private_key.pem` to forge synthetic RS256/RS512 JWTs.
- **Remediation Completed:**
  - All test scripts in `scratch/` were updated to eliminate reading or extracting private keys.
  - Integration tests authenticate exclusively through `POST /api/v1/auth/login` using local test user `admin`, capturing legitimate `auth_access`, `auth_refresh`, and `auth_csrf` cookies.
  - Zero test scripts touch private key files or run container inspection commands.
- **Remaining JWT Key Risk:** The development private signing key generated by `dev-secrets` was previously exposed in logs during earlier test development. Because this task explicitly mandates not rotating the JWT key pair, the keys remain active as currently configured. A separate subsequent task is recommended to rotate the development JWT keypair by re-triggering `dev-secrets`.

---

## 4. Full Integration Audit Results

The following table records the executed runtime verification checks using the standard format:

| Check | Expected | Actual | Status | Evidence |
|---|---|---|---|---|
| Config: Gemini Configuration Preserved (Safe Check) | Keys present in root and ai-service .env, model=gemini-flash-lite-latest | root_key=[PRESENT], ai_key=[PRESENT], model=gemini-flash-lite-latest | PASS | Verified Gemini API key and model configuration safely without displaying secret values |
| Phase 2 Auth: Supported Login Endpoint | HTTP 200 with auth_access and auth_csrf cookies | HTTP 200, auth_access=[REDACTED], auth_csrf=[REDACTED] | PASS | Successfully authenticated as 'admin' via /api/v1/auth/login without private key extraction |
| Setup: Dynamic Job Creation | HTTP 201 with job UUID | HTTP 201, job_id=c9bb9f7f-d984-47f3-b885... | PASS | Job created dynamically with title 'Senior AI Backend Engineer' |
| Setup: Dynamic Candidate Creation | HTTP 201 with candidate ID | HTTP 201, candidate_id=17 | PASS | Candidate created dynamically with resume attached |
| Phase 4 Gateway: /api/v1/ai/parse-resume | HTTP 200 with valid response envelope and payload | HTTP 200, name=Jane Doe, it_skills=Python, FastAPI, Docker... | PASS | Extracts structured skills, experience, and contact details from resume |
| Phase 4 Gateway: /api/v1/ai/match | HTTP 200 with valid response envelope and payload | HTTP 200, overall_match=100.0%, ai_used=True | PASS | Computes match percentage against requisition skills and experience |
| Phase 4 Gateway: /api/v1/ai/match-batch | HTTP 200 with valid response envelope and payload | HTTP 200, results_count=1, cand_match=100.0%, ai_used=True | PASS | Screens candidate batch against requisition using Candidate & Document services |
| Phase 4 Gateway: /api/v1/ai/questions | HTTP 200 with valid response envelope and payload | HTTP 200, available=True, raw_length=2131, sections_count=1 | PASS | Generates technical interview questions via live Gemini AI model |
| Phase 4 Gateway: /api/v1/ai/market-salary | HTTP 200 with valid response envelope and payload | HTTP 200, salary=1800000 - 3200000 INR, demand=High | PASS | Calculates market salary benchmark with live Gemini AI compensation insight |
| Phase 5 Vite Proxy: /api/v1/ai/parse-resume | HTTP 200 identical to Gateway response via Vite proxy | HTTP 200, consistent=True, name=Jane Doe | PASS | Vite forwarded request to port 8080 and returned valid response |
| Phase 5 Vite Proxy: /api/v1/ai/match | HTTP 200 identical to Gateway response via Vite proxy | HTTP 200, consistent=True, overall_match=100.0%, ai_used=True | PASS | Vite forwarded request to port 8080 and returned valid response |
| Phase 5 Vite Proxy: /api/v1/ai/match-batch | HTTP 200 identical to Gateway response via Vite proxy | HTTP 200, consistent=True, results_count=1, cand_match=100.0% | PASS | Vite forwarded request to port 8080 and returned valid response |
| Phase 5 Vite Proxy: /api/v1/ai/questions | HTTP 200 identical to Gateway response via Vite proxy | HTTP 200, consistent=True, available=True, raw_length=2171 | PASS | Vite forwarded request to port 8080 and returned valid response |
| Phase 5 Vite Proxy: /api/v1/ai/market-salary | HTTP 200 identical to Gateway response via Vite proxy | HTTP 200, consistent=True, salary=1800000 - 3200000 INR | PASS | Vite forwarded request to port 8080 and returned valid response |
| Phase 6 Security: Missing Authentication Rejected | HTTP 401 Unauthorized | HTTP 401 | PASS | Gateway / AI Service rejected unauthenticated request |
| Phase 6 Security: CSRF Mismatch Rejected | HTTP 403 Forbidden | HTTP 403 | PASS | Gateway rejected request with mismatched X-CSRF-Token header and cookie |
| Phase 6 Security: Tenant Mismatch Rejected | HTTP 403 Forbidden | HTTP 403 | PASS | Gateway / AI Service rejected tenant mismatch between X-Tenant-ID header and JWT claim |
| Phase 6 Security: Invalid Payload Client Error | HTTP 400 or HTTP 422 Client Error | HTTP 422 | PASS | Validation error properly returned for malformed payload |
| Phase 6 Security: Non-existent Route 404 | HTTP 404 Not Found | HTTP 404 | PASS | Gateway returned 404 for undefined route |

---

## 5. Automated Test Suite Summary

All test suites were executed using the repository's documented build and test tools:

| Suite | Scope / Module | Command Executed | Tests Run | Passed | Failed | Skipped | Status |
|---|---|---|---|---|---|---|---|
| **AI Service** | Unit, Parity & API tests | `python -m pytest tests/` | 188 | 188 | 0 | 0 | **PASS** |
| **API Gateway** | Unit & Integration tests | `.\mvnw.cmd test` | 626 | 626 | 0 | 0 | **PASS** |
| **Frontend** | React / Vite Vitest | `npm test -- --run` | 346 | 346 | 0 | 0 | **PASS** |
| **Integration** | Canonical Stack Audit | `python scratch/test_canonical_audit.py` | 19 | 19 | 0 | 0 | **PASS** |
| **TOTAL** | **Full Platform Verification** | — | **1,179** | **1,179** | **0** | **0** | **PASS** |

### Deterministic Unit Test Isolation
- **Mechanism:** `services/ai-service/tests/conftest.py` configures `app.dependency_overrides` in the `client` fixture to supply an inert `GeminiClient(api_key="")` and mock service dependencies.
- **Benefit:** Unit tests execute deterministically without making live external API calls, consuming quota, or failing on network instability, regardless of whether a real `GEMINI_API_KEY` is present in local `.env` files.
- **Parity Portability:** The 10 legacy parity tests check `LEGACY_ATS_AI_SERVICE_PATH` with `@pytest.mark.skipif(not os.path.exists(...))`. Because the legacy repository is present on this machine, all 10 tests executed and passed.

---

## 6. Gemini Live vs. Fallback Status

- **Status:** **LIVE GEMINI GENERATION ACTIVE & VERIFIED**
- **Configuration:** Both repository root `.env` and `services/ai-service/.env` contain the preserved active `GEMINI_API_KEY` and `GEMINI_MODEL=gemini-flash-lite-latest`.
- **Live Generation Evidence:**
  - `POST /api/v1/ai/questions`: Generated 2,131 characters of structured technical questions tailored specifically to Python, FastAPI, and Docker (`data.available: true`).
  - `POST /api/v1/ai/market-salary`: Produced real-time market benchmark estimates (18L - 32L INR) and nuanced demand commentary (`data.available: true`, `data.demand: "High"`).
  - `POST /api/v1/ai/match` & `POST /api/v1/ai/match-batch`: Expanded prerequisite skills via live model inference (`ai_used: true`).
- **Fallback Verification:** Automated unit tests confirm that if the API key is empty or unconfigured, all endpoints degrade gracefully to heuristic parsing, rule-based matching, and structured envelopes without raising unhandled exceptions or returning HTTP 500.

---

## 7. Files Changed and Rationale

| File Path | Change Description | Rationale |
|---|---|---|
| `services/ai-service/.env` | Preserved `GEMINI_API_KEY` and `GEMINI_MODEL` | Maintains active local AI Service runtime configuration. |
| `services/ai-service/tests/conftest.py` | Overrode `get_gemini_client` and service factories with inert instance in `client` fixture | Isolates unit tests from live external API calls regardless of local `.env` settings. |
| `services/ai-service/tests/unit/test_question_service.py` | Configurable `LEGACY_ATS_AI_SERVICE_PATH` with `@pytest.mark.skipif` | Makes legacy parity tests portable across environments. |
| `services/ai-service/tests/unit/test_matching_service.py` | Configurable `LEGACY_ATS_AI_SERVICE_PATH` with `@pytest.mark.skipif` | Makes legacy parity tests portable across environments. |
| `services/ai-service/tests/unit/test_market_salary_service.py` | Configurable `LEGACY_ATS_AI_SERVICE_PATH` with `@pytest.mark.skipif` | Makes legacy parity tests portable across environments. |
| `scratch/test_canonical_audit.py` | Canonical audit script with safe config check and full token redaction | Eliminates container private-key extraction; tests Gateway, Vite proxy, security negative cases, and dynamic data. |
| `scratch/test_docker_integration.py` | Replaced container private-key extraction with supported `/api/v1/auth/login` | Eliminates private key extraction from legacy docker test script. |
| `scratch/test_vite_to_ai.py` | Replaced disk private-key reading with supported `/api/v1/auth/login` | Eliminates private key reading from legacy vite test script. |
| `scratch/test_gateway_all_endpoints.py` | Replaced disk private-key reading with supported `/api/v1/auth/login` | Eliminates private key reading from legacy gateway test script. |
| `ai-service-gateway-docker-integration-report.md` | Updated report with security risk documentation and sanitized evidence | Factual documentation of executed verification audit without secret exposure. |

---

## 8. Exact Reproduction Commands

### 1. Run Canonical Integration & Security Verification Script
```powershell
python scratch/test_canonical_audit.py
```

### 2. Run AI Service Test Suite
```powershell
cd services/ai-service
python -m pytest tests/
```

### 3. Run API Gateway Test Suite
```powershell
cd services/api-gateway
.\mvnw.cmd test
```

### 4. Run Frontend Vitest Suite
```powershell
cd frontend
npm test -- --run
```
