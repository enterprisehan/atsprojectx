"""HTTP client for inter-service communication with Candidate Service."""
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
from app.model.candidate_dto import CandidateDto

logger = logging.getLogger(__name__)


class CandidateClient:
    """Communicates with the Java Candidate Service to retrieve candidate metadata and resumes."""

    def __init__(self, base_url: Optional[str] = None) -> None:
        settings = get_settings()
        self.base_url = (base_url or settings.candidate_service_url).rstrip("/")
        self.connect_timeout = settings.http_connect_timeout
        self.read_timeout = settings.http_read_timeout

    def _build_headers(
        self,
        token: Optional[str] = None,
        tenant_id: Optional[str] = None,
        correlation_id: Optional[str] = None,
    ) -> dict[str, str]:
        headers: dict[str, str] = {}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        if tenant_id:
            headers["X-Tenant-Id"] = tenant_id
        corr = correlation_id or correlation_id_ctx.get()
        if corr:
            headers["X-Correlation-Id"] = corr
        return headers

    async def get_candidate(
        self,
        candidate_id: int,
        token: Optional[str] = None,
        tenant_id: Optional[str] = None,
        correlation_id: Optional[str] = None,
    ) -> CandidateDto:
        """Fetches candidate profile metadata by integer ID."""
        url = f"{self.base_url}/api/v1/candidates/{candidate_id}"
        headers = self._build_headers(token, tenant_id, correlation_id)
        timeout = httpx.Timeout(self.read_timeout, connect=self.connect_timeout)

        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                response = await client.get(url, headers=headers)
        except httpx.TimeoutException as exc:
            logger.warning("Timeout while calling Candidate Service at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Candidate Service timed out. Please try again shortly.",
                status_code=504,
            ) from exc
        except httpx.RequestError as exc:
            logger.warning("Network failure connecting to Candidate Service at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Candidate Service could not be reached. Please verify the service is running.",
                status_code=503,
            ) from exc

        if response.status_code == 404:
            raise NotFoundException(f"Candidate '{candidate_id}' not found")
        if response.status_code in (401, 403):
            raise ForbiddenException(f"Access to candidate '{candidate_id}' denied")
        if response.status_code >= 400:
            logger.warning(
                "Candidate Service returned HTTP %d for candidate %s",
                response.status_code,
                candidate_id,
            )
            raise ExternalServiceException(
                f"Candidate Service returned error status {response.status_code}",
                status_code=502,
            )

        try:
            raw = response.json()
        except Exception as exc:
            raise ExternalServiceException("Failed to decode Candidate Service response") from exc

        data = (
            raw.get("data")
            if isinstance(raw, dict) and "data" in raw and isinstance(raw["data"], dict)
            else raw
        )

        return CandidateDto(
            id=candidate_id,
            name=data.get("name") or "",
            email=data.get("email"),
            status=data.get("status"),
            recruiter=data.get("recruiter"),
            management=data.get("management"),
            experience=str(data["experience"]) if data.get("experience") is not None else None,
            resume_present=bool(data.get("resumePresent")),
        )

    async def get_candidate_resume(
        self,
        candidate_id: int,
        token: Optional[str] = None,
        tenant_id: Optional[str] = None,
        correlation_id: Optional[str] = None,
    ) -> Optional[bytes]:
        """Downloads raw resume binary bytes for a candidate.

        Returns None if no resume is found (HTTP 404).
        """
        url = f"{self.base_url}/api/v1/candidates/{candidate_id}/resume"
        headers = self._build_headers(token, tenant_id, correlation_id)
        timeout = httpx.Timeout(self.read_timeout, connect=self.connect_timeout)

        try:
            async with httpx.AsyncClient(timeout=timeout) as client:
                response = await client.get(url, headers=headers)
        except httpx.TimeoutException as exc:
            logger.warning("Timeout while downloading resume at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Candidate Service timed out while downloading resume.",
                status_code=504,
            ) from exc
        except httpx.RequestError as exc:
            logger.warning("Network failure downloading resume at %s: %s", url, str(exc))
            raise ExternalServiceException(
                "Candidate Service could not be reached while downloading resume.",
                status_code=503,
            ) from exc

        if response.status_code == 404:
            return None
        if response.status_code in (401, 403):
            raise ForbiddenException(f"Access to resume for candidate '{candidate_id}' denied")
        if response.status_code >= 400:
            logger.warning(
                "Candidate Service returned HTTP %d for resume of candidate %s",
                response.status_code,
                candidate_id,
            )
            raise ExternalServiceException(
                f"Candidate Service returned error status {response.status_code} for resume",
                status_code=502,
            )

        return response.content

    async def get_candidate_with_resume(
        self,
        candidate_id: int,
        token: Optional[str] = None,
        tenant_id: Optional[str] = None,
        correlation_id: Optional[str] = None,
    ) -> CandidateDto:
        """Fetches both candidate profile metadata and attached resume bytes."""
        candidate = await self.get_candidate(
            candidate_id=candidate_id,
            token=token,
            tenant_id=tenant_id,
            correlation_id=correlation_id,
        )
        if candidate.resume_present:
            candidate.resume_bytes = await self.get_candidate_resume(
                candidate_id=candidate_id,
                token=token,
                tenant_id=tenant_id,
                correlation_id=correlation_id,
            )
        return candidate
