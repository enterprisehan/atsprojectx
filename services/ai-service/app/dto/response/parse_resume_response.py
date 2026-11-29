"""Response schema for resume parsing result."""
from __future__ import annotations

from pydantic import BaseModel


class ParseResumeResult(BaseModel):
    name: str = ""
    email: str = ""
    phone: str = ""
    it_skills: str = ""
    soft_skills: str = ""
    experience_months: int = 0
    experience_years: float = 0.0
    internship_months: int = 0
    internship_years: float = 0.0
