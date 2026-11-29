# Phase 4 — AI Service Development-Readiness Audit and Local Integration Report

**Date:** October 23, 2026  
**Environment:** Local Development (Windows 11, Java 21, Python 3.13.12, PostgreSQL 18)  
**Target Microservice:** AI Service (`services/ai-service`, port `8088`)  
**Integrated Java Services:** Auth Service (`:8081`), Job Service (`:8082`), Candidate Service (`:8083`), Document Service (`:8085`)  
**Frontend Application:** React + Vite (`:5173`)  

---

## 1. Baseline and Final Test Results

### 1.1 AI Service Pytest Suite (`services/ai-service`)
- **Initial Baseline (after Phase 3.5):** 188 passed in 8.28s (0 failures, 0 errors, 74 warnings).
- **Post-Verification Final Suite:** 188 passed in 7.42s (100% passing rate).
- **Breakdown by Module:**
  - `tests/unit/test_resume_parser.py`: 56 passed (Deterministic resume parsing, date arithmetic, internship isolation, skill matching).
  - `tests/unit/test_matching_service.py`: 23 passed (Scoring logic, experience ratio, Gemini sub-skill expansion, legacy parity).
  - `tests/unit/test_auth.py`: 15 passed (RS256/RS384/RS512 signature validation, claims, expiration, tenant isolation, RBAC).
  - `tests/unit/test_question_service.py`: 14 passed (Prompt assembly, markdown structure parsing, serialization, fallback).
  - `tests/unit/test_market_salary_service.py`: 11 passed (Compensation analyst prompt, regex JSON extraction, fallback).
  - `tests/api/test_parse_resume.py`: 18 passed (Route validation, base64 payload handling, error handling).
  - `tests/api/test_match.py`: 13 passed (Job client integration, composite match contract, 404/422 responses).
  - `tests/api/test_questions.py`: 13 passed (Question generation contract, validation, degradation).
  - `tests/api/test_match_batch.py`: 12 passed (Candidate client batch integration, ranking, skipped candidates).
  - `tests/api/test_market_salary.py`: 11 passed (Salary benchmark API, currency parameters, degradation).
  - `tests/api/test_health.py`: 2 passed (`/health` and `/actuator/health` probes).

### 1.2 Frontend Vitest Suite (`frontend`)
- **Test Command:** `npm.cmd test -- --run`
- **Result:** **40 test files passed (40/40), 346 tests passed (346/346)** in 23.39s.
- **Coverage of Migrated Flows:**
  - `ProfileAnalysis.test.jsx`: Preserves UUID strings across `/ai/match` and `/ai/match-batch`.
  - `SalaryModal.test.jsx`: Verifies contract with `/ai/market-salary`.
  - `CandidateForm.test.jsx`: Verifies resume upload and pre-population contract.

---

## 2. Local Startup Results

The AI Service was started in development mode using the standard entry point:
```powershell
cd C:\test-67\talenthiring-java\services\ai-service
python -m app.main
```
- **Process Details:** Python 3.13.12, Uvicorn ASGI server binding to `0.0.0.0:8088`.
- **Startup Logs:**
  ```text
  INFO:     Started server process [13508]
  INFO:     Waiting for application startup.
  2026-10-23T15:27:41+0530 [INFO] [ai-service] [app.main] Starting Talent Hiring AI Service on 0.0.0.0:8088 (env: development)
  2026-10-23T15:27:41+0530 [INFO] [ai-service] [app.main] JWT RSA Public Key loaded and validated successfully.
  INFO:     Application startup complete.
  INFO:     Uvicorn running on http://0.0.0.0:8088 (Press CTRL+C to quit)
  ```
- **Configuration & Key Resolution:** Correctly loaded `keys/public_key.pem` (matching Auth Service signing key) and settings from environment variables.
- **Health Probes:**
  - `GET http://localhost:8088/health` -> HTTP 200 `{"status":"UP"}` with `X-Correlation-Id`.
  - `GET http://localhost:8088/actuator/health` -> HTTP 200 `{"status":"UP"}` with `X-Correlation-Id`.
- **Downstream Dependency at Boot:** Startup is completely decoupled; boots cleanly without requiring Java services or external network access.

---

## 3. Endpoint Inventory and Test Results

All 5 migrated endpoints were audited against the live running FastAPI service on port 8088:

