"""API integration tests for POST /api/v1/ai/market-salary."""
from __future__ import annotations

from unittest.mock import MagicMock

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies.services import get_market_salary_service
from app.client.gemini_client import GeminiClient
from app.main import app
from app.service.market_salary_service import MarketSalaryService


class TestMarketSalaryAuthentication:
    """Verifies security, token verification, and tenant isolation on POST /api/v1/ai/market-salary."""

    def test_missing_token_returns_401(self, client: TestClient):
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"role": "Senior Engineer"},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_expired_token_returns_401(self, client: TestClient, make_token):
        expired = make_token(expires_in_seconds=-60)
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"role": "Senior Engineer"},
            cookies={"auth_access": expired},
        )
        assert resp.status_code == 401
        assert resp.json()["message"] == "Token has expired."

    def test_invalid_signature_returns_401(
        self, client: TestClient, make_token, wrong_rsa_keypair
    ):
        tampered = make_token(signing_key=wrong_rsa_keypair)
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"role": "Senior Engineer"},
            cookies={"auth_access": tampered},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_tenant_mismatch_returns_403(self, client: TestClient, make_token):
        token = make_token(tenant_id="tenant-alpha")
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"role": "Senior Engineer"},
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-beta"},
        )
        assert resp.status_code == 403
        assert resp.json()["error"] == "PERMISSION_DENIED"


class TestMarketSalaryValidation:
    """Verifies request schema validation and field constraints."""

    def test_missing_role_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"skills": "Python", "experience": "4"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422

    def test_empty_role_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/market-salary",
            json={"role": "   ", "skills": "Python"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422
        assert resp.json()["error"] == "VALIDATION_FAILED"
        assert "Role cannot be empty" in resp.json()["message"]


class TestMarketSalaryExecution:
    """Verifies end-to-end salary estimation, degradation paths, and contract compatibility."""

    def test_unconfigured_ai_returns_unconfigured_message(self, client: TestClient, make_token):
        token = make_token()
        unconfigured_svc = MarketSalaryService(gemini_client=GeminiClient(api_key=""))
        app.dependency_overrides[get_market_salary_service] = lambda: unconfigured_svc

        try:
            resp = client.post(
                "/api/v1/ai/market-salary",
                json={
                    "role": "Frontend Architect",
                    "skills": "React, TypeScript",
                    "experience": "8",
                    "location": "Bengaluru",
                },
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] == "AI is not configured (set GEMINI_API_KEY)."
            assert body["data"]["available"] is False
            assert body["data"]["message"] == "AI is not configured (set GEMINI_API_KEY)."
        finally:
            app.dependency_overrides.pop(get_market_salary_service, None)

    def test_empty_ai_response_returns_empty_response_message(self, client: TestClient, make_token):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = ""

        service = MarketSalaryService(gemini_client=mock_gemini)
        app.dependency_overrides[get_market_salary_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/market-salary",
                json={"role": "Backend Lead"},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] == "Empty response from AI."
            assert body["data"]["available"] is True
            assert body["data"]["message"] == "Empty response from AI."
        finally:
            app.dependency_overrides.pop(get_market_salary_service, None)

    def test_unparseable_ai_response_returns_parse_error_message(self, client: TestClient, make_token):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = "Sorry, salary information could not be calculated."

        service = MarketSalaryService(gemini_client=mock_gemini)
        app.dependency_overrides[get_market_salary_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/market-salary",
                json={"role": "Backend Lead"},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] == "Could not parse the market estimate."
            assert body["data"]["available"] is True
            assert body["data"]["message"] == "Could not parse the market estimate."
        finally:
            app.dependency_overrides.pop(get_market_salary_service, None)

    def test_successful_market_salary_estimation(self, client: TestClient, make_token):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        ai_json = (
            "```json\n"
            "{\n"
            '  "currency": "INR",\n'
            '  "market_min": 1800000,\n'
            '  "median": 2200000,\n'
            '  "market_max": 2600000,\n'
            '  "demand": "High",\n'
            '  "insight": "Substantial demand for Senior Java & Spring Boot developers across tier-1 cities."\n'
            "}\n"
            "```"
        )
        mock_gemini.generate_text.return_value = ai_json

        service = MarketSalaryService(gemini_client=mock_gemini)
        app.dependency_overrides[get_market_salary_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/market-salary",
                json={
                    "role": "Senior Java Developer",
                    "skills": "Java 21, Spring Boot, Microservices",
                    "experience": "6",
                    "location": "Bengaluru",
                    "current_ctc": "15 LPA",
                    "currency": "INR",
                },
                cookies={"auth_access": token},
                headers={"X-Correlation-Id": "salary-corr-001"},
            )
            assert resp.status_code == 200
            assert resp.headers.get("X-Correlation-Id") == "salary-corr-001"

            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] is None
            data = body["data"]
            assert data["available"] is True
            assert data["currency"] == "INR"
            assert data["market_min"] == 1800000
            assert data["median"] == 2200000
            assert data["market_max"] == 2600000
            assert data["demand"] == "High"
            assert "Spring Boot" in data["insight"]
        finally:
            app.dependency_overrides.pop(get_market_salary_service, None)

    def test_optional_fields_defaults_and_custom_currency(self, client: TestClient, make_token):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        ai_json = (
            '{"currency":"USD","market_min":110000,"median":135000,"market_max":160000,'
            '"demand":"Medium","insight":"Moderate tech demand in US market."}'
        )
        mock_gemini.generate_text.return_value = ai_json

        service = MarketSalaryService(gemini_client=mock_gemini)
        app.dependency_overrides[get_market_salary_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/market-salary",
                json={
                    "role": "Cloud Architect",
                    "currency": "usd",
                },
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            data = resp.json()["data"]
            assert data["available"] is True
            assert data["currency"] == "USD"
            assert data["market_min"] == 110000
            assert data["median"] == 135000
            assert data["market_max"] == 160000
        finally:
            app.dependency_overrides.pop(get_market_salary_service, None)
