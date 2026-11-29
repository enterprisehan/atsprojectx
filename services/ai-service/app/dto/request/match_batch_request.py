"""Request DTO for batch candidate matching."""
from __future__ import annotations

from typing import List, Union

from pydantic import BaseModel, Field, field_validator


class MatchBatchRequest(BaseModel):
    job_id: Union[str, int] = Field(
        ...,
        description="Requisition identifier (UUID string or integer)",
    )
    candidate_ids: List[int] = Field(
        ...,
        min_length=1,
        max_length=25,
        description="List of candidate IDs to screen (up to 25)",
    )

    @field_validator("job_id")
    @classmethod
    def validate_job_id(cls, v: Union[str, int]) -> str:
        s = str(v).strip()
        if not s:
            raise ValueError("Job ID cannot be empty")
        return s
