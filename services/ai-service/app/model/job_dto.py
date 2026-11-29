"""Domain representation of a Job Requisition retrieved from Job Service."""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import List, Optional


@dataclass
class JobDto:
    id: str
    role: str = ""
    client: str = ""
    skills: List[str] = field(default_factory=list)
    experience_min: Optional[str] = None
    experience_max: Optional[str] = None
    location: Optional[str] = None
