# AI Service Migration: Audit, Architecture, and Implementation Plan

**Project:** Talent Hiring Platform  
**Target:** Standalone Python + FastAPI AI Service integrated with Java Spring Boot Microservices  
**Document Status:** Complete Audit & Architectural Blueprint (No code modified)  
**Date:** October 23, 2026  

---

## 1. Executive Summary & Repository Audit Findings

### 1.1 Context & Objectives
The Talent Hiring Platform is undergoing migration from a legacy Python monolithic backend (`FastAPI`) to Java 21 / Spring Boot microservices. Core recruiting workflows (Authentication & RBAC, Job Requisitions, Candidate Profiles, Pipeline Tracking, Centralized Document Management, Interviews, Offers, Notifications) now run on separate Spring Boot services with dedicated PostgreSQL databases, managed via an API Gateway and a React (Vite) frontend.

The AI intelligence and resume parsing capabilities currently reside in the legacy Python backend (`C:\tooools\ATS-main\backend`). The objective of this engagement is to establish a dedicated, standalone **AI Service** using **Python + FastAPI**, designed to integrate natively into the existing Java microservices ecosystem while matching its architectural standards, folder organization, security posture, and API contracts.

### 1.2 Inspection Methodology & Source References
Direct file inspection and command execution was performed across both codebases:
1. **Legacy Python Repository** (`C:\tooools\ATS-main\backend`):
   - `backend/app/api/v1/ai.py` (138 lines): AI router declaring all 5 AI endpoints.
   - `backend/app/schemas/ai.py` (62 lines): Pydantic request and response schemas.
   - `backend/app/services/ai_service.py` (253 lines): Google Gemini integration (`gemini-flash-lite-latest`), sub-skill expansion cache, question structuring, and market salary analysis.
   - `backend/app/utils/resume_parser.py` (861 lines): Deterministic parsing engine, ~140 IT skills, ~75 soft skills, alias mappings, implied skills, regex date ranges, internship vs professional tenure separation.
   - `backend/tests/test_resume_parser.py` (304 lines, 56 unit test functions): Full test suite for the deterministic resume parser.
   - `backend/app/config/settings.py` (132 lines): Pydantic `BaseSettings` declaring Gemini API key/model, security tokens, and database configuration.
   - `backend/app/api/deps.py`: Dependency injection for session, repositories, and current user security.
   - `backend/requirements.txt`: Python runtime dependencies.

2. **Java Microservices Repository** (`C:\test-67\talenthiring-java`):
   - `services/api-gateway`: Spring Cloud Gateway Server MVC (:8080), CSRF protection, route mappings in `ServiceRoutesConfiguration.java`, and fallback handler `GatewayFallbackRoutes.java`.
   - `services/auth-service` (:8081): RS256 JWT issuance, public key distribution, RBAC permission model.
   - `services/job-service` (:8082): Requisitions, UUID job identifiers, `JobController.java`, `JobResponse.java`.
   - `services/candidate-service` (:8083): Candidate profiles, Integer candidate identifiers, resume retrieval facade via `DocumentServiceClient`, `CandidateController.java`.
   - `services/document-service` (:8085): Central document storage, UUID document IDs, `DocumentController.java`.
   - `services/discovery-server` (:8761): Eureka service registry.
   - `frontend` (:5173 / :8080): React + Vite frontend, `ProfileAnalysis.jsx`, `CandidateForm.jsx`, `SalaryModal.jsx`, `api.js`.

---

## 2. Exact AI Endpoint Inventory

The legacy Python backend exposes exactly **5 AI endpoints** under the `/api/v1/ai` prefix in `backend/app/api/v1/ai.py`:

```
========================================================================================================================
#  HTTP Method  Route Path               Request DTO           Response Envelope                Auth Dependency
========================================================================================================================
1  POST         /api/v1/ai/parse-resume  ParseResumeRequest    ApiResponse[ParseResumeResult]   get_current_user (JWT)
2  POST         /api/v1/ai/match         MatchRequest          ApiResponse[dict]                get_current_user (JWT)
3  POST         /api/v1/ai/match-batch   MatchBatchRequest     ApiResponse[dict]                get_current_user (JWT)
4  POST         /api/v1/ai/questions     QuestionsRequest      ApiResponse[dict]                get_current_user (JWT)
5  POST         /api/v1/ai/market-salary MarketSalaryRequest   ApiResponse[dict]                get_current_user (JWT)
========================================================================================================================
```

### Detailed Endpoint Specifications

#### 1. Resume Parsing: `POST /api/v1/ai/parse-resume`
- **Purpose:** Extracts candidate profile information (contact info, skills, experience, internships) from uploaded resume files.
- **Request Payload (`ParseResumeRequest`):**
  ```json
  {
    "resume": "<base64_encoded_file_bytes>"
  }
  ```
- **Validation Rules:**
  - Base64 payload must decode to valid binary bytes.
  - File header magic bytes sniffed: `%PDF` (PDF), `PK\x03\x04` (DOCX), or plain text.
  - Rejection of scanned PDFs (zero text): Returns HTTP 422 with message `"This PDF has no selectable text - it looks like a scan or an image. Upload a text-based PDF or a DOCX."`
  - Rejection of legacy `.doc` (OLE2 `\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1`): Returns HTTP 422 with message `"Old-format .doc files are not supported. Save it as .docx or PDF and upload again."`
- **Response Shape (`ApiResponse[ParseResumeResult]`):**
  ```json
  {
    "status": "success",
    "message": "Resume parsed successfully",
    "data": {
      "name": "Priya Menon",
      "email": "priya.menon@example.com",
      "phone": "+919876543210",
      "it_skills": "Salesforce, Apex, Lightning Web Components",
      "soft_skills": "Communication Skills, Technical Recruitment",
      "experience_months": 72,
      "experience_years": 6.0,
      "internship_months": 6,
      "internship_years": 0.5
    }
  }
  ```

