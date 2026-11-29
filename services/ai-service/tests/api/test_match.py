"""API integration tests for POST /api/v1/ai/match."""
from __future__ import annotations

import base64
from unittest.mock import AsyncMock, MagicMock, patch

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies.services import get_job_client, get_matching_service
from app.client.gemini_client import GeminiClient
from app.client.job_client import JobClient
from app.exception.exceptions import (
    ExternalServiceException,
    ForbiddenException,
    NotFoundException,
)
from app.main import app
from app.model.job_dto import JobDto
from app.service.matching_service import MatchingService


@pytest.fixture
def mock_job():
    return JobDto(
        id="3fa85f64-5717-4562-b3fc-2c963f66afa6",
        role="Senior Backend Engineer",
        client="Acme Corp",
        skills=["Python", "FastAPI", "PostgreSQL", "Docker"],
        experience_min="3",
        experience_max="6",
    )


@pytest.fixture
def sample_resume_b64():
    text = (
        "John Doe\n"
        "john.doe@example.com | +1 555-987-6543\n"
        "Experience:\n"
        "Backend Developer at GlobalTech\n"
        "Jan 2020 - Present\n"
        "Built microservices with Python and FastAPI. Managed PostgreSQL instances.\n"
    )
    return base64.b64encode(text.encode("utf-8")).decode("utf-8")


class TestMatchApiAuthentication:
    """Verifies security, token verification, and tenant isolation on POST /api/v1/ai/match."""

    def test_missing_token_returns_401(self, client: TestClient, sample_resume_b64):
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": sample_resume_b64, "job_id": "test-job-id"},
        )
        assert resp.status_code == 401
        data = resp.json()
        assert data["status"] == 401
        assert data["error"] == "UNAUTHORIZED"

    def test_expired_token_returns_401(self, client: TestClient, make_token, sample_resume_b64):
        token = make_token(expires_in_seconds=-60)
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": sample_resume_b64, "job_id": "test-job-id"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 401
        assert resp.json()["message"] == "Token has expired."

    def test_invalid_signature_returns_401(
        self, client: TestClient, make_token, wrong_rsa_keypair, sample_resume_b64
    ):
        token = make_token(signing_key=wrong_rsa_keypair)
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": sample_resume_b64, "job_id": "test-job-id"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_tenant_mismatch_returns_403(self, client: TestClient, make_token, sample_resume_b64):
        token = make_token(tenant_id="tenant-alpha")
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": sample_resume_b64, "job_id": "test-job-id"},
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-bravo"},
        )
        assert resp.status_code == 403
        assert resp.json()["error"] == "PERMISSION_DENIED"


