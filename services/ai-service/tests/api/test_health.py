"""Tests for application health and startup endpoints."""
from __future__ import annotations

from fastapi.testclient import TestClient


def test_actuator_health_returns_up(client: TestClient) -> None:
    """Verifies that GET /actuator/health returns HTTP 200 with status UP."""
    response = client.get("/actuator/health")
    assert response.status_code == 200
    assert response.json() == {"status": "UP"}
    assert "X-Correlation-Id" in response.headers


def test_standard_health_returns_up(client: TestClient) -> None:
    """Verifies that GET /health returns HTTP 200 with status UP."""
    response = client.get("/health")
    assert response.status_code == 200
    assert response.json() == {"status": "UP"}
    assert "X-Correlation-Id" in response.headers


def test_correlation_id_propagated_when_supplied(client: TestClient) -> None:
    """Verifies that incoming X-Correlation-Id is echoed in response headers."""
    test_id = "test-custom-correlation-12345"
    response = client.get("/health", headers={"X-Correlation-Id": test_id})
    assert response.status_code == 200
    assert response.headers.get("X-Correlation-Id") == test_id
