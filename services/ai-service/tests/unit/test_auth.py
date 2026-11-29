"""Focused security and authentication unit tests for RSA JWT validation (RS256, RS384, RS512)."""
from __future__ import annotations

import jwt
from fastapi.testclient import TestClient

from app.config.settings import Settings
from app.main import create_application


class TestJwtAuthenticationSuccess:
    def test_valid_rs512_token_accepted(self, client: TestClient, make_token) -> None:
        """Verifies that an RS512 JWT (Auth Service standard) is accepted and parsed correctly."""
        token = make_token(
            user_id=101,
            username="john.recruiter",
            user_type="RECRUITER",
            tenant_id="tenant-acme",
            permissions=["candidate.view", "job.view"],
            algorithm="RS512",
        )
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token})
        assert response.status_code == 200
        data = response.json()["data"]
        assert data["user_id"] == 101
        assert data["username"] == "john.recruiter"
        assert data["user_type"] == "RECRUITER"
        assert data["tenant_id"] == "tenant-acme"
        assert data["permissions"] == ["candidate.view", "job.view"]

    def test_valid_rs384_token_accepted(self, client: TestClient, make_token) -> None:
        """Verifies that an RS384 JWT is accepted."""
        token = make_token(
            user_id=103,
            username="jane.lead",
            user_type="HIRING_MANAGER",
            tenant_id="tenant-acme",
            algorithm="RS384",
        )
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token})
        assert response.status_code == 200
        assert response.json()["data"]["user_id"] == 103

    def test_valid_rs256_token_in_cookie_accepted(self, client: TestClient, make_token) -> None:
        """Verifies that a valid RS256 JWT in the auth_access cookie authenticates the user."""
        token = make_token(
            user_id=101,
            username="john.recruiter",
            user_type="RECRUITER",
            tenant_id="tenant-acme",
            permissions=["candidate.view", "job.view"],
            algorithm="RS256",
        )
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token})
        assert response.status_code == 200
        data = response.json()["data"]
        assert data["user_id"] == 101
        assert data["username"] == "john.recruiter"
        assert data["user_type"] == "RECRUITER"
        assert data["tenant_id"] == "tenant-acme"
        assert data["permissions"] == ["candidate.view", "job.view"]

    def test_valid_token_in_authorization_header_accepted(self, client: TestClient, make_token) -> None:
        """Verifies that a valid RSA JWT in Authorization: Bearer <token> is accepted."""
        token = make_token(
            user_id=102,
            username="sarah.admin",
            user_type="ADMIN",
            tenant_id="tenant-globex",
            permissions=["candidate.create", "job.manage"],
            algorithm="RS512",
        )
        response = client.get(
            "/api/v1/auth-test/me",
            headers={"Authorization": f"Bearer {token}"},
        )
        assert response.status_code == 200
        data = response.json()["data"]
        assert data["user_id"] == 102
        assert data["username"] == "sarah.admin"
        assert data["tenant_id"] == "tenant-globex"
        assert data["permissions"] == ["candidate.create", "job.manage"]

    def test_cookie_takes_precedence_over_header(self, client: TestClient, make_token) -> None:
        """Verifies that HttpOnly auth_access cookie is prioritized over Bearer header."""
        cookie_token = make_token(user_id=201, username="cookie_user", tenant_id="t1", algorithm="RS512")
        header_token = make_token(user_id=202, username="header_user", tenant_id="t2", algorithm="RS256")

        response = client.get(
            "/api/v1/auth-test/me",
            cookies={"auth_access": cookie_token},
            headers={"Authorization": f"Bearer {header_token}"},
        )
        assert response.status_code == 200
        assert response.json()["data"]["user_id"] == 201