#### 2. Single Resume / Job Matching: `POST /api/v1/ai/match`
- **Purpose:** Evaluates a single candidate resume against a specific requisition, returning skill match breakdown, experience comparison, and composite match score.
- **Request Payload (`MatchRequest`):**
  ```json
  {
    "resume": "<base64_encoded_file_bytes>",
    "job_id": "<uuid_or_int>",
    "candidate_experience": "5.5" 
  }
  ```
  *(Note: In legacy Python, `job_id` was typed `int`. In the Java Job Service and React Frontend, `job_id` is a UUID string. See Section 6 and 10).*
- **Response Shape (`ApiResponse[dict]`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "candidate": {
        "name": "Priya Menon",
        "email": "priya.menon@example.com",
        "phone": "+919876543210",
        "experience_years": 6.0,
        "internship_years": 0.5
      },
      "matched_skills": ["Salesforce", "Apex"],
      "implied_skills": ["REST APIs"],
      "missing_skills": ["Kafka"],
      "required_skills": ["Salesforce", "Apex", "REST APIs", "Kafka"],
      "skill_match_percentage": 62.5,
      "experience_match_percentage": 100.0,
      "overall_match_percentage": 77.5,
      "ai_used": true,
      "client": "Acme Corp",
      "role": "Senior Salesforce Developer"
    }
  }
  ```

#### 3. Batch Candidate Matching: `POST /api/v1/ai/match-batch`
- **Purpose:** Screens up to 25 existing ATS database candidates against a job requisition.
- **Request Payload (`MatchBatchRequest`):**
  ```json
  {
    "job_id": "<uuid_or_int>",
    "candidate_ids": [101, 102, 103]
  }
  ```
- **Validation Rules:**
  - `candidate_ids`: list of integers, `min_length=1`, `max_length=25`.
  - Duplicates are deduplicated while preserving order (`dict.fromkeys(payload.candidate_ids)`).
- **Behavior:**
  - Candidates without a stored resume are **not silently dropped**; they are recorded in `skipped` with reason `"No résumé on file"`.
  - Candidates whose resume fails extraction are recorded in `skipped` with the error reason.
  - Successfully evaluated candidates are ordered descending by `overall_match_percentage`.
- **Response Shape (`ApiResponse[dict]`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "job": {
        "id": "550e8400-e29b-41d4-a716-446655440000",
        "role": "Backend Engineer",
        "client": "Acme Corp",
        "location": "Bengaluru",
        "skills": ["Python", "FastAPI", "PostgreSQL"],
        "experience_min": 3,
        "experience_max": 6
      },
      "results": [
        {
          "candidate_id": 101,
          "name": "Rahul Sharma",
          "email": "rahul.sharma@example.com",
          "status": "ACTIVE",
          "recruiter": "recruiter1",
          "stored_experience": "4.5",
          "matched_skills": ["Python", "FastAPI"],
          "implied_skills": ["PostgreSQL"],
          "missing_skills": [],
          "required_skills": ["Python", "FastAPI", "PostgreSQL"],
          "skill_match_percentage": 100.0,
          "experience_match_percentage": 100.0,
          "overall_match_percentage": 100.0,
          "candidate": { "experience_years": 4.5, "internship_years": 0.0 },
          "ai_used": true
        }
      ],
      "skipped": [
        {
          "candidate_id": 102,
          "name": "Aakash Verma",
          "reason": "No résumé on file"
        }
      ],
      "ai_used": true
    }
  }
  ```

#### 4. Interview-Question Generation: `POST /api/v1/ai/questions`
- **Purpose:** Generates customized technical interview questions with model answers based on candidate resume and recruiter instructions.
- **Request Payload (`QuestionsRequest`):**
  ```json
  {
    "resume": "<base64_encoded_file_bytes>",
    "recruiter_prompt": "Generate technical interview questions grouped by topic for this candidate."
  }
  ```
- **Fallback Behavior:**
  - When `GEMINI_API_KEY` is unset: Returns HTTP 200 with `data: { "available": false, "sections": [], "message": "AI is not configured (set GEMINI_API_KEY)." }`.
- **Response Shape (`ApiResponse[dict]`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "available": true,
      "sections": [
        {
          "heading": "Python & Async",
          "questions": {
            "Core Concepts": [
              "What is the GIL?",
              "Explain async/await syntax."
            ]
          }
        }
      ],
      "raw": "[{\"topic\":\"Python\",\"qa\":[{\"q\":\"What is GIL?\",\"a\":\"A mutex in CPython that protects access to Python objects.\"}]}]"
    }
  }
  ```

#### 5. Market-Salary Estimation: `POST /api/v1/ai/market-salary`
- **Purpose:** Analyzes market salary benchmarks and demand trends for candidate role, skills, experience, and location.
- **Request Payload (`MarketSalaryRequest`):**
  ```json
  {
    "role": "Backend Engineer",
    "skills": "Python, FastAPI, Docker",
    "experience": "4",
    "location": "Bengaluru",
    "current_ctc": "1200000",
    "currency": "INR"
  }
  ```
- **Response Shape (`ApiResponse[dict]`):**
  ```json
  {
    "status": "success",
    "message": null,
    "data": {
      "currency": "INR",
      "market_min": 1400000,
      "median": 1800000,
      "market_max": 2400000,
      "demand": "High",
      "insight": "High demand for Python and microservice architectures with competitive salary growth.",
      "available": true
    }
  }
  ```

---

## 3. Existing Business Rules & Algorithms Documentation

Every algorithm ported to the AI Service must preserve verified source logic:

### 3.1 Deterministic Resume Parsing (`resume_parser.py`)
1. **Magic Header File Sniffing:**
   - PDF: starts with `%PDF`. Handled by PyMuPDF (`fitz`), fallback to `PyPDF2`.
   - DOCX: starts with `PK\x03\x04` (ZIP archive). Handled by `docx2txt`.
   - Plain text: UTF-8 / UTF-16 / CP1252 validation with `> 0.9` printable character threshold.
   - OLE2 `.doc`: detected via `\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1` and explicitly refused.
2. **Contact Detail Extraction:**
   - **Email:** Uses `_EMAIL_RE = r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}"`. Prioritizes lines containing email labels (`_EMAIL_LABEL`). Avoids referee email pollution at the document bottom.
   - **Phone:** Uses `_PHONE_CANDIDATE = r"\+?\d[\d\s().\-]{7,20}\d"`. Requires 10 to 13 digits. Filters out date ranges ("2019 2020 2021"). Prioritizes lines matching `_PHONE_LABEL`.
   - **Name:** Inspects top 8 non-empty lines. Rejects lines containing digits, URLs, emails, document headings (`Curriculum Vitae`, `Resume`), or title words (`Engineer`, `Manager`). Retains title-case capitalization (preserves `McDonald`, `D'Souza`, `O'Brien`).
