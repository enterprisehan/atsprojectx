"""Response DTO for single resume to job matching."""
from __future__ import annotations

from typing import List, Optional

from pydantic import BaseModel, Field


class CandidateMatchSummary(BaseModel):
    name: str = ""
    email: str = ""
    phone: str = ""
    experience_years: float = 0.0
    internship_years: float = 0.0


class MatchResult(BaseModel):
    candidate: CandidateMatchSummary
    matched_skills: List[str] = Field(default_factory=list)
    implied_skills: List[str] = Field(default_factory=list)
    missing_skills: List[str] = Field(default_factory=list)
    required_skills: List[str] = Field(default_factory=list)
    skill_match_percentage: float = 0.0
    experience_match_percentage: float = 0.0
    overall_match_percentage: float = 0.0
    ai_used: bool = False
    client: Optional[str] = None
    role: Optional[str] = None
