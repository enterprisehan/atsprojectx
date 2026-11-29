# AI Service

FastAPI-based AI microservice for the Talent Hiring platform.

## Overview

`ai-service` is a Python FastAPI microservice responsible for AI-assisted talent matching and analysis:

- Resume parsing and structured metadata extraction
- AI-driven candidate-to-job matching and scoring
- Batch matching across talent pools
- Tailored interview question generation
- Market salary insights and benchmarking

### Current Status: All Phase 3 AI Endpoints Migrated (Phases 3.1 – 3.5 Completed)

In accordance with Phase 3 of the AI Migration Plan, all five AI endpoints are fully migrated and live on port `8088`:
- **Phase 2 & 2.2 — Service Foundation & Security:**
  - Local RSA JWT authentication validates tokens issued by `auth-service` (supporting `RS256`, `RS384`, and `RS512`) using its RSA public key.
  - Endpoints implement the platform-wide error envelope (`ApiErrorResponse`), correlation ID tracking (`X-Correlation-Id`), and dual health endpoints (`/actuator/health` and `/health`).
- **Phase 3.1 — Deterministic Resume Parsing:** `POST /api/v1/ai/parse-resume`
  - Reuses the deterministic extractor (`PyMuPDF`, `PyPDF2`, `docx2txt`) preserving 100% logic and test parity with legacy ATS.
- **Phase 3.2 — Single Resume-to-Job Matching:** `POST /api/v1/ai/match`
  - Connects to Java `job-service` (:8082) via `JobClient` using caller's JWT and tenant context.
  - Matches required skills with exact, alias, and implied mappings.
  - Optional Gemini sub-skill expansion (`google-generativeai`) promotes missing skills with graceful degradation on failure or absence of `GEMINI_API_KEY`.
  - Experience comparison preserves professional vs. internship separation and composite 60/40 scoring (`skill_pct * 0.6 + exp_pct * 0.4`).
- **Phase 3.3 — Batch Candidate Matching:** `POST /api/v1/ai/match-batch`
  - Scores and ranks up to 25 candidate records already in the ATS database against a job requisition.
  - Integrates with `CandidateClient` (`candidate-service` :8083) and handles skipped candidates without resumes gracefully.
  - Evaluates candidates sequentially in threadpool to warm and reuse the Gemini sub-skill cache.
- **Phase 3.4 — AI Interview Question Generation:** `POST /api/v1/ai/questions`
  - Generates tailored technical interview questions with model answers from resumes and recruiter prompts using Gemini.
  - Structures markdown into sections and subcategories while preserving raw serialized JSON for frontend Q&A rendering.
- **Phase 3.5 — Market Salary Benchmarks:** `POST /api/v1/ai/market-salary`
  - Generates market annual CTC benchmarks (minimum, median, maximum) and skill demand trends for candidate roles, locations, and currencies.
  - Degrades gracefully when Gemini is unconfigured or unavailable.

### Verification Status & Readiness Matrix

| Endpoint | Implemented | Unit-Tested | Mocked API-Tested | Verified Against Live Local Service | Verified Against External Service |
|---|:---:|:---:|:---:|:---:|:---:|
| `GET /health` & `/actuator/health` | Yes | Yes | Yes | Yes (Port 8088 verified UP) | N/A |
| `POST /api/v1/ai/parse-resume` | Yes | Yes | Yes | Yes (Port 8088 verified with real JWT & files) | N/A (Deterministic) |
| `POST /api/v1/ai/match` | Yes | Yes | Yes | Yes (Verified with live `job-service` :8082) | Fallback verified / Live optional |
| `POST /api/v1/ai/match-batch` | Yes | Yes | Yes | Yes (Verified with live `job-service` :8082 & `candidate-service` :8083) | Fallback verified / Live optional |
| `POST /api/v1/ai/questions` | Yes | Yes | Yes | Yes (Port 8088 verified with real JWT & fallback) | Graceful fallback verified / Live optional |
| `POST /api/v1/ai/market-salary` | Yes | Yes | Yes | Yes (Port 8088 verified with real JWT & fallback) | Graceful fallback verified / Live optional |

