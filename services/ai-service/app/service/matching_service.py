"""Matching service — scoring candidate resumes against job requisitions."""
from __future__ import annotations

import logging
from typing import List, Optional

from app.client.gemini_client import GeminiClient
from app.service import resume_parser as rp

logger = logging.getLogger(__name__)


def resolve_candidate_months(
    resume_text: str,
    candidate_experience: Optional[str],
    breakdown: Optional[dict] = None,
) -> int:
    """Resolves candidate tenure in months.

    If candidate_experience is explicitly passed as years, it takes precedence.
    Otherwise, professional (non-internship) tenure extracted from the resume is used.
    """
    if candidate_experience and str(candidate_experience).strip():
        try:
            return int(float(candidate_experience) * 12)
        except ValueError:
            pass
    if breakdown is not None:
        return breakdown.get("professional_months", 0)
    return rp.extract_experience_months(resume_text)


def experience_match_pct(
    cand_months: int,
    exp_min: Optional[str],
    exp_max: Optional[str],
) -> float:
    """Calculates experience fit percentage.

    If min experience is specified:
      - Below min: proportional score (cand_months / min_m) * 100
      - At or above min: full credit (100.0)
    """
    try:
        min_m = int(float(exp_min) * 12) if exp_min else 0
        max_m = int(float(exp_max) * 12) if exp_max else 0
    except (TypeError, ValueError):
        return 100.0
    if min_m and cand_months < min_m:
        return (cand_months / min_m) * 100.0 if min_m else 0.0
    return 100.0


class MatchingService:
    """Core scoring and skill matching engine combining deterministic parser and Gemini."""

    def __init__(self, gemini_client: Optional[GeminiClient] = None) -> None:
        self.gemini_client = gemini_client or GeminiClient()

    def match_resume_to_job(
        self,
        resume_bytes: bytes,
        job_skills: List[str],
        experience_min: Optional[str],
        experience_max: Optional[str],
        candidate_experience: Optional[str] = None,
    ) -> dict:
        """Evaluates a resume against a job requirement.

        Preserves the legacy scoring formula:
          overall_match = skill_pct * 0.6 + exp_pct * 0.4
        """
        resume_text = rp.extract_text(resume_bytes)
        if not resume_text:
            return {"error": "No text found in resume"}

        # Common-sense skill match: exact + synonym (matched) and related-skill
        # inference (implied), so "Flask" credits "REST APIs" instead of flagging
        # it missing. Gemini sub-skill expansion, when available, can only promote
        # a leftover gap to a match — it never overrides a human-sensible result.
        matched, implied, missing = rp.match_skills(resume_text, job_skills)
        if self.gemini_client.available and missing:
            promoted = self.gemini_client.skill_match_via_gemini(resume_text, missing)
            if promoted:
                promoted_set = set(promoted)
                matched = matched + [s for s in missing if s in promoted_set]
                missing = [s for s in missing if s not in promoted_set]

        skill_pct = rp.skill_score(matched, implied, job_skills)

        # Experience match — professional (non-internship) tenure only. Internships
        # are reported separately so the recruiter can weigh them, but they do not
        # count as full-time experience against the requirement.
        breakdown = rp.experience_breakdown(resume_text)
        cand_months = resolve_candidate_months(resume_text, candidate_experience, breakdown)
        intern_months = breakdown.get("internship_months", 0)
        exp_pct = experience_match_pct(cand_months, experience_min, experience_max)

        # Weighted to agree with the offer 'fit score' (skills 60% · experience 40%).
        overall = skill_pct * 0.6 + exp_pct * 0.4

        return {
            "candidate": {
                "name": rp.extract_name(resume_text),
                "email": rp.extract_email(resume_text),
                "phone": rp.extract_phone_number(resume_text),
                "experience_years": round(cand_months / 12, 1),
                "internship_years": round(intern_months / 12, 1),
            },
            "matched_skills": matched,
            "implied_skills": implied,
            "missing_skills": missing,
            "required_skills": job_skills,
            "skill_match_percentage": round(skill_pct, 1),
            "experience_match_percentage": round(exp_pct, 1),
            "overall_match_percentage": round(overall, 1),
            "ai_used": self.gemini_client.available,
        }

    def match_candidate_record(
        self,
        candidate_id: int,
        candidate_name: Optional[str],
        candidate_email: Optional[str],
        candidate_status: Optional[str],
        candidate_recruiter: Optional[str],
        candidate_experience: Optional[str],
        resume_bytes: Optional[bytes],
        job_skills: List[str],
        experience_min: Optional[str],
        experience_max: Optional[str],
    ) -> tuple[Optional[dict], Optional[dict]]:
        """Scores a single ATS candidate row.

        Returns (result, None) on success, or (None, skipped) if skipped.
        Preserves legacy partial-failure semantics:
          - No resume -> skipped: "No résumé on file"
          - Text extraction error -> skipped: outcome["error"]
          - Successful parse -> enriched candidate result
        """
        if resume_bytes is None:
            return None, {
                "candidate_id": candidate_id,
                "name": candidate_name or f"#{candidate_id}",
                "reason": "No résumé on file",
            }

        outcome = self.match_resume_to_job(
            resume_bytes=resume_bytes,
            job_skills=job_skills,
            experience_min=experience_min,
            experience_max=experience_max,
            candidate_experience=candidate_experience,
        )

        if outcome.get("error"):
            return None, {
                "candidate_id": candidate_id,
                "name": candidate_name or f"#{candidate_id}",
                "reason": outcome["error"],
            }

        result = {
            **outcome,
            "candidate_id": candidate_id,
            "name": candidate_name or outcome.get("candidate", {}).get("name") or f"#{candidate_id}",
            "email": candidate_email,
            "status": candidate_status,
            "recruiter": candidate_recruiter,
            "stored_experience": candidate_experience,
        }
        return result, None

