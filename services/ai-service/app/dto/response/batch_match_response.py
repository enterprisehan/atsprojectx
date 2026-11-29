"""Response DTOs for batch candidate matching."""
from __future__ import annotations

from typing import List, Optional, Union

from pydantic import BaseModel, Field

from app.dto.response.match_response import CandidateMatchSummary


class BatchJobSummary(BaseModel):
    id: Union[str, int]
    role: str = ""
    client: str = ""
    location: Optional[str] = None
    skills: List[str] = Field(default_factory=list)
    experience_min: Optional[Union[str, int]] = None
    experience_max: Optional[Union[str, int]] = None


class BatchCandidateResult(BaseModel):
    candidate_id: int
    name: str = ""
    email: Optional[str] = None
    status: Optional[str] = None
    recruiter: Optional[str] = None
    stored_experience: Optional[str] = None
    candidate: CandidateMatchSummary
    matched_skills: List[str] = Field(default_factory=list)
    implied_skills: List[str] = Field(default_factory=list)
    missing_skills: List[str] = Field(default_factory=list)
    required_skills: List[str] = Field(default_factory=list)
    skill_match_percentage: float = 0.0
    experience_match_percentage: float = 0.0
    overall_match_percentage: float = 0.0
    ai_used: bool = False


class BatchSkippedCandidate(BaseModel):
    candidate_id: int
    name: str = ""
    reason: str = ""


class BatchMatchResult(BaseModel):
    job: BatchJobSummary
    results: List[BatchCandidateResult] = Field(default_factory=list)
    skipped: List[BatchSkippedCandidate] = Field(default_factory=list)
    ai_used: bool = False
