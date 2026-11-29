"""Request DTO for AI interview question generation."""
from __future__ import annotations

from typing import Optional
from pydantic import BaseModel, Field

DEFAULT_RECRUITER_PROMPT = (
    "Generate technical interview questions grouped by topic for this candidate."
)


class QuestionsRequest(BaseModel):
    """Payload for POST /api/v1/ai/questions."""

    resume: str = Field(
        ...,
        description="Base64-encoded resume file (raw base64 or data URI)",
    )
    recruiter_prompt: Optional[str] = Field(
        default=DEFAULT_RECRUITER_PROMPT,
        description="Instruction guiding the question generation",
    )
