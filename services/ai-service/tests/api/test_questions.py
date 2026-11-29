"""API integration tests for POST /api/v1/ai/questions."""
from __future__ import annotations

import base64
from unittest.mock import MagicMock

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies.services import get_question_service
from app.client.gemini_client import GeminiClient
from app.main import app
from app.service.question_service import QuestionService


@pytest.fixture
def valid_resume_b64() -> str:
    resume_text = (
        "John Doe\n"
        "john.doe@example.com | +1 555-555-5555\n"
        "Experience:\n"
        "Senior Software Engineer\n"
        "Jan 2021 - Present\n"
        "Engineered RESTful microservices with Python, FastAPI, and PostgreSQL.\n"
    )
    return base64.b64encode(resume_text.encode("utf-8")).decode("utf-8")


class TestQuestionsAuthentication:
    """Verifies RSA JWT authentication and tenant isolation for /questions."""

    def test_missing_token_returns_401(self, client: TestClient, valid_resume_b64):
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": valid_resume_b64},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_expired_token_returns_401(self, client: TestClient, make_token, valid_resume_b64):
        expired = make_token(expires_in_seconds=-60)
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": valid_resume_b64},
            cookies={"auth_access": expired},
        )
        assert resp.status_code == 401
        assert resp.json()["message"] == "Token has expired."

    def test_invalid_signature_returns_401(
        self, client: TestClient, make_token, wrong_rsa_keypair, valid_resume_b64
    ):
        tampered = make_token(signing_key=wrong_rsa_keypair)
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": valid_resume_b64},
            cookies={"auth_access": tampered},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_tenant_mismatch_returns_403(self, client: TestClient, make_token, valid_resume_b64):
        token = make_token(tenant_id="tenant-alpha")
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": valid_resume_b64},
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-beta"},
        )
        assert resp.status_code == 403
        assert resp.json()["error"] == "PERMISSION_DENIED"


