"""Domain representation of a Candidate retrieved from Candidate Service."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Optional


@dataclass
class CandidateDto:
    id: int
    name: str = ""
    email: Optional[str] = None
    status: Optional[str] = None
    recruiter: Optional[str] = None
    management: Optional[str] = None
    experience: Optional[str] = None
    resume_present: bool = False
    resume_bytes: Optional[bytes] = None