3. **Experience Breakdown & Calculations:**
   - **Section Scoping:** Parses lines under `_EXP_HEADER` until encountering `_SECTION_HEADER` (skips Projects, Certifications, Training lines that artificially inflate tenure).
   - **Entry Context Lookback:** `_ENTRY_LOOKBACK = 3` lines above a date range, stopping at blank lines or previous date ranges.
   - **Internship Segregation:** Keywords `intern`, `internship`, `trainee`, `articleship` assign tenure exclusively to `internship_months`. Internships **never** count toward `professional_months`.
   - **Education Skipping:** Lines matching `_EDU_HINT` (`b.tech`, `university`, `college`, `gpa`) are ignored.
   - **Range Union:** `_merge_months` merges overlapping employment intervals to prevent double-counting concurrent roles.
   - **Explicit Claims:** Evaluates explicit claims (`5+ years experience`) and takes `max(ranges_months, claim_months)`.
4. **Skill Matching & Vocabularies:**
   - `IT_SKILLS` (~140 terms) and `NON_IT_SKILLS` (~75 terms).
   - Word boundary regex: `(?<![a-z0-9+])term(?![a-z0-9+])`. Ensures "C" does not match within "C++" or random words; "Java" does not match within "JavaScript".
   - `SKILL_ALIASES`: Maps synonyms (e.g. `fastapi` <-> `fast api`; `postgresql` <-> `postgres`, `psql`; `k8s` <-> `kubernetes`).
   - `SKILL_IMPLIES`: Maps implied competencies (e.g., `flask` implies `rest apis`, `python`, `backend`; `spring boot` implies `java`, `rest apis`).
   - Deduplication: `seen_variants` prevents aliased skills from appearing twice (e.g. `React` and `React JS`).

### 3.2 Matching Formulas & Scoring Logic (`ai_service.py`)
1. **Skill Score Calculation:**
   $$\text{skill\_pct} = \min\left(100.0, \frac{\text{len(matched)} + 0.5 \times \text{len(implied)}}{\text{len(required)}} \times 100\right)$$
   - Full point (1.0) for direct keyword / alias match.
   - Half point (0.5) for implied skill.
   - Gaps remain in `missing_skills`.
2. **Gemini Sub-Skill Promotion:**
   - If Gemini is configured and `missing` is non-empty, queries Gemini for prerequisite technical branches (`_fetch_sub_skills`).
   - Sub-skills are cached across requests in `_sub_skill_cache` (max 500 keys, cleared on overflow).
   - If resume text contains a discovered sub-skill, the skill is promoted from `missing` to `matched`.
   - Gemini only promotes gaps to matches; it **never** overrides existing human-sensible matches.
3. **Experience Score Calculation:**
   - Evaluates professional months against job requirements (`min_m` and `max_m`):
     - If $\text{cand\_months} < \text{min\_m}$: $\text{exp\_pct} = \frac{\text{cand\_months}}{\text{min\_m}} \times 100$
     - If $\text{cand\_months} \ge \text{min\_m}$: $\text{exp\_pct} = 100.0$ (full credit).
4. **Composite Overall Fit Score:**
   $$\text{overall\_match} = (\text{skill\_pct} \times 0.6) + (\text{exp\_pct} \times 0.4)$$
   - Skills weight: 60%.
   - Experience weight: 40%.
   - Aligned directly with the Offer Service fit score convention.

---

## 4. Proposed AI Service Folder Structure

To ensure consistency with the Java microservices architecture while respecting idiomatic Python practices, the new service will be structured in `services/ai-service`:

