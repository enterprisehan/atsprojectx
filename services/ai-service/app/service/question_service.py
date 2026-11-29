"""AI Interview Question generation service."""
from __future__ import annotations

import logging
from typing import Dict, List, Optional

from app.client.gemini_client import GeminiClient
from app.service import resume_parser as rp

logger = logging.getLogger(__name__)


def structure_questions(text: str) -> List[Dict]:
    """Parse Gemini markdown output into [{heading: str, questions: {sub: [...]}}] (legacy)."""
    sections, current, qd = [], None, {}
    for raw in text.split("\n"):
        line = raw.strip()
        if line.endswith(":"):
            if current:
                sections.append({"heading": current.strip("#").strip(), "questions": qd})
            current, qd = line[:-1], {}
        elif current and line:
            if line.startswith("**") and line.endswith("**"):
                qd[line[2:-2].strip()] = []
            elif qd:
                qd[list(qd.keys())[-1]].append(line)
    if current:
        sections.append({"heading": current.strip("#").strip(), "questions": qd})
    return sections


class QuestionService:
    """Generates technical interview questions from resume and recruiter prompt using Gemini."""

    def __init__(self, gemini_client: Optional[GeminiClient] = None) -> None:
        self.gemini_client = gemini_client or GeminiClient()

    def generate_questions(self, resume_bytes: bytes, recruiter_prompt: str) -> dict:
        """Generates interview questions tailored to the resume and prompt.

        Returns legacy dictionary structure:
          - If resume has no text: {"available": bool, "sections": [], "message": "No text found in resume"}
          - If Gemini is not configured: {"available": False, "sections": [], "message": "AI is not configured (set GEMINI_API_KEY)."}
          - If Gemini returns empty/fails: {"available": True, "sections": [], "message": "Empty response from AI."}
          - On success: {"available": True, "sections": structure_questions(text), "raw": text}
        """
        resume_text = rp.extract_text(resume_bytes)
        if not resume_text:
            return {
                "available": self.gemini_client.available,
                "sections": [],
                "message": "No text found in resume",
            }

        if not self.gemini_client.available:
            return {
                "available": False,
                "sections": [],
                "message": "AI is not configured (set GEMINI_API_KEY).",
            }

        # Do not log prompt or resume text to avoid leaking candidate PII
        prompt = f"{recruiter_prompt}\n\n{resume_text}"
        text = self.gemini_client.generate_text(prompt)

        if not text:
            return {
                "available": True,
                "sections": [],
                "message": "Empty response from AI.",
            }

        return {
            "available": True,
            "sections": structure_questions(text),
            "raw": text,
        }
