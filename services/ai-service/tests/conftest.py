"""Pytest configuration and test fixtures for ai-service."""
from __future__ import annotations

import os

# app.main builds its module-level app at import time; the auth-test routes the
# tests use exist only in a named development/test environment.
os.environ.setdefault("APP_ENV", "test")

import time
from typing import Any, Dict, Generator, Optional, Set

import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa
from fastapi.testclient import TestClient

from app.api.dependencies.services import (
    get_gemini_client,
    get_market_salary_service,
    get_matching_service,
    get_question_service,
)
from app.client.gemini_client import GeminiClient
from app.config.settings import Settings, get_settings
from app.core.rate_limit import get_rate_limiter
from app.main import app
from app.service.market_salary_service import MarketSalaryService
from app.service.matching_service import MatchingService
from app.service.question_service import QuestionService


# Staff authorities a recruiter token carries unless a test names its own.
DEFAULT_TEST_PERMISSIONS = ("candidate.view", "candidate.screen")


@pytest.fixture(autouse=True)
def reset_ai_rate_limiter() -> Generator[None, None, None]:
    """Each test starts with an empty AI request budget."""
    get_rate_limiter().reset()
    yield
    get_rate_limiter().reset()


@pytest.fixture(scope="session")
def test_rsa_keypair():
    """Generates an in-memory RSA keypair for testing."""
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    public_key = private_key.public_key()

    priv_pem = private_key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    ).decode("utf-8")

    pub_pem = public_key.public_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PublicFormat.SubjectPublicKeyInfo,
    ).decode("utf-8")

    return priv_pem, pub_pem


@pytest.fixture(scope="session")
def wrong_rsa_keypair():
    """Generates a separate RSA keypair to test invalid signature rejections."""
    private_key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    priv_pem = private_key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    ).decode("utf-8")
    return priv_pem


@pytest.fixture
def test_settings(test_rsa_keypair) -> Settings:
    """Settings instance configured with the session test public key."""
    _, pub_pem = test_rsa_keypair
    return Settings(
        SERVER_HOST="127.0.0.1",
        SERVER_PORT=8088,
        APP_ENV="test",
        DEBUG=True,
        AUTH_JWT_PUBLIC_KEY=pub_pem,
        GEMINI_API_KEY="",
    )


@pytest.fixture
def client(test_settings) -> Generator[TestClient, None, None]:
    """TestClient with overridden settings pointing to the test public key and inert Gemini client."""
    inert_gemini = GeminiClient(api_key="")
    get_gemini_client.cache_clear()
    app.dependency_overrides[get_settings] = lambda: test_settings
    app.dependency_overrides[get_gemini_client] = lambda: inert_gemini
    app.dependency_overrides[get_matching_service] = lambda: MatchingService(gemini_client=inert_gemini)
    app.dependency_overrides[get_question_service] = lambda: QuestionService(gemini_client=inert_gemini)
    app.dependency_overrides[get_market_salary_service] = lambda: MarketSalaryService(gemini_client=inert_gemini)
    with TestClient(app) as test_client:
        yield test_client
    app.dependency_overrides.clear()
    get_gemini_client.cache_clear()


@pytest.fixture
def make_token(test_rsa_keypair):
    """Factory fixture for minting customized RS256 access tokens."""
    default_priv_pem, _ = test_rsa_keypair

    def _mint(
        user_id: int = 42,
        username: str = "testrecruiter",
        user_type: str = "RECRUITER",
        tenant_id: str = "tenant-test-01",
        permissions: Optional[Set[str] | list[str]] = None,
        token_type: str = "access",
        expires_in_seconds: int = 3600,
        custom_claims: Optional[Dict[str, Any]] = None,
        signing_key: Optional[str] = None,
        algorithm: str = "RS256",
    ) -> str:
        now = int(time.time())
        claims = {
            "sub": str(user_id),
            "type": token_type,
            "username": username,
            "userType": user_type,
            "tenantId": tenant_id,
            "permissions": list(DEFAULT_TEST_PERMISSIONS if permissions is None else permissions),
            "iat": now,
            "exp": now + expires_in_seconds,
        }
        if custom_claims:
            claims.update(custom_claims)

        key = signing_key or default_priv_pem
        return jwt.encode(claims, key, algorithm=algorithm)

    return _mint