```text
services/ai-service/
├── app/
│   ├── api/
│   │   ├── controllers/
│   │   │   ├── __init__.py
│   │   │   ├── parse_controller.py      # POST /api/v1/ai/parse-resume
│   │   │   ├── match_controller.py      # POST /api/v1/ai/match, /match-batch
│   │   │   ├── questions_controller.py  # POST /api/v1/ai/questions
│   │   │   ├── salary_controller.py     # POST /api/v1/ai/market-salary
│   │   │   └── health_controller.py     # GET /actuator/health, /health
│   │   └── dependencies/
│   │       ├── __init__.py
│   │       ├── auth.py                  # JWT validation, AuthenticatedUser extraction
│   │       ├── clients.py               # Injected HTTP service clients
│   │       └── service_factory.py       # Injected domain services
│   ├── service/
│   │   ├── __init__.py
│   │   ├── resume_parser_service.py     # Deterministic text & field extraction
│   │   ├── matching_service.py          # Skill scoring, experience matching, batch orchestration
│   │   ├── question_service.py          # Question generation orchestration
│   │   └── salary_service.py            # Market compensation estimation
│   ├── client/
│   │   ├── __init__.py
│   │   ├── candidate_client.py          # HTTP client for candidate-service
│   │   ├── job_client.py                # HTTP client for job-service
│   │   ├── document_client.py           # HTTP client for document-service
│   │   └── gemini_client.py             # Google Generative AI client wrapper
│   ├── model/
│   │   ├── __init__.py
│   │   ├── candidate_domain.py          # Candidate model representation
│   │   ├── job_domain.py                # Job requisition domain model
│   │   └── matching_domain.py           # Match breakdown and scoring models
│   ├── dto/
│   │   ├── __init__.py
│   │   ├── request/
│   │   │   ├── __init__.py
│   │   │   ├── parse_request.py
│   │   │   ├── match_request.py
│   │   │   ├── match_batch_request.py
│   │   │   ├── questions_request.py
│   │   │   └── salary_request.py
│   │   └── response/
│   │       ├── __init__.py
│   │       ├── api_response.py          # Generic ApiResponse[T] envelope
│   │       ├── parse_response.py
│   │       ├── match_response.py
│   │       ├── questions_response.py
│   │       ├── salary_response.py
│   │       └── error_response.py        # Standardized ApiErrorResponse
│   ├── config/
│   │   ├── __init__.py
│   │   ├── settings.py                  # Strongly typed environment configuration
│   │   ├── constants.py                 # IT/Non-IT skill vocabularies
│   │   └── skill_mappings.py            # SKILL_ALIASES and SKILL_IMPLIES
│   ├── exception/
│   │   ├── __init__.py
│   │   ├── exceptions.py                # Domain exceptions (NotFound, Validation, Auth)
│   │   └── handlers.py                  # Global FastAPI exception handlers
│   └── main.py                          # FastAPI application factory, middleware, CORS
├── tests/
│   ├── conftest.py                      # Test fixtures, mock tokens, mock clients
│   ├── unit/
│   │   ├── test_resume_parser.py        # Ported 56 tests for deterministic parsing
│   │   ├── test_matching_logic.py       # Unit tests for scoring, formulas, boundaries
│   │   └── test_gemini_client.py        # Mocked unit tests for Gemini wrapper
│   ├── integration/
│   │   ├── test_cross_service_client.py # HTTP client tests against WireMock/stubs
│   │   └── test_security_auth.py        # RS256 JWT decoding and permission tests
│   └── api/
│       ├── test_parse_api.py            # API contract tests for /parse-resume
│       ├── test_match_api.py            # API contract tests for /match & /match-batch
│       ├── test_questions_api.py        # API contract tests for /questions
│       └── test_salary_api.py           # API contract tests for /market-salary
├── requirements.txt
├── .env.example
├── .gitignore
├── Dockerfile
└── README.md
```

### Layer Responsibilities
- `api/controllers/`: FastAPI APIRouters. Handles HTTP parameter extraction, request validation, and status codes.
- `api/dependencies/`: FastAPI dependencies (`Depends`). Validates incoming RS256 JWTs, extracts user identity and tenant context, and resolves downstream clients.
- `service/`: Pure business logic, text parsing, scoring formulas, batch ranking, and prompt construction.
- `repository/`: **Omitted intentionally.** The AI Service does not own a database. Data resides exclusively in Java service datastores.
- `client/`: Asynchronous HTTP clients (`httpx`) to communicate with `job-service`, `candidate-service`, and `document-service`, plus the Gemini SDK wrapper.
- `model/`: Internal dataclasses representing normalized candidate, job, and matching domains.
- `dto/`: Pydantic request and response schemas matching frontend contracts.
- `config/`: Validated settings via `pydantic-settings` (service URLs, ports, public keys, Gemini model configuration).
- `exception/`: Centralized domain exceptions and handlers translating errors into standard `ApiErrorResponse` envelopes.

---

## 5. Python-to-Java Responsibility & Convention Mapping

| Architectural Concept | Java Microservices Pattern | Proposed AI Service Pattern |
|---|---|---|
| **Language & Framework** | Java 21, Spring Boot 3.x | Python 3.12+, FastAPI, Uvicorn |
| **Routing / Endpoints** | Spring `@RestController`, `@RequestMapping` | FastAPI `APIRouter` in `app/api/controllers/` |
| **Dependency Injection** | Spring `@Autowired`, Constructor Injection | FastAPI `Depends(...)` in `app/api/dependencies/` |
| **Request / Response Models** | Java Records / POJO DTOs with Jakarta Validation | Pydantic v2 `BaseModel` in `app/dto/` |
| **Configuration** | `application.yaml` / `@ConfigurationProperties` | `pydantic-settings` `BaseSettings` in `app/config/settings.py` |
| **Authentication Filter** | `OncePerRequestFilter`, Spring Security Context | FastAPI Security Dependency (`get_authenticated_user`) |
| **Token Verification** | `io.jsonwebtoken` (JJWT) with RSA Public Key | `PyJWT[crypto]` verifying RS256 with `public_key.pem` |
| **Inter-Service Calls** | Spring `RestClient` / `WebClient` | Asynchronous `httpx.AsyncClient` with connection pooling |
| **Error Handling** | `@RestControllerAdvice`, `ResponseEntity<ApiErrorResponse>` | FastAPI `@app.exception_handler`, `JSONResponse` |
| **Database Access** | Spring Data JPA, Hibernate, PostgreSQL, Flyway | **None** (Stateless compute service; no database) |
| **Health Checks** | Spring Boot Actuator (`/actuator/health`) | Endpoint `GET /actuator/health` and `GET /health` |
| **Concurrency Model** | Java Virtual Threads / Thread Pools | Asyncio event loop with `run_in_threadpool` for CPU/file tasks |

