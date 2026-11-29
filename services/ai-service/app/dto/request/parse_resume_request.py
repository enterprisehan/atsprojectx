"""Request schema for resume parsing."""
from __future__ import annotations

from pydantic import BaseModel, Field


class ParseResumeRequest(BaseModel):
    resume: str = Field(..., description="Base64-encoded resume (PDF, DOCX, or TXT)")