class TestQuestionsValidation:
    """Verifies request schema validation, base64 constraints, and size limits."""

    def test_missing_resume_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/questions",
            json={"recruiter_prompt": "Generate questions"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422

    def test_invalid_base64_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": "this-is-not-valid-base64-content!@#$%^"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422
        assert resp.json()["error"] == "VALIDATION_FAILED"
        assert "Invalid resume data" in resp.json()["message"]

    def test_exceeding_max_payload_size_returns_422(self, client: TestClient, make_token):
        token = make_token()
        # One byte over the 10 MB cap: under the body limit, rejected by the decoder.
        huge_bytes = b"X" * (10 * 1024 * 1024 + 1)
        huge_b64 = base64.b64encode(huge_bytes).decode("utf-8")
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": huge_b64},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422
        assert resp.json()["error"] == "VALIDATION_FAILED"
        assert "10 MB" in resp.json()["message"]


class TestQuestionsExecution:
    """Verifies end-to-end question generation, degradation paths, and contract compatibility."""

    def test_empty_resume_returns_no_text_message(self, client: TestClient, make_token):
        token = make_token()
        empty_b64 = base64.b64encode(b"").decode("utf-8")
        resp = client.post(
            "/api/v1/ai/questions",
            json={"resume": empty_b64},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 200
        data = resp.json()["data"]
        assert data["sections"] == []
        assert data["message"] == "No text found in resume"

    def test_unconfigured_ai_returns_unconfigured_message(
        self, client: TestClient, make_token, valid_resume_b64
    ):
        token = make_token()
        unconfigured_svc = QuestionService(gemini_client=GeminiClient(api_key=""))
        app.dependency_overrides[get_question_service] = lambda: unconfigured_svc

        try:
            resp = client.post(
                "/api/v1/ai/questions",
                json={"resume": valid_resume_b64},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] == "AI is not configured (set GEMINI_API_KEY)."
            assert body["data"]["available"] is False
            assert body["data"]["sections"] == []
            assert body["data"]["message"] == "AI is not configured (set GEMINI_API_KEY)."
        finally:
            app.dependency_overrides.pop(get_question_service, None)

    def test_empty_ai_response_or_failure_returns_empty_response_message(
        self, client: TestClient, make_token, valid_resume_b64
    ):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = ""  # Simulates API failure / timeout / empty

        service = QuestionService(gemini_client=mock_gemini)
        app.dependency_overrides[get_question_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/questions",
                json={"resume": valid_resume_b64, "recruiter_prompt": "Custom prompt"},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] == "Empty response from AI."
            assert body["data"]["available"] is True
            assert body["data"]["sections"] == []
            assert body["data"]["message"] == "Empty response from AI."
        finally:
            app.dependency_overrides.pop(get_question_service, None)

    def test_successful_generation_with_custom_prompt(
        self, client: TestClient, make_token, valid_resume_b64
    ):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        sample_markdown = (
            "Python Architecture:\n"
            "**FastAPI**\n"
            "How does ASGI differ from WSGI?\n"
            "What are the benefits of Pydantic v2?\n"
            "**Databases**\n"
            "Explain connection pooling in SQLAlchemy.\n"
        )
        mock_gemini.generate_text.return_value = sample_markdown

        service = QuestionService(gemini_client=mock_gemini)
        app.dependency_overrides[get_question_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/questions",
                json={
                    "resume": f"data:application/pdf;base64,{valid_resume_b64}",
                    "recruiter_prompt": "Ask hard questions on FastAPI and SQL",
                },
                cookies={"auth_access": token},
                headers={"X-Correlation-Id": "corr-q-123"},
            )
            assert resp.status_code == 200
            assert resp.headers.get("X-Correlation-Id") == "corr-q-123"

            body = resp.json()
            assert body["status"] == "success"
            assert body["message"] is None
            data = body["data"]
            assert data["available"] is True
            assert len(data["sections"]) == 1
            section = data["sections"][0]
            assert section["heading"] == "Python Architecture"
            assert "FastAPI" in section["questions"]
            assert len(section["questions"]["FastAPI"]) == 2
            assert "Databases" in section["questions"]
            assert data["raw"] == sample_markdown

            # Confirm prompt included custom recruiter prompt
            prompt_called = mock_gemini.generate_text.call_args[0][0]
            assert prompt_called.startswith("Ask hard questions on FastAPI and SQL\n\nJohn Doe")
        finally:
            app.dependency_overrides.pop(get_question_service, None)

    def test_default_prompt_applied_when_omitted(
        self, client: TestClient, make_token, valid_resume_b64
    ):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = "Python:\n**Core**\nWhat is GIL?\n"

        service = QuestionService(gemini_client=mock_gemini)
        app.dependency_overrides[get_question_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/questions",
                json={"resume": valid_resume_b64},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            prompt_called = mock_gemini.generate_text.call_args[0][0]
            assert prompt_called.startswith(
                "Generate technical interview questions grouped by topic for this candidate.\n\nJohn Doe"
            )
        finally:
            app.dependency_overrides.pop(get_question_service, None)

    def test_successful_json_generation_for_frontend_qa_contract(
        self, client: TestClient, make_token, valid_resume_b64
    ):
        token = make_token()
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        json_output = (
            '[{"topic":"Python Backend","qa":['
            '{"q":"What is FastAPI dependency injection?","a":"A declarative system for reusable dependencies."},'
            '{"q":"What is GIL?","a":"A mutex preventing simultaneous thread bytecode execution."}'
            ']}]'
        )
        mock_gemini.generate_text.return_value = json_output

        service = QuestionService(gemini_client=mock_gemini)
        app.dependency_overrides[get_question_service] = lambda: service

        try:
            resp = client.post(
                "/api/v1/ai/questions",
                json={
                    "resume": valid_resume_b64,
                    "recruiter_prompt": "Return JSON",
                },
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            data = resp.json()["data"]
            assert data["available"] is True
            assert data["sections"] == []
            assert data["raw"] == json_output
        finally:
            app.dependency_overrides.pop(get_question_service, None)
