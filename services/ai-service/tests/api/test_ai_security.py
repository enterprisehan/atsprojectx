"""Authorization and rate-limit regression tests for /api/v1/ai/**.

Permission sets mirror the legacy backend_python/app/api/v1/ai.py guards.
"""
from __future__ import annotations

import base64
from unittest.mock import AsyncMock, MagicMock

import pytest
from fastapi.testclient import TestClient

from app.api.dependencies.services import get_candidate_client, get_job_client
from app.config.settings import Settings, get_settings
from app.exception.exceptions import NotFoundException
from app.main import app

TEXT_RESUME_B64 = base64.b64encode(
    b"Jane Doe\njane.doe@example.com\n+91 98765 43210\nSkills: Python, SQL, Docker\n"
).decode("ascii")

# (path, body, permissions that must each be sufficient on their own)
ENDPOINTS = [
    ("/api/v1/ai/parse-resume", {"resume": TEXT_RESUME_B64},
     ["candidate.create", "candidate.edit", "candidate.screen", "candidate.view"]),
    ("/api/v1/ai/match", {"resume": TEXT_RESUME_B64, "job_id": "job-1"},
     ["candidate.screen", "candidate.view"]),
    ("/api/v1/ai/match-batch", {"job_id": "job-1", "candidate_ids": [1]},
     ["candidate.screen", "candidate.view"]),
    ("/api/v1/ai/questions", {"resume": TEXT_RESUME_B64},
     ["candidate.screen", "interview.schedule", "candidate.view"]),
    ("/api/v1/ai/market-salary", {"role": "Backend Engineer", "currency": "INR"},
     ["candidate.screen", "candidate.view", "offer.manage"]),
]

# Permissions a token can hold that grant none of the AI endpoints.
UNRELATED_PERMISSIONS = ["job.view", "job.manage", "candidate.delete", "ratecard.manage", "audit.view"]


@pytest.fixture
def downstream_not_found():
    """Job/candidate lookups answer 404, so an authorized call ends in 404, not 403."""
    job_client = MagicMock()
    job_client.get_job = AsyncMock(side_effect=NotFoundException("Job requisition 'job-1' not found"))
    candidate_client = MagicMock()
    candidate_client.get_candidate_with_resume = AsyncMock(
        side_effect=NotFoundException("Candidate '1' not found")
    )
    app.dependency_overrides[get_job_client] = lambda: job_client
    app.dependency_overrides[get_candidate_client] = lambda: candidate_client
    yield job_client
    app.dependency_overrides.pop(get_job_client, None)
    app.dependency_overrides.pop(get_candidate_client, None)


def _limit_settings(base: Settings, requests: int, window: int = 60) -> Settings:
    return base.model_copy(update={"ai_rate_limit_requests": requests, "ai_rate_limit_window_seconds": window})


class TestAiEndpointAuthorization:
    @pytest.mark.parametrize("path,body,_allowed", ENDPOINTS, ids=[e[0] for e in ENDPOINTS])
    def test_token_without_permissions_is_forbidden(self, client: TestClient, make_token, path, body, _allowed):
        resp = client.post(path, json=body, cookies={"auth_access": make_token(permissions=[])})
        assert resp.status_code == 403
        assert resp.json()["error"] == "PERMISSION_DENIED"

    @pytest.mark.parametrize("path,body,_allowed", ENDPOINTS, ids=[e[0] for e in ENDPOINTS])
    def test_unrelated_permissions_are_forbidden(self, client: TestClient, make_token, path, body, _allowed):
        token = make_token(permissions=UNRELATED_PERMISSIONS)
        resp = client.post(path, json=body, cookies={"auth_access": token})
        assert resp.status_code == 403

    @pytest.mark.parametrize("path,body,_allowed", ENDPOINTS, ids=[e[0] for e in ENDPOINTS])
    def test_candidate_portal_user_is_forbidden(self, client: TestClient, make_token, path, body, _allowed):
        token = make_token(user_type="CANDIDATE", permissions=[], custom_claims={"candidateId": 7})
        resp = client.post(path, json=body, cookies={"auth_access": token})
        assert resp.status_code == 403

    @pytest.mark.parametrize("path,body,_allowed", ENDPOINTS, ids=[e[0] for e in ENDPOINTS])
    def test_admin_role_name_alone_does_not_bypass(self, client: TestClient, make_token, path, body, _allowed):
        token = make_token(user_type="ADMIN", permissions=[])
        resp = client.post(path, json=body, cookies={"auth_access": token})
        assert resp.status_code == 403

    @pytest.mark.parametrize(
        "path,body,permission",
        [(path, body, perm) for path, body, allowed in ENDPOINTS for perm in allowed],
    )
    def test_each_legacy_permission_is_sufficient(
        self, client: TestClient, make_token, downstream_not_found, path, body, permission
    ):
        resp = client.post(path, json=body, cookies={"auth_access": make_token(permissions=[permission])})
        assert resp.status_code not in (401, 403), resp.json()

    def test_missing_token_is_401_not_403(self, client: TestClient):
        resp = client.post("/api/v1/ai/parse-resume", json={"resume": TEXT_RESUME_B64})
        assert resp.status_code == 401