class TestJwtAuthenticationRejections:
    def test_missing_token_returns_401(self, client: TestClient) -> None:
        """Verifies that an unauthenticated request receives 401 UNAUTHORIZED."""
        response = client.get("/api/v1/auth-test/me")
        assert response.status_code == 401
        body = response.json()
        assert body["error"] == "UNAUTHORIZED"
        assert body["message"] == "Missing authentication token."
        assert body["status"] == 401
        assert "timestamp" in body

    def test_malformed_token_returns_401(self, client: TestClient) -> None:
        """Verifies that a garbage or unparseable token receives 401 UNAUTHORIZED."""
        response = client.get(
            "/api/v1/auth-test/me",
            headers={"Authorization": "Bearer not-a-valid-jwt-token"},
        )
        assert response.status_code == 401
        body = response.json()
        assert body["error"] == "UNAUTHORIZED"
        assert body["message"] == "Invalid authentication token."

    def test_invalid_signature_returns_401(self, client: TestClient, make_token, wrong_rsa_keypair) -> None:
        """Verifies that a token signed with an untrusted private key is rejected with 401."""
        tampered_token = make_token(user_id=99, signing_key=wrong_rsa_keypair, algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": tampered_token})
        assert response.status_code == 401
        body = response.json()
        assert body["error"] == "UNAUTHORIZED"
        assert body["message"] == "Invalid authentication token."

    def test_expired_rs512_token_returns_401(self, client: TestClient, make_token) -> None:
        """Verifies that an expired RS512 token is rejected with 401 and descriptive message."""
        expired_token = make_token(expires_in_seconds=-3600, algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": expired_token})
        assert response.status_code == 401
        body = response.json()
        assert body["error"] == "UNAUTHORIZED"
        assert body["message"] == "Token has expired."

    def test_refresh_token_type_rejected(self, client: TestClient, make_token) -> None:
        """Verifies that a refresh token is rejected for API access with 401."""
        refresh_token = make_token(token_type="refresh", algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": refresh_token})
        assert response.status_code == 401
        body = response.json()
        assert body["error"] == "UNAUTHORIZED"
        assert body["message"] == "Invalid token type."

    def test_unsupported_algorithm_hs256_rejected(self, client: TestClient) -> None:
        """Verifies that tokens signed with symmetric algorithms like HS256 are strictly rejected."""
        claims = {
            "sub": "42",
            "type": "access",
            "username": "attacker",
            "userType": "RECRUITER",
            "tenantId": "default",
            "exp": 2000000000,
        }
        hs_token = jwt.encode(claims, "symmetric-secret-key", algorithm="HS256")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": hs_token})
        assert response.status_code == 401
        assert response.json()["error"] == "UNAUTHORIZED"
        assert response.json()["message"] == "Invalid authentication token."

    def test_missing_exp_claim_rejected(self, client: TestClient, test_rsa_keypair) -> None:
        """Verifies that a token lacking an 'exp' claim is rejected."""
        priv_pem, _ = test_rsa_keypair
        claims_without_exp = {
            "sub": "42",
            "type": "access",
            "username": "user_no_exp",
            "userType": "RECRUITER",
            "tenantId": "default",
        }
        token_no_exp = jwt.encode(claims_without_exp, priv_pem, algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token_no_exp})
        assert response.status_code == 401
        assert response.json()["error"] == "UNAUTHORIZED"

    def test_missing_sub_claim_rejected(self, client: TestClient, test_rsa_keypair) -> None:
        """Verifies that a token without subject (user ID) is rejected with 401."""
        priv_pem, _ = test_rsa_keypair
        claims_without_sub = {
            "type": "access",
            "username": "user_no_sub",
            "userType": "RECRUITER",
            "tenantId": "default",
            "exp": 2000000000,
        }
        token_no_sub = jwt.encode(claims_without_sub, priv_pem, algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token_no_sub})
        assert response.status_code == 401
        assert response.json()["error"] == "UNAUTHORIZED"

    def test_non_integer_sub_claim_rejected(self, client: TestClient, make_token) -> None:
        """Verifies that a non-integer subject string is rejected with 401."""
        token = make_token(custom_claims={"sub": "not-an-integer-user-id"}, algorithm="RS512")
        response = client.get("/api/v1/auth-test/me", cookies={"auth_access": token})
        assert response.status_code == 401
        assert response.json()["message"] == "Invalid user ID in JWT."

    def test_missing_required_identity_claims_rejected(self, client: TestClient, make_token) -> None:
        """Verifies that tokens missing username, userType, or tenantId are rejected."""
        no_username = make_token(username="", algorithm="RS512")
        assert client.get("/api/v1/auth-test/me", cookies={"auth_access": no_username}).status_code == 401

        no_tenant = make_token(tenant_id="", algorithm="RS512")
        assert client.get("/api/v1/auth-test/me", cookies={"auth_access": no_tenant}).status_code == 401

        no_usertype = make_token(user_type="", algorithm="RS512")
        assert client.get("/api/v1/auth-test/me", cookies={"auth_access": no_usertype}).status_code == 401


class TestTenantIsolation:
    def test_matching_tenant_header_allowed(self, client: TestClient, make_token) -> None:
        """Verifies that matching X-Tenant-Id header is accepted."""
        token = make_token(tenant_id="tenant-corp-a", algorithm="RS512")
        response = client.get(
            "/api/v1/auth-test/me",
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-corp-a"},
        )
        assert response.status_code == 200
        assert response.json()["data"]["tenant_id"] == "tenant-corp-a"

    def test_mismatched_tenant_header_rejected_with_403(self, client: TestClient, make_token) -> None:
        """Verifies that X-Tenant-Id header differing from token tenantId returns 403 PERMISSION_DENIED."""
        token = make_token(tenant_id="tenant-corp-a", algorithm="RS512")
        response = client.get(
            "/api/v1/auth-test/me",
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-corp-b"},
        )
        assert response.status_code == 403
        body = response.json()
        assert body["status"] == 403
        assert body["error"] == "PERMISSION_DENIED"
        assert body["message"] == "Tenant mismatch"


class TestPermissionGuards:
    def test_endpoint_accessible_when_permission_held(self, client: TestClient, make_token) -> None:
        """Verifies that user holding 'candidate.create' can access the guarded endpoint."""
        token = make_token(permissions=["candidate.create"], algorithm="RS512")
        response = client.get("/api/v1/auth-test/guarded", cookies={"auth_access": token})
        assert response.status_code == 200
        assert response.json()["data"]["access"] == "granted"

    def test_endpoint_rejected_with_403_when_permission_missing(self, client: TestClient, make_token) -> None:
        """Verifies that user lacking 'candidate.create' receives 403 PERMISSION_DENIED."""
        token = make_token(permissions=["candidate.view", "job.view"], algorithm="RS512")
        response = client.get("/api/v1/auth-test/guarded", cookies={"auth_access": token})
        assert response.status_code == 403
        body = response.json()
        assert body["status"] == 403
        assert body["error"] == "PERMISSION_DENIED"
        assert "Missing required permission" in body["message"]


class TestProductionGuard:
    def test_auth_test_endpoints_not_exposed_in_production(self, test_rsa_keypair, monkeypatch) -> None:
        """Verifies that /api/v1/auth-test/* endpoints are not registered when APP_ENV=production and DEBUG=False."""
        _, pub_pem = test_rsa_keypair
        prod_settings = Settings(
            APP_ENV="production",
            DEBUG=False,
            AUTH_JWT_PUBLIC_KEY=pub_pem,
        )
        monkeypatch.setattr("app.main.get_settings", lambda: prod_settings)
        prod_app = create_application()
        with TestClient(prod_app) as prod_client:
            # Health check remains exposed
            assert prod_client.get("/actuator/health").status_code == 200
            # Test-only auth endpoints return 404 NOT FOUND
            assert prod_client.get("/api/v1/auth-test/me").status_code == 404
            assert prod_client.get("/api/v1/auth-test/guarded").status_code == 404
