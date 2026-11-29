"""Request DTO for single resume to job matching."""
from __future__ import annotations

from typing import Optional, Union

from pydantic import BaseModel, Field, field_validator


class MatchRequest(BaseModel):
    resume: str = Field(
        ...,
        description="Base64-encoded resume file (PDF, DOCX, or TXT)",
    )
    job_id: Union[str, int] = Field(
        ...,
        description="Requisition identifier (UUID string or integer)",
    )
    candidate_experience: Optional[str] = Field(
        default=None,
        description="Years of experience if already known",
    )

    @field_validator("resume")
    @classmethod
    def validate_resume_non_empty(cls, v: str) -> str:
        cleaned = v.strip() if v else ""
        if not cleaned:
            raise ValueError("Resume payload cannot be empty")
        return cleaned

    @field_validator("job_id")
    @classmethod
    def validate_job_id(cls, v: Union[str, int]) -> str:
        s = str(v).strip()
        if not s:
            raise ValueError("Job ID cannot be empty")
        return s