class TestMatchApiValidation:
    """Verifies payload validation, base64 decoding, and payload limits on POST /api/v1/ai/match."""

    def test_empty_resume_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": "   ", "job_id": "test-job-id"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422

    def test_invalid_base64_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": "not_valid_base64!!!", "job_id": "test-job-id"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422
        assert "Invalid resume data" in resp.json()["message"]

    def test_oversized_resume_returns_422(self, client: TestClient, make_token):
        token = make_token()
        # One byte over the 10 MB cap: under the body limit, rejected by the decoder.
        oversized = base64.b64encode(b"0" * (10 * 1024 * 1024 + 1)).decode("utf-8")
        resp = client.post(
            "/api/v1/ai/match",
            json={"resume": oversized, "job_id": "test-job-id"},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422
        assert "exceeds maximum allowed size" in resp.json()["message"]


class TestMatchApiJobServiceIntegration:
    """Verifies downstream Job Service error propagation and handling."""

    def test_job_not_found_returns_404(self, client: TestClient, make_token, sample_resume_b64):
        token = make_token()
        mock_client = MagicMock(spec=JobClient)
        mock_client.get_job = AsyncMock(side_effect=NotFoundException("Job requisition 'job-123' not found"))

        app.dependency_overrides[get_job_client] = lambda: mock_client
        try:
            resp = client.post(
                "/api/v1/ai/match",
                json={"resume": sample_resume_b64, "job_id": "job-123"},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 404
            assert "not found" in resp.json()["message"]
        finally:
            app.dependency_overrides.pop(get_job_client, None)

    def test_job_service_unavailable_returns_503(
        self, client: TestClient, make_token, sample_resume_b64
    ):
        token = make_token()
        mock_client = MagicMock(spec=JobClient)
        mock_client.get_job = AsyncMock(
            side_effect=ExternalServiceException("Job Service could not be reached", status_code=503)
        )

        app.dependency_overrides[get_job_client] = lambda: mock_client
        try:
            resp = client.post(
                "/api/v1/ai/match",
                json={"resume": sample_resume_b64, "job_id": "job-123"},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 503
            assert resp.json()["error"] == "SERVICE_UNAVAILABLE"
        finally:
            app.dependency_overrides.pop(get_job_client, None)


class TestMatchApiSuccessContract:
    """Verifies successful match evaluation and complete frontend response contract."""

    def test_successful_match_contract_and_scoring(
        self, client: TestClient, make_token, mock_job, sample_resume_b64
    ):
        token = make_token()
        mock_client = MagicMock(spec=JobClient)
        mock_client.get_job = AsyncMock(return_value=mock_job)

        app.dependency_overrides[get_job_client] = lambda: mock_client
        try:
            resp = client.post(
                "/api/v1/ai/match",
                json={
                    "resume": f"data:application/pdf;base64,{sample_resume_b64}",
                    "job_id": mock_job.id,
                },
                headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": "corr-match-123"},
            )
            assert resp.status_code == 200
            assert resp.headers.get("X-Correlation-Id") == "corr-match-123"

            body = resp.json()
            assert body["status"] == "success"
            data = body["data"]

            # Validate requisition metadata
            assert data["role"] == "Senior Backend Engineer"
            assert data["client"] == "Acme Corp"

            # Validate candidate extraction
            candidate = data["candidate"]
            assert candidate["name"] == "John Doe"
            assert candidate["email"] == "john.doe@example.com"
            assert candidate["phone"] == "+15559876543"
            assert candidate["experience_years"] > 0

            # Validate skill matching
            assert "Python" in data["matched_skills"]
            assert "FastAPI" in data["matched_skills"]
            assert "PostgreSQL" in data["matched_skills"]
            assert "Docker" in data["missing_skills"]
            assert data["required_skills"] == ["Python", "FastAPI", "PostgreSQL", "Docker"]

            # 3 out of 4 skills matched = 75.0%
            assert data["skill_match_percentage"] == 75.0
            # Exp: 2020-2026 >= 3 yrs req -> 100.0%
            assert data["experience_match_percentage"] == 100.0
            # Overall: 75 * 0.6 + 100 * 0.4 = 45 + 40 = 85.0%
            assert data["overall_match_percentage"] == 85.0
            assert data["ai_used"] is False
        finally:
            app.dependency_overrides.pop(get_job_client, None)

    def test_candidate_experience_override(
        self, client: TestClient, make_token, mock_job, sample_resume_b64
    ):
        token = make_token()
        mock_client = MagicMock(spec=JobClient)
        mock_client.get_job = AsyncMock(return_value=mock_job)

        app.dependency_overrides[get_job_client] = lambda: mock_client
        try:
            # Explicit candidate experience of 1.5 years (below 3 yrs min)
            resp = client.post(
                "/api/v1/ai/match",
                json={
                    "resume": sample_resume_b64,
                    "job_id": mock_job.id,
                    "candidate_experience": "1.5",
                },
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            data = resp.json()["data"]

            assert data["candidate"]["experience_years"] == 1.5
            # 1.5 / 3.0 = 50.0%
            assert data["experience_match_percentage"] == 50.0
            # Overall: 75.0 * 0.6 + 50.0 * 0.4 = 45 + 20 = 65.0%
            assert data["overall_match_percentage"] == 65.0
        finally:
            app.dependency_overrides.pop(get_job_client, None)

    def test_gemini_enhancement_path(
        self, client: TestClient, make_token, mock_job, sample_resume_b64
    ):
        token = make_token()
        mock_client = MagicMock(spec=JobClient)
        mock_client.get_job = AsyncMock(return_value=mock_job)

        # Mock Gemini promoting "Docker"
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.skill_match_via_gemini.return_value = ["Docker"]

        matching_svc = MatchingService(gemini_client=mock_gemini)

        app.dependency_overrides[get_job_client] = lambda: mock_client
        app.dependency_overrides[get_matching_service] = lambda: matching_svc
        try:
            resp = client.post(
                "/api/v1/ai/match",
                json={"resume": sample_resume_b64, "job_id": mock_job.id},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            data = resp.json()["data"]

            assert data["ai_used"] is True
            assert "Docker" in data["matched_skills"]
            assert data["missing_skills"] == []
            # 4 out of 4 skills = 100.0%
            assert data["skill_match_percentage"] == 100.0
            assert data["overall_match_percentage"] == 100.0
        finally:
            app.dependency_overrides.pop(get_job_client, None)
            app.dependency_overrides.pop(get_matching_service, None)
