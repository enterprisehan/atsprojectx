"""Response DTO for AI interview question generation."""
from __future__ import annotations

from typing import Dict, List, Optional
from pydantic import BaseModel, Field


class QuestionSection(BaseModel):
    """Structured question group under a section heading."""

    heading: str = Field(..., description="Section title or skill group")
    questions: Dict[str, List[str]] = Field(
        default_factory=dict,
        description="Map of subcategory name to list of interview questions",
    )


class QuestionsResult(BaseModel):
    """Data payload for interview question generation."""

    available: bool = Field(..., description="Whether AI generation was enabled and configured")
    sections: List[QuestionSection] = Field(
        default_factory=list,
        description="Structured sections of interview questions",
    )
    raw: Optional[str] = Field(
        default=None,
        description="Raw output text from the AI model (or serialized Q&A JSON)",
    )
    message: Optional[str] = Field(
        default=None,
        description="Diagnostic explanation when questions cannot be generated",
    )
