"""Response DTO for AI market salary benchmark."""
from __future__ import annotations

from typing import Optional, Union
from pydantic import BaseModel, ConfigDict, Field


class MarketSalaryResult(BaseModel):
    """Payload representing market salary benchmarks and demand insights."""

    model_config = ConfigDict(extra="allow")

    available: bool = Field(
        ...,
        description="Whether the AI market salary benchmark was configured and executed",
    )
    currency: Optional[str] = Field(
        default=None,
        description="Currency code for the estimated numbers (e.g. 'INR', 'USD')",
    )
    market_min: Optional[Union[int, float]] = Field(
        default=None,
        description="Estimated annual minimum CTC (absolute number)",
    )
    median: Optional[Union[int, float]] = Field(
        default=None,
        description="Estimated annual median CTC (absolute number)",
    )
    market_max: Optional[Union[int, float]] = Field(
        default=None,
        description="Estimated annual maximum CTC (absolute number)",
    )
    demand: Optional[str] = Field(
        default=None,
        description="Skill demand level ('High', 'Medium', or 'Low')",
    )
    insight: Optional[str] = Field(
        default=None,
        description="Concise compensation insight on market trends and skill demand",
    )
    message: Optional[str] = Field(
        default=None,
        description="Diagnostic explanation when estimate is unavailable or unparseable",
    )