class TestAiRateLimit:
    def test_budget_exhaustion_returns_429_with_retry_after(self, client: TestClient, make_token, test_settings):
        app.dependency_overrides[get_settings] = lambda: _limit_settings(test_settings, 2)
        token = make_token()
        body = {"role": "Backend Engineer", "currency": "INR"}
        for _ in range(2):
            assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": token}).status_code == 200
        resp = client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": token})
        assert resp.status_code == 429
        assert resp.json()["error"] == "TOO_MANY_REQUESTS"
        assert 1 <= int(resp.headers["Retry-After"]) <= 60

    def test_budget_is_per_user_tenant_and_endpoint(self, client: TestClient, make_token, test_settings):
        app.dependency_overrides[get_settings] = lambda: _limit_settings(test_settings, 1)
        body = {"role": "Backend Engineer", "currency": "INR"}
        first = make_token(user_id=1, tenant_id="tenant-a")
        assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": first}).status_code == 200
        assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": first}).status_code == 429
        # Another user, the same user id in another tenant, and another endpoint are unaffected.
        other_user = make_token(user_id=2, tenant_id="tenant-a")
        other_tenant = make_token(user_id=1, tenant_id="tenant-b")
        assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": other_user}).status_code == 200
        assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": other_tenant}).status_code == 200
        resp = client.post("/api/v1/ai/parse-resume", json={"resume": TEXT_RESUME_B64}, cookies={"auth_access": first})
        assert resp.status_code != 429

    def test_rejected_callers_do_not_consume_budget(self, client: TestClient, make_token, test_settings):
        app.dependency_overrides[get_settings] = lambda: _limit_settings(test_settings, 1)
        body = {"role": "Backend Engineer", "currency": "INR"}
        forbidden = make_token(user_id=5, permissions=[])
        for _ in range(3):
            assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": forbidden}).status_code == 403
        for _ in range(3):
            assert client.post("/api/v1/ai/market-salary", json=body).status_code == 401
        allowed = make_token(user_id=5)
        assert client.post("/api/v1/ai/market-salary", json=body, cookies={"auth_access": allowed}).status_code == 200

    def test_default_budget_matches_legacy(self):
        settings = Settings()
        assert settings.ai_rate_limit_requests == 20
        assert settings.ai_rate_limit_window_seconds == 60


class TestCors:
    def test_no_cors_headers_by_default(self, client: TestClient):
        resp = client.options(
            "/api/v1/ai/parse-resume",
            headers={"Origin": "https://evil.example", "Access-Control-Request-Method": "POST"},
        )
        assert "access-control-allow-origin" not in resp.headers
        resp = client.get("/health", headers={"Origin": "https://evil.example"})
        assert "access-control-allow-origin" not in resp.headers

    def test_wildcard_origin_is_rejected(self):
        with pytest.raises(ValueError):
            Settings(AI_CORS_ALLOWED_ORIGINS="*").cors_allowed_origin_list()

    def test_explicit_origins_are_parsed(self):
        settings = Settings(AI_CORS_ALLOWED_ORIGINS=" http://localhost:5173 , https://app.example ")
        assert settings.cors_allowed_origin_list() == ["http://localhost:5173", "https://app.example"]