| Endpoint | Method | Input Parameters | Expected Contract | Live Result |
|---|---|---|---|---|
| `/api/v1/ai/parse-resume` | `POST` | `{"resume": "<base64>"}` | Deterministic metadata: name, email, phone, it_skills, soft_skills, experience_years/months | **HTTP 200 OK** (Name, email, phone, skills extracted cleanly) |
| `/api/v1/ai/match` | `POST` | `{"resume": "<base64>", "job_id": "<uuid>"}` | Single match result: candidate summary, matched/missing skills, composite score (60% skill / 40% exp), client, role | **HTTP 200 OK** (Retrieved job from Job Service, matched skills 100%) |
| `/api/v1/ai/match-batch` | `POST` | `{"job_id": "<uuid>", "candidate_ids": [<int>]}` | Batch evaluation: job details, sorted results array, skipped candidates array with reasons | **HTTP 200 OK** (Screened candidates, scored candidate 8, skipped candidate 3) |
| `/api/v1/ai/questions` | `POST` | `{"resume": "<base64>", "recruiter_prompt": "<str>"}` | Questions payload: available flag, sections with subcategories, raw markdown / serialized Q&A | **HTTP 200 OK** (Verified graceful fallback when unconfigured) |
| `/api/v1/ai/market-salary` | `POST` | `{"role": "<str>", "skills": "<str>", ...}` | Market benchmark: available flag, currency, market_min, median, market_max, demand, insight | **HTTP 200 OK** (Verified graceful fallback when unconfigured) |

---

## 4. Authentication and Tenant-Isolation Results

Authentication verification was performed against the live Auth Service (`:8081`):

1. **Authentication Token Acquisition:**
   - Authenticated against `POST http://localhost:8081/api/v1/auth/login` with credentials `recruiter` / `Recruiter@123`.
   - Acquired authentic RS512 JWT access token from `auth_access` cookie (claims: `sub="2"`, `userType="RECRUITER"`, `tenantId="default"`, `permissions=[...]`).
2. **Supported Transport Modes:**
   - **Cookie Auth:** `Cookie: auth_access=<token>` -> **HTTP 200 OK**.
   - **Bearer Auth:** `Authorization: Bearer <token>` -> **HTTP 200 OK**.
3. **Rejection & Security Edge Cases:**
   - **Missing Token:** Request without token -> **HTTP 401 UNAUTHORIZED** (`"Not authenticated."`).
   - **Invalid/Tampered Signature:** Token payload modified -> **HTTP 401 UNAUTHORIZED** (`"Invalid authentication token."`).
   - **Refresh Token as Access Token:** Passing `auth_refresh` -> **HTTP 401 UNAUTHORIZED** (`"Invalid authentication token: Expected access token, got null/refresh"`).
   - **Tenant Isolation Mismatch:** Access token with `tenantId: "default"` requested with `X-Tenant-Id: "other-tenant"` -> **HTTP 403 PERMISSION_DENIED** (`"Cross-tenant access forbidden"`).

---

## 5. Java Downstream Integration Results

The following Java microservices were started locally and integrated with the live AI Service:

### 5.1 Auth Service (`http://localhost:8081`)
- Issued authentic RS512 tokens with tenant context.
- Successfully verified locally by the AI Service using `keys/public_key.pem`.

### 5.2 Job Service (`http://localhost:8082`)
- **Single Matching Integration:**
  - AI Service received `POST /api/v1/ai/match` for job UUID `4ab7df81-ba49-4e54-931a-50666cd03984`.
  - Forwarded caller's JWT bearer token and tenant ID `default` to Job Service `GET /api/v1/jobs/4ab7df81-ba49-4e54-931a-50666cd03984`.
  - Retrieved `title: "Frontend Developer"`, `client: "Google"`, `requiredSkills: ["React", "JS"]`.
  - Calculated overall match percentage: 100.0%.
  - Verified non-existent job UUID returned **HTTP 404 NOT_FOUND**.

### 5.3 Candidate Service (`http://localhost:8083`) & Document Service (`http://localhost:8085`)
- **Batch Matching Integration:**
  - AI Service received `POST /api/v1/ai/match-batch` for `candidate_ids: [8, 3]`.
  - Candidate 8: `CandidateClient` fetched candidate metadata, called `GET /api/v1/candidates/8/resume`, downloaded 129 bytes of resume content via Candidate Service and Document Service, and scored Candidate 8 at 100.0%.
  - Candidate 3: `resume_document_id` was `null` (`resumePresent: false`); Candidate Service returned `404 RESUME_NOT_FOUND`, and AI Service placed Candidate 3 in `skipped` array with reason `"No résumé on file"`.
  - **Downstream Failure Translation:** When Document Service was temporarily stopped, Candidate Service returned 503, and AI Service translated it into `502 SERVICE_UNAVAILABLE` with error message `"Candidate Service returned error status 503 for resume"`.

---

## 6. Frontend Compatibility Results