## Tech Stack

| Concern            | Technology                                   |
|---------------------|-----------------------------------------------|
| Language / Runtime  | Python 3.12+ (tested on Python 3.13)          |
| Framework           | FastAPI 0.115+ / Starlette                   |
| ASGI Server         | Uvicorn                                       |
| Configuration       | Pydantic Settings & Pydantic v2               |
| JWT Validation      | PyJWT with `cryptography` (RS256, RS384, RS512)|
| Resume Extraction   | PyMuPDF (fitz), PyPDF2, docx2txt              |
| AI Enhancement      | Google Gemini (`google-generativeai`)         |
| HTTP Client         | HTTPX (async downstream service calls)        |
| Testing             | Pytest, AnyIO                                 |

## Project Structure

```
services/ai-service/
├── app/
│   ├── api/
│   │   ├── controllers/
│   │   │   ├── health_controller.py       # /actuator/health & /health endpoints
│   │   │   ├── resume_controller.py       # POST /api/v1/ai/parse-resume
│   │   │   ├── match_controller.py        # POST /api/v1/ai/match & /match-batch
│   │   │   ├── questions_controller.py    # POST /api/v1/ai/questions
│   │   │   ├── market_salary_controller.py# POST /api/v1/ai/market-salary
│   │   │   └── auth_test_controller.py    # Test routes (disabled in production)
│   │   └── dependencies/
│   │       ├── auth.py                    # RSA JWT auth & RBAC permission guards
│   │       └── services.py                # Dependency injection for clients & services
│   ├── client/
│   │   ├── candidate_client.py            # HTTP client for Java Candidate Service (:8083)
│   │   ├── gemini_client.py               # Google Gemini client with sub-skill expansion
│   │   └── job_client.py                  # HTTP client for Java Job Service (:8082)
│   ├── config/
│   │   └── settings.py                    # Environment configuration & key loading
│   ├── core/
│   │   └── logging.py                     # Sanitized structured logging filter
│   ├── dto/
│   │   ├── request/
│   │   │   ├── market_salary_request.py   # MarketSalaryRequest schema
│   │   │   ├── match_batch_request.py     # MatchBatchRequest schema (1-25 candidate IDs)
│   │   │   ├── match_request.py           # MatchRequest schema
│   │   │   ├── parse_resume_request.py    # ParseResumeRequest schema
│   │   │   └── questions_request.py       # QuestionsRequest schema
│   │   └── response/
│   │       ├── api_response.py            # Standard success response envelope
│   │       ├── batch_match_response.py    # BatchMatchResult & candidate ranking schemas
│   │       ├── error_response.py          # ApiErrorResponse matching Java services
│   │       ├── market_salary_response.py  # MarketSalaryResult schema
│   │       ├── match_response.py          # MatchResult & CandidateMatchSummary schema
│   │       ├── parse_resume_response.py   # ParseResumeResult schema
│   │       └── questions_response.py      # QuestionsResult & QuestionSection schemas
│   ├── exception/
│   │   ├── exceptions.py                  # Domain exception hierarchy
│   │   └── handlers.py                    # Centralized FastAPI exception handlers
│   ├── model/
│   │   ├── auth_user.py                   # AuthenticatedUser domain entity
│   │   ├── candidate_dto.py               # CandidateDto normalized representation
│   │   └── job_dto.py                     # JobDto normalized representation
│   ├── service/
│   │   ├── market_salary_service.py       # Market salary & skill demand estimation service
│   │   ├── matching_service.py            # Composite scoring & skill match engine
│   │   ├── question_service.py            # Technical interview question generator
│   │   └── resume_parser.py               # Deterministic parsing engine ported from legacy
│   └── main.py                            # Application factory & lifespan
├── keys/
│   └── public_key.pem                     # Bundled local development RSA public key
├── tests/
│   ├── conftest.py                        # Test fixtures & ephemeral RSA keypair
│   ├── api/
│   │   ├── test_health.py                 # Health and correlation ID tests
│   │   ├── test_market_salary.py          # Integration tests for /api/v1/ai/market-salary
│   │   ├── test_match.py                  # Integration tests for /api/v1/ai/match
│   │   ├── test_match_batch.py            # Integration tests for /api/v1/ai/match-batch
│   │   ├── test_parse_resume.py           # Integration tests for /api/v1/ai/parse-resume
│   │   └── test_questions.py              # Integration tests for /api/v1/ai/questions
│   └── unit/
│       ├── test_auth.py                   # RSA verification, rejection & RBAC tests
│       ├── test_market_salary_service.py  # MarketSalaryService & parity tests
│       ├── test_matching_service.py       # MatchingService, GeminiClient & parity tests
│       ├── test_question_service.py       # QuestionService, markdown parser & parity tests
│       └── test_resume_parser.py          # Ported legacy parser unit tests (56 tests)
├── .env.example                           # Example environment configuration
├── pytest.ini                             # Pytest runner settings
├── requirements.txt                       # Runtime dependencies (image)
├── requirements-dev.txt                   # + test dependencies (pytest)
└── run.bat                                # Windows local development launcher
```

