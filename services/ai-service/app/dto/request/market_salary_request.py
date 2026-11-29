"""Request DTO for AI market salary benchmark."""
from __future__ import annotations

from typing import Optional
from pydantic import BaseModel, Field


class MarketSalaryRequest(BaseModel):
    """Payload for POST /api/v1/ai/market-salary."""

    role: str = Field(
        ...,
        description="Candidate or requisition job role/title (e.g. 'Senior Backend Engineer')",
    )
    skills: Optional[str] = Field(
        default=None,
        description="Key candidate or job skills (e.g. 'Python, FastAPI, PostgreSQL')",
    )
    experience: Optional[str] = Field(
        default=None,
        description="Years of experience (e.g. '5' or '3.5')",
    )
    location: Optional[str] = Field(
        default=None,
        description="Job or candidate location (e.g. 'Bengaluru', 'Chennai', 'India')",
    )
    current_ctc: Optional[str] = Field(
        default=None,
        description="Candidate's current CTC string if known (e.g. '12 LPA')",
    )
    currency: str = Field(
        default="INR",
        description="Currency code for salary bounds (default: 'INR')",
    )