---

## 6. Cross-Service Dependency Map

```
                    ┌─────────────────────────┐
                    │ React Frontend (:5173)  │
                    └───────────┬─────────────┘
                                │ Calls /api/v1/ai/**
                                ▼
                    ┌─────────────────────────┐
                    │   Spring API Gateway    │
                    │         (:8080)         │
                    └───────────┬─────────────┘
                                │ Routes /api/v1/ai/**
                                ▼
         ┌───────────────────────────────────────────────┐
         │           AI Service (Python :8088)           │
         │   (Verifies JWT via Auth Service Public Key)  │
         └───────┬──────────────────────┬─────────────┬──┘
                 │                      │             │
  HTTP GET /jobs/{jobId}   HTTP GET /candidates/{id}  │ Gemini API
                 │         HTTP GET /candidates/      │ (Cloud)
                 │                  {id}/resume       │
                 ▼                      ▼             ▼
       ┌──────────────────┐   ┌───────────────────┐ ┌───────────────┐
       │   Job Service    │   │ Candidate Service │ │ Google Gemini │
       │     (:8082)      │   │      (:8083)      │ │  (AI Studio)  │
       └──────────────────┘   └─────────┬─────────┘ └───────────────┘
                                        │ Forwarded
                                        ▼
                              ┌───────────────────┐
                              │ Document Service  │
                              │      (:8085)      │
                              └───────────────────┘
```

### 6.1 Inter-Service Interactions & Ownership
1. **Document Content Ownership:**
   - **Document Service** remains the sole owner of raw binary documents (resumes, JDs).
   - **Candidate Service** acts as the business facade:
     - `GET /api/v1/candidates/{id}` returns profile metadata.
     - `GET /api/v1/candidates/{id}/resume` streams the raw resume bytes directly (retrieving from Document Service or legacy fallback).
   - **AI Service** never reads the filesystem directly or connects to `document_db`. It calls Candidate Service's resume API using HTTP.
2. **Requisition Data Ownership:**
   - **Job Service** owns job requisitions (`GET /api/v1/jobs/{jobId}`).
   - AI Service fetches required skills (`requiredSkills: List[String]`), experience range (`minExperienceYears`, `maxExperienceYears`), and role/title.
3. **Application & Candidate Profile Persistence:**
   - AI Service **never mutates or auto-persists** parsed candidate data or matching scores.
   - Profile creation is initiated solely by the recruiter via `POST /api/v1/candidates` through Candidate Service.
   - Pipeline stages are managed solely by Application Service.

### 6.2 Service Communication Parameters
- **Timeouts:** `connect_timeout=3s`, `read_timeout=15s` for inter-service calls.
- **Header Forwarding:** Inbound `Authorization: Bearer <token>`, `X-Correlation-Id`, and `X-Tenant-Id` are passed downstream on all inter-service requests.

---

## 7. Security, Authentication & Tenant Isolation Design

### 7.1 Gateway Authentication & JWT Verification
- In the Java microservices architecture, `auth-service` issues RS256-signed JWTs using an RSA private key.
- Other services validate tokens using Auth Service's public key (`public_key.pem`).
- The AI Service will implement identical RS256 token validation:
  1. Load public key from local file path or environment variable `AUTH_JWT_PUBLIC_KEY`.
  2. Decode and verify token using `jwt.decode(token, public_key, algorithms=["RS256"])`.
  3. Validate required claims:
     - `type == "access"`
     - `sub`: valid integer string (User ID)
     - `tenantId`: non-empty string
     - `username`: non-empty string
     - `permissions`: collection of dot-separated permission strings.

### 7.2 Request Credential Resolution
The FastAPI dependency `get_authenticated_user` will extract tokens following the exact Java pattern:
1. Primary: Cookie named `auth_access`.
2. Fallback: Header `Authorization: Bearer <token>`.
3. If neither is present or token is expired/invalid, reject with HTTP 401 `ApiErrorResponse(status=401, error="UNAUTHORIZED", message="Invalid or expired authentication token")`.

### 7.3 Tenant Isolation
- The authenticated `tenantId` is extracted directly from the validated JWT claims.
- If a client supplies `X-Tenant-Id` in headers, the service compares it against `principal.tenantId`:
  - If mismatched, immediately abort with HTTP 403 `PERMISSION_DENIED` ("Tenant mismatch").
- When AI Service calls `candidate-service` or `job-service`, it includes `X-Tenant-Id: {principal.tenantId}` and forwards the incoming `Authorization` header.

### 7.4 Endpoint Authorization & Permissions
Permissions will map directly to Auth Service canonical authorities:
- `POST /api/v1/ai/parse-resume`: Requires `candidate.create` or `candidate.edit`.
- `POST /api/v1/ai/match`: Requires `job.view` and `candidate.view`.
- `POST /api/v1/ai/match-batch`: Requires `job.view` and `candidate.view`.
- `POST /api/v1/ai/questions`: Requires `interview.manage` or `candidate.view`.
- `POST /api/v1/ai/market-salary`: Requires `candidate.view` or `offer.view`.

### 7.5 Prompt Injection & Malicious File Defense
- **Prompt Injection:** Resume text is never interpolated directly into system instructions without framing. In `questions` and `salary` prompts, candidate text is passed as distinct, labeled data blocks with strict JSON output schemas.
- **Malicious/Malformed Files:**
  - Sniff magic headers before passing bytes to parsers.
  - Wrap parsing inside `run_in_threadpool` with memory allocation limits.
  - Catch all parser exceptions (`PyMuPDF`, `docx2txt`, `PyPDF2`) and convert to friendly HTTP 422 validation errors without exposing internal stack traces.
