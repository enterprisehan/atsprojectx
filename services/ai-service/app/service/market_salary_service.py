"""AI Market Salary Benchmark service."""
from __future__ import annotations

import json
import logging
import re
from typing import Optional

from app.client.gemini_client import GeminiClient

logger = logging.getLogger(__name__)


class MarketSalaryService:
    """Estimates market annual CTC and skill demand using Google Gemini."""

    def __init__(self, gemini_client: Optional[GeminiClient] = None) -> None:
        self.gemini_client = gemini_client or GeminiClient()

    def estimate_market_salary(
        self,
        role: str,
        skills: Optional[str] = None,
        experience: Optional[str] = None,
        location: Optional[str] = None,
        current_ctc: Optional[str] = None,
        currency: str = "INR",
    ) -> dict:
        """AI estimate of current-market annual CTC for a role, with skill demand.

        Returns legacy dictionary structure:
          - If Gemini is not configured:
            {"available": False, "message": "AI is not configured (set GEMINI_API_KEY)."}
          - If Gemini returns empty/fails:
            {"available": True, "message": "Empty response from AI."}
          - If output cannot be parsed as JSON:
            {"available": True, "message": "Could not parse the market estimate."}
          - On success:
            {"available": True, "currency": currency, "market_min": ..., "median": ..., "market_max": ..., "demand": ..., "insight": ...}
        """
        if not self.gemini_client.available:
            return {
                "available": False,
                "message": "AI is not configured (set GEMINI_API_KEY).",
            }

        prompt = (
            f"You are a compensation analyst for the tech job market in {location or 'India'}. "
            "Estimate the CURRENT-MARKET annual CTC range for the following candidate/role. "
            "Consider current demand and salary trends for the listed skills.\n"
            f"Role: {role}\nKey skills: {skills or 'N/A'}\n"
            f"Experience: {experience or 'N/A'} years\nLocation: {location or 'India'}\n"
            f"Candidate current CTC: {current_ctc or 'unknown'}\n\n"
            "Return ONLY valid JSON (no markdown, no commentary) in this exact shape:\n"
            f'{{"currency":"{currency}","market_min":<number>,"median":<number>,"market_max":<number>,'
            '"demand":"High|Medium|Low","insight":"one concise sentence on skill demand and salary trend"}\n'
            "Use ABSOLUTE annual CTC numbers (e.g., 1800000 for 18 LPA)."
        )

        text = self.gemini_client.generate_text(prompt)
        if not text:
            return {"available": True, "message": "Empty response from AI."}

        m = re.search(r"\{.*\}", text, re.DOTALL)
        if not m:
            return {"available": True, "message": "Could not parse the market estimate."}

        try:
            data = json.loads(m.group(0))
            data["available"] = True
            return data
        except Exception:
            return {"available": True, "message": "Could not parse the market estimate."}
