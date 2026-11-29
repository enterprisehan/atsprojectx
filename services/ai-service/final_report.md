# Phase 3.5 Migration Report: Market Salary Endpoint Migration

**Project:** Talent Hiring Platform  
**Target:** Fast-API AI Service (`http://localhost:8088`)  
**Phase:** 3.5 — Migrate Legacy `POST /api/v1/ai/market-salary`  
**Date:** October 23, 2026  
**Status:** Completed & Parity Verified  

---

## 1. Legacy Files and Functions Inspected

Before implementing any changes, the following legacy Python backend files were audited in `C:\tooools\ATS-main\backend`:

1. **`backend/app/api/v1/ai.py`**:
   - Inspected `market_salary` route handler (lines 130–136):
     ```python
     @router.post("/market-salary", response_model=ApiResponse[dict])
     async def market_salary(payload: MarketSalaryRequest, ai: AISvc):
         result = await run_in_threadpool(
             ai.market_salary, payload.role, payload.skills, payload.experience,
             payload.location, payload.current_ctc, payload.currency,
         )
         return ApiResponse.ok(data=result, message=result.get("message"))
     ```
   - Confirmed HTTP method `POST` and path `/api/v1/ai/market-salary`.
   - Confirmed route dependency on `get_current_user` enforcing JWT authentication.
   - Confirmed execution is offloaded to `run_in_threadpool` to prevent blocking the async event loop.
2. **`backend/app/schemas/ai.py`**:
   - Inspected `MarketSalaryRequest` schema (lines 52–62):
     ```python
     class MarketSalaryRequest(BaseModel):
         role: str
         skills: Optional[str] = None
         experience: Optional[str] = None
         location: Optional[str] = None
         current_ctc: Optional[str] = None
         currency: str = "INR"
     ```
3. **`backend/app/services/ai_service.py`**:
   - Inspected `AIService.market_salary` method (lines 208–246):
     - Degradation path if `not self.available` (`GEMINI_API_KEY` missing/empty): returns `{"available": False, "message": "AI is not configured (set GEMINI_API_KEY)."}` with HTTP 200.
     - Prompt composition as compensation analyst in specified location (default `"India"`).
     - Expected JSON shape: `{"currency": str, "market_min": number, "median": number, "market_max": number, "demand": "High|Medium|Low", "insight": str}` using absolute numbers.
     - Regex parsing via `re.search(r"\{.*\}", text, re.DOTALL)` and `json.loads`.
     - Error paths: empty text -> `{"available": True, "message": "Empty response from AI."}`; unparseable JSON -> `{"available": True, "message": "Could not parse the market estimate."}`.
4. **`frontend/src/modals/SalaryModal.jsx` & `SalaryModal.test.jsx`**:
   - Inspected frontend invocation of `POST /ai/market-salary` in `SalaryModal.jsx` (lines 133–136) and consumption of `mkt.available`, `mkt.demand`, `mkt.market_min`, `mkt.median`, `mkt.market_max`, and `mkt.insight`.
   - Confirmed Vitest regression test `SalaryModal.test.jsx` expects `POST /ai/market-salary` with `role`, `location`, `current_ctc`, `experience`, `currency`.

---

## 2. New and Modified Files

### Files Created:
- `services/ai-service/app/dto/request/market_salary_request.py`: Pydantic request schema accepting `role: str`, `skills: Optional[str]`, `experience: Optional[str]`, `location: Optional[str]`, `current_ctc: Optional[str]`, and `currency: str = "INR"`.
- `services/ai-service/app/dto/response/market_salary_response.py`: Pydantic response schema `MarketSalaryResult` accepting absolute CTC values, demand rating, insight sentence, and diagnostic messages.
- `services/ai-service/app/service/market_salary_service.py`: Domain service implementing `MarketSalaryService.estimate_market_salary` and regex-based JSON extraction.
- `services/ai-service/app/api/controllers/market_salary_controller.py`: FastAPI route controller exposing `POST /api/v1/ai/market-salary` with RSA JWT verification, correlation ID propagation, threadpool execution, and standardized `ApiResponse` formatting.
- `services/ai-service/tests/unit/test_market_salary_service.py`: 11 unit and legacy-parity verification tests.
- `services/ai-service/tests/api/test_market_salary.py`: 11 API integration tests covering authentication, request validation, unconfigured fallback, unparseable output, and valid estimation.