- **PII Protection:** Logs must never print raw resume text, full names, phone numbers, or email addresses. Request logging is restricted to correlation IDs, tenant ID, user ID, file sizes, and operation outcomes.
- **Gemini API Credentials:** `GEMINI_API_KEY` is loaded strictly via environment variable, never exposed in version control, logs, or error responses.

---

## 8. API Contract & Gateway Routing Matrix

### 8.1 API Contract Matrix

| Existing Python Route | Proposed AI Service Route | Public Gateway Route | Auth & Permissions | Request DTO | Response DTO | HTTP Status Codes | Frontend Caller |
|---|---|---|---|---|---|---|---|
| `POST /api/v1/ai/parse-resume` | `POST /api/v1/ai/parse-resume` | `POST /api/v1/ai/parse-resume` | `auth_access` cookie / Bearer JWT (`candidate.create`) | `ParseResumeRequest` (`resume`: base64 str) | `ApiResponse[ParseResumeResult]` | 200, 400, 401, 403, 422, 500 | `CandidateForm.jsx:370` |
| `POST /api/v1/ai/match` | `POST /api/v1/ai/match` | `POST /api/v1/ai/match` | `auth_access` cookie / Bearer JWT (`candidate.view`) | `MatchRequest` (`resume`, `job_id`: UUID/str, `candidate_experience`) | `ApiResponse[MatchResult]` | 200, 400, 401, 403, 404, 422, 500, 502 | `ProfileAnalysis.jsx:140` |
| `POST /api/v1/ai/match-batch` | `POST /api/v1/ai/match-batch` | `POST /api/v1/ai/match-batch` | `auth_access` cookie / Bearer JWT (`candidate.view`) | `MatchBatchRequest` (`job_id`: UUID/str, `candidate_ids`: List[int]) | `ApiResponse[BatchMatchResult]` | 200, 400, 401, 403, 404, 422, 500, 502 | `ProfileAnalysis.jsx:155` |
| `POST /api/v1/ai/questions` | `POST /api/v1/ai/questions` | `POST /api/v1/ai/questions` | `auth_access` cookie / Bearer JWT (`interview.manage`) | `QuestionsRequest` (`resume`, `recruiter_prompt`) | `ApiResponse[QuestionsResult]` | 200, 400, 401, 403, 422, 500 | `ProfileAnalysis.jsx:181` |
| `POST /api/v1/ai/market-salary` | `POST /api/v1/ai/market-salary` | `POST /api/v1/ai/market-salary` | `auth_access` cookie / Bearer JWT (`offer.view`) | `MarketSalaryRequest` (`role`, `skills`, `experience`, `location`, `current_ctc`, `currency`) | `ApiResponse[SalaryResult]` | 200, 400, 401, 403, 422, 500 | `SalaryModal.jsx:133` |

### 8.2 Network Ports & URL Topology
- **Public API Gateway:** `http://localhost:8080` (External browser-facing entry point).
- **AI Service Internal Port:** `http://localhost:8088` (or container `http://ai-service:8088`).
- **Legacy Python API:** `http://localhost:8000` (legacy profile container `http://legacy-api:8000`).
- **Gateway Route Routing Plan:**
  In `services/api-gateway/src/main/resources/application.yaml`:
  ```yaml
  gateway:
    services:
      ai: ${AI_SERVICE_URL:http://localhost:8088}
  ```
  In `ServiceRoutesConfiguration.java`:
  ```java
  .and(proxy("ai", upstream(discovered, "ai", services.ai()), Csrf.GATEWAY,
          path("/api/v1/ai/**")))
  ```
  *(Note: No changes to gateway code will be made during this audit task).*

### 8.3 Error Response Schema Compatibility
Both Java services and frontend `api.js` expect error responses to carry the following standard structure:
```json
{
  "timestamp": "2026-10-23T11:00:00Z",
  "status": 422,
  "error": "VALIDATION_FAILED",
  "message": "This PDF has no selectable text - it looks like a scan or an image. Upload a text-based PDF or a DOCX.",
  "path": "/api/v1/ai/parse-resume",
  "details": []
}
```
The AI Service exception handler will emit this exact schema, ensuring 100% compatibility with frontend error toasts and interceptors.

---

## 9. Testing Strategy & Execution Verification

### 9.1 Existing Tests & Execution Evidence
Execution of tests across the repositories was verified during this audit:

1. **Deterministic Resume Parser Unit Tests (`C:\tooools\ATS-main\backend\tests\test_resume_parser.py`):**
   - **Command executed:** `python -m pytest C:\tooools\ATS-main\backend\tests\test_resume_parser.py -c nul`
   - **Status:** **56 passed, 0 failed** in 0.80s.
   - **Coverage verified:** Single date range, `Present` range with today's date, overlapping date intervals merged, intern mention without zeroing full-time tenure, internship separated from professional experience, education ranges excluded, explicit claims vs date ranges, section boundary checks, synonym matching, implied skill scoring (0.5 pt), word boundary preservation (C vs C++, Java vs JavaScript), name extraction title-case and honorific stripping, phone formatting (Indian mobiles with spaces, hyphens, brackets), email extraction, scanned PDF error distinction, legacy `.doc` error distinction.
2. **Frontend AI Contract Integration Tests (`talenthiring-java/frontend`):**
   - `ProfileAnalysis.test.jsx`: **4 passed, 0 failed** in 0.68s.
     - Confirms frontend auto-selects job UUID and sends it unmodified to `/ai/match`.
     - Confirms frontend preserves UUID string in `/ai/match-batch`.
   - `SalaryModal.test.jsx`: **3 passed, 0 failed** in 0.09s.
     - Confirms modal calls `/ai/market-salary` with expected parameters.
   - `CandidateForm.test.jsx`: **23 passed, 0 failed** in 14.76s.
     - Confirms candidate creation, resume parsing, and field auto-fill.
