"""Standard error response DTO matching Java ApiErrorResponse."""
from __future__ import annotations

from datetime import datetime, timezone
from typing import List

from pydantic import BaseModel, Field


class ApiErrorResponse(BaseModel):
    """Uniform error response structure matching the Java microservices contract."""

    timestamp: str = Field(
        default_factory=lambda: datetime.now(timezone.utc).isoformat(),
        description="ISO-8601 UTC timestamp of the error event",
    )
    status: int = Field(..., description="HTTP status code")
    error: str = Field(..., description="Machine-readable error code")
    message: str = Field(..., description="Human-readable error description")
    path: str = Field(..., description="Request path that generated the error")
    details: List[str] = Field(default_factory=list, description="Specific error details or field errors")