### Files Modified:
- `services/ai-service/app/dto/request/__init__.py`: Exported `MarketSalaryRequest`.
- `services/ai-service/app/dto/response/__init__.py`: Exported `MarketSalaryResult`.
- `services/ai-service/app/service/__init__.py`: Exported `MarketSalaryService`.
- `services/ai-service/app/api/dependencies/services.py`: Added `get_market_salary_service()` dependency provider.
- `services/ai-service/app/api/controllers/__init__.py`: Exported `market_salary_router`.
- `services/ai-service/app/main.py`: Included `market_salary_router` in FastAPI application routes.
- `services/ai-service/README.md`: Updated project structure, endpoint documentation, and test commands; updated status to reflect completion of all Phase 3 endpoints (3.1 to 3.5).

---

## 3. Endpoint Request and Response Examples

### Request
```http
POST /api/v1/ai/market-salary HTTP/1.1
Host: localhost:8088
Content-Type: application/json
Cookie: auth_access=<jwt_token>
X-Correlation-Id: salary-sample-001

{
  "role": "Senior Software Engineer",
  "skills": "Python, FastAPI, PostgreSQL, Docker",
  "experience": "5",
  "location": "Bengaluru",
  "current_ctc": "15 LPA",
  "currency": "INR"
}
```

### Success Response (`200 OK`)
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
    "insight": "Substantial demand for Senior Python and FastAPI developers across Bengaluru tech hubs."
  }
}
```

### Degradation Responses (`200 OK` with diagnostic message)
1. **Gemini unconfigured (`GEMINI_API_KEY` empty):**
   ```json
   {
     "status": "success",
     "message": "AI is not configured (set GEMINI_API_KEY).",
     "data": {
       "available": false,
       "message": "AI is not configured (set GEMINI_API_KEY)."
     }
   }
   ```
2. **Gemini timeout or empty response:**
   ```json
   {
     "status": "success",
     "message": "Empty response from AI.",
     "data": {
       "available": true,
       "message": "Empty response from AI."
     }
   }
   ```
3. **Gemini output cannot be parsed as JSON:**
   ```json
   {
     "status": "success",
     "message": "Could not parse the market estimate.",
     "data": {
       "available": true,
       "message": "Could not parse the market estimate."
     }
   }
   ```

---

## 4. Salary Estimation Logic and Formulas

The legacy implementation does not use static hardcoded mathematical formulas or internal database tables for market salary calculation. Instead:
1. It queries Google Gemini as a market compensation analyst for tech compensation in the candidate's target location.
2. The prompt instructs the model to evaluate current demand, market trends, and compensation bands based on the provided skills, role, and years of experience.
3. The prompt specifies absolute annual CTC numbers (e.g. `1800000` instead of relative abbreviations like `18 LPA`) to ensure numeric consistency for frontend budget meters.
4. If candidate attributes are missing, default placeholders are applied (`location or "India"`, `skills or "N/A"`, `experience or "N/A"`, `current_ctc or "unknown"`).
5. Output JSON is extracted using greedy dot-all regular expression matching `re.search(r"\{.*\}", text, re.DOTALL)` to safely isolate the JSON object from potential markdown code fences or conversational preambles.

---

## 5. Dependencies and Environment Variables

- **Runtime Dependencies:** Reuses existing Python packages (`fastapi`, `pydantic`, `google-generativeai`, `starlette`). No new third-party packages were required.
- **Environment Variables:**
  - `GEMINI_API_KEY`: Google Gemini API key (optional; service degrades gracefully if omitted).
  - `GEMINI_MODEL`: Model name (default: `gemini-1.5-flash`).
  - `AUTH_JWT_PUBLIC_KEY`: RSA public key for local JWT verification.
  - `SERVER_PORT`: Port `8088`.

---

## 6. Tests Added and Results

### Unit & Parity Tests (`tests/unit/test_market_salary_service.py`)
- `test_prompt_includes_all_candidate_attributes`: Confirms prompt formatting and substitution.
- `test_prompt_defaults_when_optional_fields_are_none`: Confirms fallback defaults (`India`, `N/A`, `unknown`).
- `test_unconfigured_ai_returns_unconfigured_message`: Tests graceful degradation when `GEMINI_API_KEY` is not set.
- `test_empty_response_returns_empty_response_message`: Tests handling when Gemini returns an empty string.
- `test_no_json_found_returns_parse_error_message`: Tests handling when model returns non-JSON text.
- `test_malformed_json_returns_parse_error_message`: Tests handling when model returns invalid JSON syntax.
- `test_successful_parsing_of_markdown_wrapped_json`: Tests JSON extraction inside markdown code fences.
- `test_parity_unconfigured_ai`: **Parity test** comparing migrated service against legacy `AIService.market_salary`.
- `test_parity_empty_ai_response`: **Parity test** against legacy `AIService.market_salary`.
- `test_parity_unparseable_ai_response`: **Parity test** against legacy `AIService.market_salary`.
- `test_parity_valid_json_response`: **Parity test** against legacy `AIService.market_salary`.
- **Result:** **11 passed** in 0.07s.

### API Integration Tests (`tests/api/test_market_salary.py`)
- `test_missing_token_returns_401`: Enforces authentication requirement.
- `test_expired_token_returns_401`: Rejects expired JWTs with HTTP 401.
- `test_invalid_signature_returns_401`: Rejects tampered/untrusted JWT signatures with HTTP 401.
- `test_tenant_mismatch_returns_403`: Enforces multi-tenant isolation against header mismatch.
- `test_missing_role_returns_422`: Rejects missing `role` parameter with HTTP 422.
- `test_empty_role_returns_422`: Rejects empty/whitespace `role` with HTTP 422.
- `test_unconfigured_ai_returns_unconfigured_message`: Confirms HTTP 200 degradation response envelope.
- `test_empty_ai_response_returns_empty_response_message`: Confirms HTTP 200 empty response handling.
- `test_unparseable_ai_response_returns_parse_error_message`: Confirms HTTP 200 unparseable JSON handling.
- `test_successful_market_salary_estimation`: Confirms full success payload and header propagation.
- `test_optional_fields_defaults_and_custom_currency`: Confirms optional fields and custom currency (`USD`).
- **Result:** **11 passed** in 0.68s.

---

## 7. Full Regression Test Results

### 1. Complete AI Service Test Suite
```bash
python -m pytest -v
```
- **Prior baseline (Phase 3.4):** 166 passed.
- **New tests added in Phase 3.5:** 22 tests (11 unit/parity + 11 API integration).
- **Current total:** **188 passed**, 74 warnings in 7.58s.
- **Failures / Errors:** **0**.
- **Breakdown:**
  - `tests/api/test_market_salary.py`: 11 passed (New Phase 3.5)
  - `tests/unit/test_market_salary_service.py`: 11 passed (New Phase 3.5)
  - `tests/api/test_questions.py`: 13 passed (Phase 3.4)
  - `tests/unit/test_question_service.py`: 14 passed (Phase 3.4)
  - `tests/api/test_match_batch.py`: 12 passed (Phase 3.3)
  - `tests/unit/test_matching_service.py`: 23 passed (Phase 3.2 / 3.3)
  - `tests/api/test_match.py`: 13 passed (Phase 3.2)
  - `tests/api/test_parse_resume.py`: 18 passed (Phase 3.1)
  - `tests/unit/test_resume_parser.py`: 56 passed (Phase 3.1)
  - `tests/unit/test_auth.py`: 15 passed (Phase 2)
  - `tests/api/test_health.py`: 2 passed (Phase 2)

### 2. Frontend Regression Test Suite
```bash
npm.cmd test -- --run
```
- **Test Files:** 40 passed (40)
- **Tests:** 346 passed (346)
- **Duration:** 23.78s
- **Status:** All frontend tests passed with zero regressions (including `SalaryModal.test.jsx`).

---

## 8. Differences from Legacy Implementation

- **Strict Validation on Role:** In addition to Pydantic type validation, an explicit check ensures `role` cannot be empty or pure whitespace (`raise ValidationException("Role cannot be empty.")`).
- **Enhanced JWT Verification:** Enforces RS256/RS384/RS512 asymmetric signature verification against the Java Auth Service's public key with tenant isolation matching the platform's multi-tenant architecture.
- **Structured Error Envelope:** Unhandled exceptions and validation errors return the standardized Java-compatible `ApiErrorResponse` schema (`status`, `error`, `message`, `timestamp`).

---

## 9. Verification Categories

- **Unit-Tested:** Regex JSON extraction, prompt template assembly, default argument substitution, error message generation, and unconfigured degradation paths.
- **Legacy-Parity-Verified:** Direct side-by-side comparison between the legacy `AIService.market_salary` and migrated `MarketSalaryService.estimate_market_salary` across 4 representative scenarios (unconfigured AI, empty response, unparseable response, valid JSON).
- **Integration-Tested (Mocked External AI):** Full FastAPI request lifecycle via `TestClient`, checking cookie and header authentication, tenant isolation, request body validation, Pydantic serialization, and correlation ID propagation without live Google Gemini API network calls.
- **Live-Integration-Tested:** Not claimed; live calls to Google Gemini external endpoints were mocked to avoid API costs, quota exhaustion, and network dependency in automated test suites.
