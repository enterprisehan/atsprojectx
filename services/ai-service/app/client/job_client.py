"""HTTP client for inter-service communication with Job Service."""
from __future__ import annotations

import logging
from typing import Optional

import httpx

from app.config.settings import get_settings
from app.core.logging import correlation_id_ctx
from app.exception.exceptions import (
    ExternalServiceException,
    ForbiddenException,
    NotFoundException,
)
from app.model.job_dto import JobDto

logger = logging.getLogger(__name__)


class JobClient:
    """Communicates with the Java Job Service to retrieve job requisition data."""

    def __init__(self, base_url: Optional[str] = None) -> None:
        settings = get_settings()
        self.base_url = (base_url or settings.job_service_url).rstrip("/")
        self.connect_timeout = settings.http_connect_timeout
        self.read_timeout = settings.http_read_timeout

    async def get_job(
        self,
        job_id: str,
        token: Optional[str] = None,
        tenant_id: Optional[str] = None,
        correlation_id: Optional[str] = None,
    ) -> JobDto:
        """Fetches job requisition metadata by ID.

        Passes tenant-id and Authorization bearer token downstream.
        """
        headers = {}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if tenant_id:
            headers["X-Tenant-Id"] = tenant_id
        corr = correlation_id or correlation_id_ctx.get()
        if corr:
            headers["X-Correlation-Id"] = corr

        url = f"{self.base_url}/api/v1/jobs/{job_id}"
        timeout = httpx.Timeout(self.read_timeout, connect=self.connect_timeout)

        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                response = await client.get(url, headers=headers)
        except httpx.TimeoutException as exc:
            logger.warning("Timeout while calling Job Service at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Job Service timed out. Please try again shortly.",
                status_code=504,
            ) from exc
        except httpx.RequestError as exc:
            logger.warning("Network failure connecting to Job Service at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Job Service could not be reached. Please verify the service is running.",
                status_code=503,
            ) from exc

        if response.status_code == 404:
            raise NotFoundException(f"Job requisition '{job_id}' not found")
        if response.status_code in (401, 403):
            raise ForbiddenException(f"Access to job requisition '{job_id}' denied")
        if response.status_code >= 400:
            logger.warning("Job Service returned HTTP %d for job %s", response.status_code, job_id)
            raise ExternalServiceException(
                f"Job Service returned error status {response.status_code}",
                status_code=502,
            )

        try:
            raw = response.json()
        except Exception as exc:
            raise ExternalServiceException("Failed to decode Job Service response") from exc

        data = raw.get("data") if isinstance(raw, dict) and "data" in raw and isinstance(raw["data"], dict) else raw

        return self._normalize_job(job_id, data)

    def _normalize_job(self, job_id: str, data: dict) -> JobDto:
        # Resolve role / title
        role = data.get("title") or data.get("role") or ""
        client = data.get("client") or ""

        # Resolve required skills
        skills: list[str] = []
        if "requiredSkills" in data and isinstance(data["requiredSkills"], list):
            skills = [str(s).strip() for s in data["requiredSkills"] if str(s).strip()]
        elif "skills" in data:
            val = data["skills"]
            if isinstance(val, list):
                skills = [str(s).strip() for s in val if str(s).strip()]
            elif isinstance(val, str):
                skills = [s.strip() for s in val.split(",") if s.strip()]

        # Resolve experience min / max
        min_exp = data.get("minExperienceYears")
        if min_exp is not None:
            min_exp = str(min_exp)
        else:
            min_exp = str(data["experience_min"]) if data.get("experience_min") is not None else None

        max_exp = data.get("maxExperienceYears")
        if max_exp is not None:
            max_exp = str(max_exp)
        else:
            max_exp = str(data["experience_max"]) if data.get("experience_max") is not None else None

        location = data.get("location")

        return JobDto(
            id=str(job_id),
            role=role,
            client=client,
            skills=skills,
            experience_min=min_exp,
            experience_max=max_exp,
            location=location,
        )

