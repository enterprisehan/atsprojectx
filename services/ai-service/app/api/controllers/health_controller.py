"""Health check controllers matching Spring Actuator and standard probe conventions."""
from __future__ import annotations

from fastapi import APIRouter

router = APIRouter(tags=["health"])


@router.get("/actuator/health")
def actuator_health() -> dict[str, str]:
    """Spring Boot Actuator-compatible health endpoint."""
    return {"status": "UP"}


@router.get("/health")
def health() -> dict[str, str]:
    """Standard container/microservice health check endpoint."""
    return {"status": "UP"}