## Configuration

Settings are loaded from environment variables or a `.env` file in the service root.

| Variable | Description | Default |
|---|---|---|
| `SERVER_HOST` | Host interface to bind to | `0.0.0.0` |
| `SERVER_PORT` | Local service port | `8088` |
| `APP_ENV` | Environment name. Only `development`, `dev`, `local` or `test` enable `/docs`, `/redoc`, `/openapi.json` and `/api/v1/auth-test`; anything else, or unset, is treated as production | `production` |
| `DEBUG` | Auto-reload when started with `python -m app.main`; does not enable the development endpoints | `false` |
| `AUTH_JWT_PUBLIC_KEY` | Path to public key PEM file or inline PEM string | `keys/public_key.pem` |
| `CANDIDATE_SERVICE_URL` | Candidate Service base URL (for future Phase 3/4) | `http://localhost:8083` |
| `JOB_SERVICE_URL` | Job Service base URL (for future Phase 3/4) | `http://localhost:8082` |
| `DOCUMENT_SERVICE_URL` | Document Service base URL (for future Phase 3/4) | `http://localhost:8085` |
| `GATEWAY_URL` | API Gateway base URL | `http://localhost:8080` |

### Public Key Configuration

The service validates RSA JWTs locally using the Auth Service's public key. The private key is never held, copied, or referenced.

1. **Local Development (Default):** The service resolves `keys/public_key.pem` bundled in `services/ai-service/keys/`, which matches the dev key used across the Java microservices.
2. **Environment Variable:** Set `AUTH_JWT_PUBLIC_KEY` to an absolute file path or to an inline PEM string:
   ```bash
   AUTH_JWT_PUBLIC_KEY="-----BEGIN PUBLIC KEY-----\n...\n-----END PUBLIC KEY-----"
   ```

### Gemini API Key Configuration (Optional)

The Google Gemini API key enables optional AI features (sub-skill expansion, interview question generation, and market salary benchmarking). When unset or empty, the service operates normally and degrades gracefully to deterministic rule-based algorithms with no outbound API calls.

To supply the key securely in a Windows PowerShell session without recording credentials in shell history:

```powershell
# Recommended: Masked prompt input (avoids saving plaintext tokens to PSReadLine history)
$env:GEMINI_API_KEY = Read-Host -Prompt "Enter Google Gemini API Key" -MaskInput

# To explicitly disable or clear the key:
$env:GEMINI_API_KEY = ""
# Or:
Remove-Item env:GEMINI_API_KEY
```