3. **Legacy AI Service / Router Tests:**
   - **Finding:** **Zero tests** exist in the legacy repository for `ai_service.py` (matching, question generation, market salary) or `api/v1/ai.py`.

### 9.2 Acceptance Test Matrix for the New AI Service
The new `services/ai-service/tests/` suite will provide complete automated test coverage:

```
========================================================================================================================
#  Test Category               Test Scenarios / Cases                                      Type
========================================================================================================================
1  Deterministic Parsing       Ported 56 tests from test_resume_parser.py                  Unit
2  File Validation             Scanned PDF, legacy .doc, corrupted binary, empty files     Unit / API
3  Upload Limits               Oversized uploads (> 15MB) rejected with 413 / 422          API
4  Single Match Scoring        Exact skills, implied skills, missing skills, exp penalty   Unit / API
5  Batch Match Orchestration   Deduplicated candidate IDs, missing resume skipped, rank    Unit / API
6  Questions Generation        Gemini mock response, fallback when key unset               Unit / API
7  Salary Estimation           Valid JSON extraction, non-JSON fallback, unconfigured msg  Unit / API
8  Authentication & RBAC       Valid RS256 JWT, expired token, missing cookie, bad roles   Integration / API
9  Tenant Isolation            Tenant header mismatch rejection, tenantId propagation      Integration / API
10 Provider Failure & Timeout  Gemini rate limits, timeouts, downstream Java service 502   Integration / API
11 Cross-Service HTTP Mocks    Job Service UUID lookup, Candidate Service resume fetch      Integration
========================================================================================================================
```

---

## 10. Identified Gaps & Technical Decisions

The audit revealed the following architectural gaps and decisions:

### 1. Requisition ID Type Mismatch (UUID vs Integer)
- **Finding:** Legacy Python `backend/app/schemas/ai.py` defined `job_id: int`. However, the Java `Job Service` uses `UUID` as its primary key, and the React frontend (`ProfileAnalysis.jsx:136` and `ProfileAnalysis.test.jsx:82`) sends `job_id` as a UUID string (e.g. `"550e8400-e29b-41d4-a716-446655440000"`).
- **Resolution:** In `MatchRequest` and `MatchBatchRequest`, `job_id` must be defined as `str` (or `Union[UUID, str]`), allowing UUIDs to pass validation cleanly.

### 2. Job Service Response Schema Differences
- **Finding:** Legacy Python queried `Job` table directly with fields `role: str`, `skills: str` (comma-separated), `experience_min`, `experience_max`. Java `JobResponse` provides `title: String`, `requiredSkills: List[String]`, `minExperienceYears: Short`, `maxExperienceYears: Short`.
- **Resolution:** The AI Service `JobClient` will parse Java `JobResponse` into an internal domain model, mapping `title -> role`, `requiredSkills -> job_skills`, and `minExperienceYears -> experience_min`.

### 3. Candidate Resume Retrieval in Batch Screening
- **Finding:** Legacy batch screening queried `candidate.resume` directly from the local PostgreSQL table. In Java microservices, Candidate Service persists resume documents in Document Service (`document_db`), offering `GET /api/v1/candidates/{id}/resume`.
- **Resolution:** `CandidateClient` will call `GET /api/v1/candidates/{id}/resume` for each candidate in the batch, forwarding the caller's JWT `Authorization` header.

### 4. Absence of Tests for Legacy AI Service Logic
- **Finding:** `ai_service.py` had no unit tests in the legacy repository.
- **Resolution:** New comprehensive unit and mock tests will be authored for `matching_service.py`, `gemini_client.py`, and `salary_service.py` to lock down matching mathematics and prompt parsing.

---

## 11. Phased Implementation Plan

```
┌────────────────────────────────────────────────────────────────────────┐
│ Phase 1: Audit & Contract Freezing (COMPLETED BY THIS REPORT)          │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 2: Package Structure, Config, Exception Handling & Startup       │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 3: Port Deterministic Resume Parsing & 56 Unit Tests             │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 4: Port Single Resume Matching & Scoring Logic                   │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 5: Implement Batch Matching & Java Service Clients               │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 6: Migrate Interview-Question Generation                         │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 7: Migrate Market-Salary Estimation                              │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┘
│ Phase 8: Gateway Integration, Dockerfile & Auth Verification           │
└───────────────────────────────────┬────────────────────────────────────┘
                                    │
┌───────────────────────────────────▼────────────────────────────────────┐
│ Phase 9: End-to-End Regression Verification                            │
└────────────────────────────────────────────────────────────────────────┘
```

### Phase 1: Audit & Contract Freezing
- **Deliverable:** `AI_RESUME_MIGRATION_PLAN.md` (this audit and blueprint).
- **Status:** **Completed.**

### Phase 2: Foundation & Application Startup
- **Prerequisites:** Phase 1 sign-off.
- **Scope:** Create `services/ai-service/` skeleton, `app/main.py`, `app/config/settings.py`, `app/exception/`, `requirements.txt`, health endpoint, and startup tests.
- **Acceptance Criteria:** `uvicorn app.main:app` starts on port 8088; `GET /actuator/health` returns `{"status": "UP"}`.

### Phase 3: Deterministic Resume Parsing
- **Prerequisites:** Phase 2 complete.
- **Scope:** Port `resume_parser.py` into `app/service/resume_parser_service.py` and `app/config/constants.py`; port all 56 tests to `tests/unit/test_resume_parser.py`; expose `POST /api/v1/ai/parse-resume`.
- **Acceptance Criteria:** All 56 unit tests pass on pytest; API returns `ApiResponse[ParseResumeResult]`.

