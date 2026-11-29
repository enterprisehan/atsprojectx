"""Unit tests verifying structured JSON logging and MDC-equivalent context in ai-service."""
from __future__ import annotations

import io
import json
import logging
import sys

import pytest

from app.core.logging import (
    SensitiveDataSanitizingFilter,
    StructuredJsonFormatter,
    correlation_id_ctx,
    duration_ms_ctx,
    http_method_ctx,
    api_endpoint_ctx,
    http_status_ctx,
    tenant_id_ctx,
    user_id_ctx,
    user_role_ctx,
)


def test_structured_json_logging_format_and_fields():
    # Setup test logger with StructuredJsonFormatter writing to string stream
    stream = io.StringIO()
    handler = logging.StreamHandler(stream)
    formatter = StructuredJsonFormatter()
    handler.setFormatter(formatter)

    test_logger = logging.getLogger("test.structured.logger")
    test_logger.handlers = [handler]
    test_logger.setLevel(logging.INFO)
    test_logger.propagate = False

    # Set context variables
    token_corr = correlation_id_ctx.set("corr-ai-12345")
    token_tenant = tenant_id_ctx.set("tenant-alpha")
    token_user = user_id_ctx.set("9988")
    token_role = user_role_ctx.set("RECRUITER")
    token_method = http_method_ctx.set("POST")
    token_endpoint = api_endpoint_ctx.set("/api/v1/ai/match")
    token_status = http_status_ctx.set("200")
    token_dur = duration_ms_ctx.set("42")

    try:
        test_logger.info("Resume match completed successfully")
    finally:
        correlation_id_ctx.reset(token_corr)
        tenant_id_ctx.reset(token_tenant)
        user_id_ctx.reset(token_user)
        user_role_ctx.reset(token_role)
        http_method_ctx.reset(token_method)
        api_endpoint_ctx.reset(token_endpoint)
        http_status_ctx.reset(token_status)
        duration_ms_ctx.reset(token_dur)

    output = stream.getvalue().strip()
    assert output, "Log output should not be empty"

    log_entry = json.loads(output)
    assert log_entry["service"] == "ai-service"
    assert log_entry["serviceName"] == "ai-service"
    assert log_entry["level"] == "INFO"
    assert log_entry["loggerName"] == "test.structured.logger"
    assert log_entry["message"] == "Resume match completed successfully"
    assert log_entry["correlationId"] == "corr-ai-12345"
    assert log_entry["tenantId"] == "tenant-alpha"
    assert log_entry["userId"] == "9988"
    assert log_entry["userRole"] == "RECRUITER"
    assert log_entry["httpMethod"] == "POST"
    assert log_entry["apiEndpoint"] == "/api/v1/ai/match"
    assert log_entry["httpStatus"] == "200"
    assert log_entry["executionDurationMs"] == "42"
    assert "+05:30" in log_entry["timestamp"]


def test_sensitive_data_sanitization_in_json():
    stream = io.StringIO()
    handler = logging.StreamHandler(stream)
    formatter = StructuredJsonFormatter()
    handler.setFormatter(formatter)

    test_logger = logging.getLogger("test.sanitize.logger")
    test_logger.handlers = [handler]
    test_logger.setLevel(logging.INFO)
    test_logger.propagate = False

    fake_jwt = ".".join([
        "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9",
        "eyJzdWIiOiIxMjM0NTY3ODkwIn0",
        "SflKxwRJSMeKKF2QT4fwpMeJf36POk6yJV_adQssw5c",
    ])
    test_logger.info("Calling downstream with token: Bearer %s and key -----BEGIN RSA PRIVATE KEY-----\nMIIE...\n-----END RSA PRIVATE KEY-----", fake_jwt)

    output = stream.getvalue().strip()
    log_entry = json.loads(output)

    assert "[REDACTED_TOKEN]" in log_entry["message"]
    assert "[REDACTED_KEY_MATERIAL]" in log_entry["message"]
    assert fake_jwt not in log_entry["message"]


def test_unauthenticated_request_with_spoofed_tenant_header(client: TestClient):
    """Verifies that an unauthenticated request with spoofed X-Tenant-ID never leaks into context."""
    response = client.get("/api/v1/auth-test/me", headers={"X-Tenant-ID": "spoofed-attacker-tenant"})
    assert response.status_code == 401
    assert tenant_id_ctx.get() is None
    assert correlation_id_ctx.get() is None
    assert user_id_ctx.get() is None


def test_authenticated_request_with_mismatched_spoofed_tenant_rejected(client: TestClient, make_token):
    """Verifies that a spoofed X-Tenant-ID different from verified JWT is strictly rejected with 403."""
    token = make_token(
        user_id=101,
        username="recruiter1",
        user_type="RECRUITER",
        tenant_id="legit-tenant-acme",
    )
    response = client.get(
        "/api/v1/auth-test/me",
        headers={"Authorization": f"Bearer {token}", "X-Tenant-ID": "spoofed-attacker-tenant"},
    )
    assert response.status_code == 403
    assert "Tenant mismatch" in response.text
    # Context must be cleaned up
    assert tenant_id_ctx.get() is None
    assert correlation_id_ctx.get() is None


def test_authenticated_request_context_propagation_and_cleanup(client: TestClient, make_token):
    """Verifies correlation ID and verified JWT tenant propagation, and context cleanup after request."""
    token = make_token(
        user_id=101,
        username="recruiter1",
        user_type="RECRUITER",
        tenant_id="legit-tenant-acme",
    )
    custom_corr_id = "test-custom-trace-uuid-1234"
    response = client.get(
        "/api/v1/auth-test/me",
        headers={"Authorization": f"Bearer {token}", "X-Correlation-Id": custom_corr_id},
    )
    assert response.status_code == 200
    assert response.headers.get("X-Correlation-Id") == custom_corr_id
    assert response.json()["data"]["tenant_id"] == "legit-tenant-acme"

    # Context vars must be completely reset after request completes
    assert correlation_id_ctx.get() is None
    assert tenant_id_ctx.get() is None
    assert user_id_ctx.get() is None
    assert user_role_ctx.get() is None


def test_validation_error_does_not_expose_sensitive_values_in_logs_or_response(client: TestClient, make_token):
    """Verifies that Pydantic validation errors on malformed payloads never expose submitted sensitive values."""
    token = make_token(
        user_id=101,
        username="recruiter1",
        user_type="RECRUITER",
        tenant_id="legit-tenant-acme",
    )
    stream = io.StringIO()
    handler = logging.StreamHandler(stream)
    formatter = logging.Formatter("%(message)s")
    handler.setFormatter(formatter)
    logger = logging.getLogger("app.exception.handlers")
    logger.addHandler(handler)
    logger.setLevel(logging.DEBUG)

    sensitive_value = "SensitiveValue_Password_Or_Token_XYZ987"
    try:
        response = client.post(
            "/api/v1/ai/match",
            headers={"Authorization": f"Bearer {token}"},
            json={"job_id": sensitive_value, "resume_text": 12345},
        )
        assert response.status_code == 422
        resp_json = response.json()
        assert resp_json["error"] == "VALIDATION_FAILED"
        # Neither response body nor emitted log output should contain the submitted sensitive value
        assert sensitive_value not in response.text
        emitted_logs = stream.getvalue()
        assert sensitive_value not in emitted_logs
    finally:
        logger.removeHandler(handler)