> [!WARNING]
> Direct string assignment in an interactive shell (e.g. `$env:GEMINI_API_KEY = "AIza..."`) exposes the key in PowerShell's `PSReadLine` command history (`(Get-PSReadLineOption).HistorySavePath`). Always use `-MaskInput` when entering credentials interactively.

## Authentication & Security

- **Algorithm:** RSA asymmetric signatures (`RS256`, `RS384`, `RS512`). JJWT's default for 4096-bit keys (`RS512`) is fully supported. Symmetric algorithms (`HS256`, etc.) and `none` are strictly rejected.
- **Token Extraction:** Checks `auth_access` HTTP-only cookie first; falls back to `Authorization: Bearer <token>` header.
- **Claim Validations:**
  - `exp`: Expiration time is enforced.
  - `type`: Must equal `"access"` (refresh tokens are explicitly rejected).
  - `sub`: Must be present and convertible to integer user ID.
  - `username`, `userType`, `tenantId`: Required identity claims.
- **Tenant Isolation:** If `X-Tenant-Id` header is supplied by the caller, it must match the token's `tenantId`. Mismatches return HTTP 403 `PERMISSION_DENIED`.
- **Sensitive Data Redaction:** Structured log filter redacts Bearer tokens, JWT tokens, and private/public key blocks from log output.

## API Endpoints

### 1. Resume Parsing (Phase 3.1)

- **Endpoint:** `POST /api/v1/ai/parse-resume`
- **Auth Required:** Yes (Valid RS256/RS384/RS512 JWT via `auth_access` cookie or `Authorization: Bearer <token>`)
- **Allowed Roles:** Authenticated users (`ADMIN`, `RECRUITER`, `CANDIDATE`, etc.)
- **Request Body:**
  ```json
  {
    "resume": "<base64 encoded string with or without data:application/pdf;base64, prefix>"
  }
  ```
- **Success Response (`200 OK`):**
  ```json
  {
    "status": "success",
    "message": "Resume parsed successfully",
    "data": {
      "name": "Jane Doe",
      "email": "jane@example.com",
      "phone": "+1 555-123-4567",
      "skills": ["Python", "FastAPI", "React", "PostgreSQL"],
      "experience": 4.5,
      "internship_experience": 0.5,
      "text": "...extracted resume text..."
    }
  }
  ```
- **Error Response (`422 Unprocessable Entity`):**
  When resume cannot be extracted (scanned PDF without text, legacy `.doc`, empty/corrupted binary):
  ```json
  {
    "status": "error",
    "errorCode": "VALIDATION_FAILED",
    "message": "This PDF appears to be scanned or contains only images. Please copy-paste the text or upload a text-based PDF/DOCX.",
    "timestamp": "2026-10-23T06:50:00Z"
  }
  ```

### 2. Single Resume-to-Job Matching (Phase 3.2)

- **Endpoint:** `POST /api/v1/ai/match`
- **Auth Required:** Yes (Valid RS256/RS384/RS512 JWT via `auth_access` cookie or `Authorization: Bearer <token>`)
- **Allowed Roles:** Authenticated staff (`ADMIN`, `RECRUITER`, `MANAGEMENT`, etc.)
- **Request Body:**
  ```json
  {
    "resume": "<base64 encoded string with or without data:application/pdf;base64, prefix>",
    "job_id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
    "candidate_experience": "4.5"
  }
  ```