1. **Routing Architecture:**
   - Frontend API client (`frontend/src/lib/api.js`) uses relative base `VITE_API_BASE || "/api/v1"`.
   - Calls for AI endpoints:
     - `api.post("/ai/parse-resume", ...)` -> `/api/v1/ai/parse-resume`
     - `api.post("/ai/match", ...)` -> `/api/v1/ai/match`
     - `api.post("/ai/match-batch", ...)` -> `/api/v1/ai/match-batch`
     - `api.post("/ai/questions", ...)` -> `/api/v1/ai/questions`
     - `api.post("/ai/market-salary", ...)` -> `/api/v1/ai/market-salary`
   - In development Vite dev proxy routes `/api` to Gateway target port (`:8080`), or directly to AI Service (`:8088`) when configured via `VITE_GATEWAY_TARGET`.
2. **Contract Compatibility:**
   - `ProfileAnalysis.jsx`: Seamlessly handles UUID job IDs, skill arrays, and percentage metrics.
   - `SalaryModal.jsx`: Consumes `available`, `message`, `demand`, `market_min`, `median`, `market_max`, and `insight` exactly as returned by `/api/v1/ai/market-salary`.
   - `CandidateForm.jsx`: Consumes parsed contact info, skills, and experience months/years.

---

## 7. Bugs Found and Changes Made

1. **No Code Defects Found in AI Service:**
   - All 5 migrated endpoints, DTOs, and controllers conform strictly to established legacy behavior and Java service inter-op standards.
2. **Documentation Alignment:**
   - Updated `services/ai-service/README.md` to add the Verification Status & Readiness Matrix, explicitly classifying each endpoint across Unit-tested, Mocked API-tested, and Live Local Service verification levels.
   - Clarified that Gemini calls fallback gracefully in environments where `GEMINI_API_KEY` is omitted.

---

## 8. Remaining Blockers

- **Zero Functional Blockers:** No blocking issues prevent local development or integration testing.
- **External API Keys (Optional):** Live calls to Google Gemini external APIs require setting `GEMINI_API_KEY` in `services/ai-service/.env`. Both the prompt-expansion and fallback behaviors have been verified.

---

## 9. Reproduction Steps

### 1. Launch Dependencies
```powershell
# 1. PostgreSQL (Port 5432)
# Ensure PostgreSQL 16+ is running with databases auth_db, job_db, candidate_db, document_db.

# 2. Auth Service (Port 8081)
cd C:\test-67\talenthiring-java\services\auth-service
.\mvnw.cmd spring-boot:run

# 3. Job Service (Port 8082)
cd C:\test-67\talenthiring-java\services\job-service
.\mvnw.cmd spring-boot:run

# 4. Candidate Service (Port 8083)
cd C:\test-67\talenthiring-java\services\candidate-service
.\mvnw.cmd spring-boot:run

# 5. Document Service (Port 8085)
cd C:\test-67\talenthiring-java\services\document-service
.\mvnw.cmd spring-boot:run
```

### 2. Launch AI Service
```powershell
cd C:\test-67\talenthiring-java\services\ai-service
python -m app.main
```

### 3. Run Automated Tests
```powershell
# AI Service test suite
cd C:\test-67\talenthiring-java\services\ai-service
python -m pytest -v

# Frontend test suite
cd C:\test-67\talenthiring-java\frontend
npm.cmd test -- --run
```

---

## 10. Verification Checklist

| Item | Status | Verification Method |
|---|:---:|---|
| Pytest suite (188 tests) passes | **Verified** | Pytest CLI run |
| Frontend test suite (346 tests) passes | **Verified** | Vitest CLI run |
| FastAPI starts on port 8088 | **Verified** | Background daemon task execution |
| Health probes `/health` & `/actuator/health` return UP | **Verified** | Live HTTP GET via curl |
| Settings and RSA public key loaded | **Verified** | Startup logs and token verification |
| Authentic RS512 JWT validated via cookie | **Verified** | Live HTTP request to `/api/v1/auth-test/me` |
| Authentic RS512 JWT validated via Bearer header | **Verified** | Live HTTP request to `/api/v1/auth-test/me` |
| Missing token rejected with 401 | **Verified** | Live HTTP request |
| Tampered token rejected with 401 | **Verified** | Live HTTP request |
| Refresh token rejected with 401 | **Verified** | Live HTTP request |
| Tenant mismatch rejected with 403 | **Verified** | Live HTTP request with `X-Tenant-Id: other` |
| `POST /api/v1/ai/parse-resume` verified | **Verified** | Live HTTP request with sample resume |
| `POST /api/v1/ai/match` verified | **Verified** | Live HTTP request integrated with Job Service (:8082) |
| `POST /api/v1/ai/match-batch` verified | **Verified** | Live HTTP request integrated with Job Service & Candidate Service |
| `POST /api/v1/ai/questions` verified | **Verified** | Live HTTP request with graceful fallback |
| `POST /api/v1/ai/market-salary` verified | **Verified** | Live HTTP request with graceful fallback |
| Correlation ID propagation verified | **Verified** | `X-Correlation-Id` verified on all responses |
| Live Google Gemini external calls | **Optional / Mocked** | Mocked in automated tests; graceful fallback verified on live service |
