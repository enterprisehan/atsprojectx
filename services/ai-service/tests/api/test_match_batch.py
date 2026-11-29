"""API integration tests for POST /api/v1/ai/match-batch."""
from __future__ import annotations

import base64
from unittest.mock import AsyncMock, MagicMock

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies.services import (
    get_candidate_client,
    get_job_client,
    get_matching_service,
)
from app.client.candidate_client import CandidateClient
from app.client.gemini_client import GeminiClient
from app.client.job_client import JobClient
from app.exception.exceptions import (
    ExternalServiceException,
    NotFoundException,
)
from app.main import app
from app.model.candidate_dto import CandidateDto
from app.model.job_dto import JobDto
from app.service.matching_service import MatchingService


@pytest.fixture
def mock_batch_job():
    return JobDto(
        id="3fa85f64-5717-4562-b3fc-2c963f66afa6",
        role="Senior Backend Engineer",
        client="Acme Corp",
        location="Bengaluru",
        skills=["Python", "FastAPI", "PostgreSQL", "Docker"],
        experience_min="3",
        experience_max="6",
    )


@pytest.fixture
def resume_candidate_a():
    text = (
        "Alice Johnson\n"
        "alice@example.com | +1 555-010-0001\n"
        "Experience:\n"
        "Senior Developer at TechCorp\n"
        "Jan 2020 - Present\n"
        "Mastered Python, FastAPI, and PostgreSQL. Deployed containers using Docker.\n"
    )
    return text.encode("utf-8")


@pytest.fixture
def resume_candidate_b():
    text = (
        "Bob Smith\n"
        "bob@example.com | +1 555-020-0002\n"
        "Experience:\n"
        "Junior Developer at SoftCorp\n"
        "Jan 2022 - Present\n"
        "Developed web applications using Python.\n"
    )
    return text.encode("utf-8")


class TestMatchBatchAuthentication:
    """Verifies security, token verification, and tenant isolation on POST /api/v1/ai/match-batch."""

    def test_missing_token_returns_401(self, client: TestClient):
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": [101]},
        )
        assert resp.status_code == 401
        data = resp.json()
        assert data["status"] == 401
        assert data["error"] == "UNAUTHORIZED"

    def test_expired_token_returns_401(self, client: TestClient, make_token):
        token = make_token(expires_in_seconds=-60)
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": [101]},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 401
        assert resp.json()["message"] == "Token has expired."

    def test_invalid_signature_returns_401(
        self, client: TestClient, make_token, wrong_rsa_keypair
    ):
        token = make_token(signing_key=wrong_rsa_keypair)
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": [101]},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 401
        assert resp.json()["error"] == "UNAUTHORIZED"

    def test_tenant_mismatch_returns_403(self, client: TestClient, make_token):
        token = make_token(tenant_id="tenant-alpha")
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": [101]},
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-bravo"},
        )
        assert resp.status_code == 403
        assert resp.json()["error"] == "PERMISSION_DENIED"


class TestMatchBatchValidation:
    """Verifies input validation, candidate_ids length boundaries, and deduplication."""

    def test_empty_candidate_ids_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": []},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422

    def test_exceeding_max_batch_size_returns_422(self, client: TestClient, make_token):
        token = make_token()
        # 26 candidates exceeds max 25
        too_many = list(range(1, 27))
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "job-1", "candidate_ids": too_many},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422

    def test_empty_job_id_returns_422(self, client: TestClient, make_token):
        token = make_token()
        resp = client.post(
            "/api/v1/ai/match-batch",
            json={"job_id": "   ", "candidate_ids": [101]},
            cookies={"auth_access": token},
        )
        assert resp.status_code == 422