- **Success Response (`200 OK`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "candidate": {
        "name": "Jane Doe",
        "email": "jane@example.com",
        "phone": "+15551234567",
        "experience_years": 4.5,
        "internship_years": 0.5
      },
      "matched_skills": ["Python", "FastAPI"],
      "implied_skills": ["REST APIs"],
      "missing_skills": ["Docker"],
      "required_skills": ["Python", "FastAPI", "REST APIs", "Docker"],
      "skill_match_percentage": 62.5,
      "experience_match_percentage": 100.0,
      "overall_match_percentage": 77.5,
      "ai_used": false,
      "client": "Acme Corp",
      "role": "Senior Backend Engineer"
    }
  }
  ```
- **Error Responses:**
  - `404 Not Found`: When `job_id` does not exist in Job Service (`{"status": 404, "error": "NOT_FOUND", "message": "Job requisition '...' not found"}`)
  - `422 Unprocessable Entity`: When resume is empty, unparseable, or exceeds 15 MB.
  - `503 Service Unavailable`: When Job Service downstream cannot be reached.

### 3. Batch Resume-to-Job Matching (Phase 3.3)

- **Endpoint:** `POST /api/v1/ai/match-batch`
- **Auth Required:** Yes (Valid RS256/RS384/RS512 JWT via `auth_access` cookie or `Authorization: Bearer <token>`)
- **Allowed Roles:** Authenticated staff (`ADMIN`, `RECRUITER`, `MANAGEMENT`, etc.)
- **Request Body:**
  ```json
  {
    "job_id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
    "candidate_ids": [101, 102, 103, 104]
  }
  ```
  *(Batch size boundary: 1 to 25 candidate IDs. Duplicate IDs are de-duplicated preserving original order).*
- **Success Response (`200 OK`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "job": {
        "id": "3fa85f64-5717-4562-b3fc-2c963f66afa6",
        "title": "Senior Backend Engineer",
        "client": "Acme Corp",
        "location": "Bengaluru",
        "skills": ["Python", "FastAPI", "Docker", "PostgreSQL"],
        "experience_min": "3",
        "experience_max": "6"
      },
      "results": [
        {
          "candidate_id": 101,
          "name": "Alice Johnson",
          "email": "alice@example.com",
          "status": "ACTIVE",
          "recruiter": "recruiter1",
          "stored_experience": "4.0",
          "matched_skills": ["Python", "FastAPI", "Docker", "PostgreSQL"],
          "implied_skills": [],
          "missing_skills": [],
          "required_skills": ["Python", "FastAPI", "Docker", "PostgreSQL"],
          "skill_match_percentage": 100.0,
          "experience_match_percentage": 100.0,
          "overall_match_percentage": 100.0,
          "ai_used": false,
          "candidate": {
            "name": "Alice Johnson",
            "email": "alice@example.com",
            "phone": "+1 555-123-4567",
            "experience_years": 4.0,
            "internship_years": 0.0
          }
        }
      ],
      "skipped": [
        {
          "candidate_id": 103,
          "name": "Charlie Brown",
          "reason": "No résumé on file"
        },
        {
          "candidate_id": 104,
          "name": "David Clark",
          "reason": "No text found in resume"
        }
      ],
      "ai_used": false
    }
  }
  ```
- **Ordering & Partial-Failure Semantics:**
  - `results` are ranked in strictly descending order of `overall_match_percentage`.
  - Candidates without a resume on file or whose resumes cannot yield text are reported in `skipped` with clear diagnostic reasons (`"No résumé on file"`, `"No text found in resume"`).
  - Candidates are processed sequentially via threadpool to warm and leverage the Gemini sub-skill cache.
- **Error Responses:**
  - `404 Not Found`: When `job_id` or any specified `candidate_id` does not exist in downstream services.
  - `422 Unprocessable Entity`: When `candidate_ids` list is empty, exceeds 25, or `job_id` is empty.
  - `503 Service Unavailable`: When Job Service or Candidate Service downstream cannot be reached.

### 4. AI Interview Question Generation (Phase 3.4)

- **Endpoint:** `POST /api/v1/ai/questions`
- **Auth Required:** Yes (Valid RS256/RS384/RS512 JWT via `auth_access` cookie or `Authorization: Bearer <token>`)
- **Allowed Roles:** Authenticated users (`ADMIN`, `RECRUITER`, `MANAGEMENT`, `CANDIDATE`, etc.)
- **Request Body:**
  ```json
  {
    "resume": "<base64 encoded string with or without data:application/pdf;base64, prefix>",
    "recruiter_prompt": "Optional instruction guiding the question generation"
  }
  ```
  *(If `recruiter_prompt` is omitted, defaults to: `"Generate technical interview questions grouped by topic for this candidate."`)*