### Phase 4: Single Resume Matching & Scoring Logic
- **Prerequisites:** Phase 3 complete.
- **Scope:** Implement `matching_service.py` with exact 60/40 weighting and skill promotion; integrate `gemini_client.py` with mockable interface; expose `POST /api/v1/ai/match`.
- **Acceptance Criteria:** Unit tests verify skill scoring, implied skills, and experience penalty without external AI calls.

### Phase 5: Batch Candidate Matching & Service Clients
- **Prerequisites:** Phase 4 complete.
- **Scope:** Implement `job_client.py` and `candidate_client.py` using `httpx`; implement `match_batch` with candidate deduplication and skipped candidate reporting; expose `POST /api/v1/ai/match-batch`.
- **Acceptance Criteria:** Handles up to 25 candidate IDs; gracefully reports missing resumes in `skipped`; candidate results sorted descending by score.

### Phase 6: Interview-Question Generation
- **Prerequisites:** Phase 4 complete.
- **Scope:** Implement `question_service.py`; expose `POST /api/v1/ai/questions`; implement structured markdown/JSON question parsing with unconfigured fallback.
- **Acceptance Criteria:** Returns structured sections and raw text; returns graceful notification when AI key is missing.

### Phase 7: Market-Salary Estimation
- **Prerequisites:** Phase 4 complete.
- **Scope:** Implement `salary_service.py`; expose `POST /api/v1/ai/market-salary`; regex JSON extraction for `currency`, `market_min`, `median`, `market_max`, `demand`, and `insight`.
- **Acceptance Criteria:** Returns valid salary range or graceful fallback.

### Phase 8: Gateway Routing & Security Integration
- **Prerequisites:** Phases 2-7 complete.
- **Scope:** Author `Dockerfile` for `ai-service`; add `ai` route definition to `api-gateway/src/main/resources/application.yaml` and `ServiceRoutesConfiguration.java`; test RS256 JWT validation.
- **Acceptance Criteria:** Browser requests through API Gateway `:8080/api/v1/ai/*` route to AI Service without 401/404 errors.

### Phase 9: End-to-End Regression Verification
- **Prerequisites:** Phase 8 complete.
- **Scope:** Run full test suite across Python `ai-service`, Java API Gateway integration tests, and React frontend Vitest suite.
- **Acceptance Criteria:** All test suites green; zero regressions in existing candidate and job hiring pipelines.

---

## 12. Exact First Implementation Task

Upon approval of this plan, the exact first implementation task to execute is:

**Task 2.1: Initialize `services/ai-service` Project Foundation**
1. Create directory `services/ai-service` inside the workspace.
2. Create `requirements.txt` containing:
   - `fastapi==0.115.6`, `uvicorn[standard]==0.34.0`, `python-multipart==0.0.20`
   - `pydantic==2.10.4`, `pydantic-settings==2.7.0`
   - `PyJWT[crypto]==2.10.1`, `httpx==0.28.1`
   - `PyMuPDF==1.25.1`, `docx2txt==0.8`, `PyPDF2==3.0.1`, `python-docx==1.1.2`
   - `google-generativeai==0.8.3`
   - `pytest==8.3.4`, `pytest-asyncio==0.25.0`
3. Create `app/config/settings.py` with strongly typed environment variables (`SERVER_PORT=8088`, `AUTH_JWT_PUBLIC_KEY`, `CANDIDATE_SERVICE_URL`, `JOB_SERVICE_URL`, `DOCUMENT_SERVICE_URL`, `GEMINI_API_KEY`, `GEMINI_MODEL`).
4. Implement `app/exception/exceptions.py` and `app/exception/handlers.py` supporting `ApiErrorResponse`.
5. Implement `app/main.py` configuring CORS, health endpoints (`/actuator/health` and `/health`), and error handlers.
6. Create initial sanity test in `tests/test_health.py` and execute with `pytest`.

---

## 13. Findings Requiring Explicit User Approval

Before proceeding with any implementation or code modification, please review and approve the following items:

1. **Requisition ID Type Adaptation:**
   - **Finding:** Legacy schema defines `job_id: int`, whereas Java Job Service and React Frontend transmit `job_id: UUID` (string).
   - **Approval Request:** Approve updating `MatchRequest` and `MatchBatchRequest` schemas in the new AI Service to define `job_id: str` (accepting UUID strings).

2. **AI Service Port Assignment:**
   - **Finding:** Services currently occupy: Auth (:8081), Job (:8082), Candidate (:8083), Application (:8084), Document (:8085), Interview (:8086), Offer (:8087), Notification (:8089), Gateway (:8080), Legacy (:8000). Port **8088** is currently open.
   - **Approval Request:** Approve assigning internal port **8088** to the new AI Service (`http://localhost:8088`).

3. **Inter-Service Communication Architecture for Resume Retrieval:**
   - **Finding:** The AI Service will retrieve candidate resumes via `GET /api/v1/candidates/{id}/resume` through Candidate Service (which proxies Document Service), forwarding the authenticated caller's JWT Bearer token.
   - **Approval Request:** Approve this inter-service HTTP delegation pattern instead of introducing direct database or S3 connections.

4. **Public Key Distribution for JWT Validation:**
   - **Finding:** The AI Service requires Auth Service's RSA public key to decode and verify JWT cookies/headers locally.
   - **Approval Request:** Approve mounting the existing `auth_service_token_public_key.pem` into `services/ai-service/keys/public_key.pem` (or passing via `AUTH_JWT_PUBLIC_KEY` environment variable).

5. **Approval to Proceed with Phase 2 (Project Skeleton Initialization):**
   - Approve creating the new `services/ai-service` directory structure and starting Phase 2.