class TestMatchBatchDownstreamErrorHandling:
    """Verifies Job Service and Candidate Service error handling and status code propagation."""

    def test_job_not_found_returns_404(self, client: TestClient, make_token):
        token = make_token()
        mock_job_client = MagicMock(spec=JobClient)
        mock_job_client.get_job = AsyncMock(
            side_effect=NotFoundException("Job requisition 'job-404' not found")
        )

        app.dependency_overrides[get_job_client] = lambda: mock_job_client
        try:
            resp = client.post(
                "/api/v1/ai/match-batch",
                json={"job_id": "job-404", "candidate_ids": [101]},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 404
            assert "not found" in resp.json()["message"]
        finally:
            app.dependency_overrides.pop(get_job_client, None)

    def test_job_service_unavailable_returns_503(self, client: TestClient, make_token):
        token = make_token()
        mock_job_client = MagicMock(spec=JobClient)
        mock_job_client.get_job = AsyncMock(
            side_effect=ExternalServiceException("Job Service could not be reached", status_code=503)
        )

        app.dependency_overrides[get_job_client] = lambda: mock_job_client
        try:
            resp = client.post(
                "/api/v1/ai/match-batch",
                json={"job_id": "job-1", "candidate_ids": [101]},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 503
            assert resp.json()["error"] == "SERVICE_UNAVAILABLE"
        finally:
            app.dependency_overrides.pop(get_job_client, None)

    def test_candidate_not_found_returns_404(
        self, client: TestClient, make_token, mock_batch_job
    ):
        token = make_token()
        mock_job_client = MagicMock(spec=JobClient)
        mock_job_client.get_job = AsyncMock(return_value=mock_batch_job)

        mock_candidate_client = MagicMock(spec=CandidateClient)
        mock_candidate_client.get_candidate_with_resume = AsyncMock(
            side_effect=NotFoundException("Candidate '999' not found")
        )

        app.dependency_overrides[get_job_client] = lambda: mock_job_client
        app.dependency_overrides[get_candidate_client] = lambda: mock_candidate_client
        try:
            resp = client.post(
                "/api/v1/ai/match-batch",
                json={"job_id": mock_batch_job.id, "candidate_ids": [999]},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 404
            assert "999" in resp.json()["message"]
        finally:
            app.dependency_overrides.pop(get_job_client, None)
            app.dependency_overrides.pop(get_candidate_client, None)


class TestMatchBatchExecutionAndRanking:
    """Verifies end-to-end batch screening, ranking by fit score, and partial-failure handling."""

    def test_batch_matching_scores_ranks_and_skips_correctly(
        self,
        client: TestClient,
        make_token,
        mock_batch_job,
        resume_candidate_a,
        resume_candidate_b,
    ):
        token = make_token()
        mock_job_client = MagicMock(spec=JobClient)
        mock_job_client.get_job = AsyncMock(return_value=mock_batch_job)

        # 3 candidates:
        # 101: Alice (high match - Python, FastAPI, PostgreSQL, Docker)
        # 102: Bob (lower match - Python only)
        # 103: Charlie (no resume on file -> skipped)
        # 104: David (empty resume -> text extraction error -> skipped)
        candidates = {
            101: CandidateDto(
                id=101,
                name="Alice Johnson",
                email="alice@example.com",
                status="ACTIVE",
                recruiter="recruiter1",
                experience="4.0",
                resume_present=True,
                resume_bytes=resume_candidate_a,
            ),
            102: CandidateDto(
                id=102,
                name="Bob Smith",
                email="bob@example.com",
                status="SCREENING",
                recruiter="recruiter2",
                experience="2.0",
                resume_present=True,
                resume_bytes=resume_candidate_b,
            ),
            103: CandidateDto(
                id=103,
                name="Charlie Brown",
                email="charlie@example.com",
                status="NEW",
                recruiter=None,
                management="mgmt_user",
                experience="3.0",
                resume_present=False,
                resume_bytes=None,
            ),
            104: CandidateDto(
                id=104,
                name="David Clark",
                email="david@example.com",
                status="ACTIVE",
                recruiter="recruiter1",
                experience="5.0",
                resume_present=True,
                resume_bytes=b"",  # Empty file -> extraction error
            ),
        }

        def fake_get_candidate(candidate_id: int, **kwargs):
            return candidates[candidate_id]

        mock_candidate_client = MagicMock(spec=CandidateClient)
        mock_candidate_client.get_candidate_with_resume = AsyncMock(side_effect=fake_get_candidate)


        app.dependency_overrides[get_job_client] = lambda: mock_job_client
        app.dependency_overrides[get_candidate_client] = lambda: mock_candidate_client
        try:
            # Note duplicate ID 101 in request to test de-duplication preserving order
            resp = client.post(
                "/api/v1/ai/match-batch",
                json={
                    "job_id": mock_batch_job.id,
                    "candidate_ids": [102, 101, 103, 104, 101],
                },
                headers={
                    "Authorization": f"Bearer {token}",
                    "X-Correlation-Id": "batch-corr-999",
                },
            )
            assert resp.status_code == 200
            assert resp.headers.get("X-Correlation-Id") == "batch-corr-999"

            data = resp.json()["data"]

            # 1. Job details verification
            assert data["job"]["id"] == mock_batch_job.id
            assert data["job"]["role"] == "Senior Backend Engineer"
            assert data["job"]["client"] == "Acme Corp"
            assert data["job"]["location"] == "Bengaluru"
            assert data["job"]["skills"] == ["Python", "FastAPI", "PostgreSQL", "Docker"]
            assert data["job"]["experience_min"] == "3"
            assert data["job"]["experience_max"] == "6"

            # 2. Results verification (ranked descending)
            results = data["results"]
            assert len(results) == 2

            # Alice should be ranked #1
            top = results[0]
            assert top["candidate_id"] == 101
            assert top["name"] == "Alice Johnson"
            assert top["email"] == "alice@example.com"
            assert top["status"] == "ACTIVE"
            assert top["recruiter"] == "recruiter1"
            assert top["overall_match_percentage"] == 100.0
            assert top["skill_match_percentage"] == 100.0
            assert top["experience_match_percentage"] == 100.0

            # Bob should be ranked #2
            second = results[1]
            assert second["candidate_id"] == 102
            assert second["name"] == "Bob Smith"
            assert second["overall_match_percentage"] < top["overall_match_percentage"]

            # 3. Skipped verification
            skipped = data["skipped"]
            assert len(skipped) == 2

            # Charlie: no resume on file
            assert skipped[0]["candidate_id"] == 103
            assert skipped[0]["name"] == "Charlie Brown"
            assert skipped[0]["reason"] == "No résumé on file"

            # David: empty resume -> text extraction failure
            assert skipped[1]["candidate_id"] == 104
            assert skipped[1]["name"] == "David Clark"
            assert skipped[1]["reason"] == "No text found in resume"

            assert data["ai_used"] is False
        finally:
            app.dependency_overrides.pop(get_job_client, None)
            app.dependency_overrides.pop(get_candidate_client, None)

    def test_batch_matching_with_gemini_promotion(
        self,
        client: TestClient,
        make_token,
        mock_batch_job,
        resume_candidate_b,
    ):
        token = make_token()
        mock_job_client = MagicMock(spec=JobClient)
        mock_job_client.get_job = AsyncMock(return_value=mock_batch_job)

        candidate = CandidateDto(
            id=102,
            name="Bob Smith",
            email="bob@example.com",
            status="SCREENING",
            recruiter="recruiter2",
            experience="2.0",
            resume_present=True,
            resume_bytes=resume_candidate_b,
        )

        mock_candidate_client = MagicMock(spec=CandidateClient)
        mock_candidate_client.get_candidate_with_resume = AsyncMock(return_value=candidate)

        # Mock Gemini promoting "FastAPI" for Bob
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.skill_match_via_gemini.return_value = ["FastAPI"]

        matching_svc = MatchingService(gemini_client=mock_gemini)

        app.dependency_overrides[get_job_client] = lambda: mock_job_client
        app.dependency_overrides[get_candidate_client] = lambda: mock_candidate_client
        app.dependency_overrides[get_matching_service] = lambda: matching_svc
        try:
            resp = client.post(
                "/api/v1/ai/match-batch",
                json={"job_id": mock_batch_job.id, "candidate_ids": [102]},
                cookies={"auth_access": token},
            )
            assert resp.status_code == 200
            data = resp.json()["data"]

            assert data["ai_used"] is True
            scored = data["results"][0]
            assert "FastAPI" in scored["matched_skills"]
            assert scored["ai_used"] is True
        finally:
            app.dependency_overrides.pop(get_job_client, None)
            app.dependency_overrides.pop(get_candidate_client, None)
            app.dependency_overrides.pop(get_matching_service, None)