- **Success Response (`200 OK`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "available": true,
      "sections": [
        {
          "heading": "Python Architecture",
          "questions": {
            "FastAPI": [
              "How does ASGI differ from WSGI?",
              "What are the benefits of Pydantic v2?"
            ],
            "Databases": [
              "Explain connection pooling in SQLAlchemy."
            ]
          }
        }
      ],
      "raw": "..."
    }
  }
  ```
- **Degradation & Graceful Fallback (`200 OK` with diagnostic message):**
  - **No text found in resume:**
    `{"status": "success", "message": "No text found in resume", "data": {"available": bool, "sections": [], "message": "No text found in resume"}}`
  - **AI is not configured (`GEMINI_API_KEY` empty):**
    `{"status": "success", "message": "AI is not configured (set GEMINI_API_KEY).", "data": {"available": false, "sections": [], "message": "AI is not configured (set GEMINI_API_KEY)."}}`
  - **Empty response or timeout from AI:**
    `{"status": "success", "message": "Empty response from AI.", "data": {"available": true, "sections": [], "message": "Empty response from AI."}}`
- **Error Responses:**
  - `422 Unprocessable Entity`: When `resume` field is missing, not valid base64, or decoded content exceeds 15 MB.

### 5. Market Salary Benchmark (Phase 3.5)

- **Endpoint:** `POST /api/v1/ai/market-salary`
- **Auth Required:** Yes (Valid RS256/RS384/RS512 JWT via `auth_access` cookie or `Authorization: Bearer <token>`)
- **Allowed Roles:** Authenticated users (`ADMIN`, `RECRUITER`, `MANAGEMENT`, `CANDIDATE`, etc.)
- **Request Body:**
  ```json
  {
    "role": "Senior Software Engineer",
    "skills": "Python, FastAPI, PostgreSQL",
    "experience": "5",
    "location": "Bengaluru",
    "current_ctc": "15 LPA",
    "currency": "INR"
  }
  ```
  *(Defaults: `location` defaults to "India", `currency` defaults to "INR", `skills`/`experience`/`current_ctc` are optional).*
- **Success Response (`200 OK`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "available": true,
      "currency": "INR",
      "market_min": 1800000,
      "median": 2200000,
      "market_max": 2600000,
      "demand": "High",
      "insight": "Substantial demand for Senior Python and FastAPI developers in Bengaluru."
    }
  }
  ```
- **Degradation & Graceful Fallback (`200 OK` with diagnostic message):**
  - **AI is not configured (`GEMINI_API_KEY` empty):**
    `{"status": "success", "message": "AI is not configured (set GEMINI_API_KEY).", "data": {"available": false, "message": "AI is not configured (set GEMINI_API_KEY)."}}`
  - **Empty response or timeout from AI:**
    `{"status": "success", "message": "Empty response from AI.", "data": {"available": true, "message": "Empty response from AI."}}`
  - **Could not parse JSON estimate:**
    `{"status": "success", "message": "Could not parse the market estimate.", "data": {"available": true, "message": "Could not parse the market estimate."}}`
- **Error Responses:**
  - `422 Unprocessable Entity`: When `role` is missing or empty.

### 6. Probes & Health (Phase 2)

- `GET http://localhost:8088/actuator/health` — Spring Boot Actuator standard (returns `{"status": "UP"}`)
- `GET http://localhost:8088/health` — Standard probe endpoint (returns `{"status": "UP"}`)

## Local Development & Testing

### 1. Prerequisites

- Python 3.12 or 3.13 installed and accessible on `PATH`.

### 2. Setup Virtual Environment & Dependencies

From `services/ai-service`:
```bash
# Optional: create a virtual environment
python -m venv venv
venv\Scripts\activate   # Windows

# Install dependencies
pip install -r requirements-dev.txt
```

### 3. Run the Service Locally

```bash
# Run directly with Python module
python -m app.main

# Or run with uvicorn CLI
uvicorn app.main:app --host 0.0.0.0 --port 8088 --reload

# Or use the convenience script on Windows
run.bat
```

The service will start on `http://localhost:8088`.

### 4. Run Automated Tests

```bash
# Run all tests
python -m pytest -v

# Run market salary API and service tests
python -m pytest tests/api/test_market_salary.py tests/unit/test_market_salary_service.py -v

# Run questions API and question service tests
python -m pytest tests/api/test_questions.py tests/unit/test_question_service.py -v

# Run batch match API integration tests
python -m pytest tests/api/test_match_batch.py -v

# Run single match API and matching service tests
python -m pytest tests/api/test_match.py tests/unit/test_matching_service.py -v

# Run deterministic resume parser unit tests
python -m pytest tests/unit/test_resume_parser.py -v

# Run parse-resume endpoint API integration tests
python -m pytest tests/api/test_parse_resume.py -v

# Run authentication and RBAC tests
python -m pytest tests/unit/test_auth.py -v

# Run health and probe tests
python -m pytest tests/api/test_health.py -v
```

## Docker Integration

`ai-service` includes a multi-stage `Dockerfile` running as non-root user `app` (UID `10001` matching Java services) with curl healthchecks.

### Build and Run with Docker Compose

From the repository root:
```bash
# Build the AI service image
docker compose build ai-service

# Run as part of the Compose stack
docker compose up -d

# Verify container status and health
docker compose ps ai-service
```

### Environment Variables

| Variable | Description | Local Default | Docker Compose Default |
|---|---|---|---|
| `SERVER_HOST` | Bind address inside container | `0.0.0.0` | `0.0.0.0` |
| `SERVER_PORT` | Port for the FastAPI server | `8088` | `8088` |
| `AUTH_JWT_PUBLIC_KEY` | Public key PEM or file path | `keys/public_key.pem` | `/run/secrets/talent-hiring/auth_jwt_public_key.pem` |
| `JOB_SERVICE_URL` | Base URL for Java Job Service | `http://localhost:8082` | `http://job-service:8082` |
| `CANDIDATE_SERVICE_URL` | Base URL for Java Candidate Service | `http://localhost:8083` | `http://candidate-service:8083` |
| `DOCUMENT_SERVICE_URL` | Base URL for Java Document Service | `http://localhost:8085` | `http://document-service:8085` |
| `GEMINI_API_KEY` | Google Gemini API key (optional) | `""` (fails gracefully) | `${GEMINI_API_KEY:-}` |
| `GEMINI_MODEL` | Gemini model name | `gemini-flash-lite-latest` | `gemini-flash-lite-latest` |

## API Gateway & Frontend Routing

### Request Flow

```
Browser -> Vite Dev Server (:5173)
        -> Vite Proxy (/api)
        -> API Gateway (:8080)
        -> AI Service (:8088 or http://ai-service:8088)
```

### Routing Configuration

- **API Gateway (`services/api-gateway`):**
  - Route predicate: `/api/v1/ai/**`
  - Fixed upstream: `gateway.services.ai: ${AI_SERVICE_URL:http://localhost:8088}`
  - CSRF protection: `CsrfProtection.doubleSubmit` enforces CSRF validation on mutating calls carrying `auth_access` cookie.
- **Frontend Vite Proxy (`frontend/vite.config.js`):**
  - Proxies `/api` to `GATEWAY_TARGET` (default: `http://localhost:8080`).
- **Endpoint URLs:**
  - Browser/Frontend: `http://localhost:5173/api/v1/ai/{endpoint}`
  - API Gateway: `http://localhost:8080/api/v1/ai/{endpoint}`
  - Direct Service: `http://localhost:8088/api/v1/ai/{endpoint}`

