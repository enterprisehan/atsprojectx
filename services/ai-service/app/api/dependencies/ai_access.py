"""Per-endpoint access guards for /api/v1/ai/**.

Permission sets match the legacy ``backend_python/app/api/v1/ai.py`` guards,
and every guard also charges the caller's AI request budget.
"""
from __future__ import annotations

from app.api.dependencies.auth import require_any_permission
from app.core.rate_limit import rate_limited

CANDIDATE_CREATE = "candidate.create"
CANDIDATE_EDIT = "candidate.edit"
CANDIDATE_SCREEN = "candidate.screen"
CANDIDATE_VIEW = "candidate.view"
INTERVIEW_SCHEDULE = "interview.schedule"
OFFER_MANAGE = "offer.manage"

PARSE_RESUME_PERMISSIONS = (CANDIDATE_CREATE, CANDIDATE_EDIT, CANDIDATE_SCREEN, CANDIDATE_VIEW)
MATCH_PERMISSIONS = (CANDIDATE_SCREEN, CANDIDATE_VIEW)
QUESTIONS_PERMISSIONS = (CANDIDATE_SCREEN, INTERVIEW_SCHEDULE, CANDIDATE_VIEW)
MARKET_SALARY_PERMISSIONS = (CANDIDATE_SCREEN, CANDIDATE_VIEW, OFFER_MANAGE)

parse_resume_access = rate_limited(require_any_permission(*PARSE_RESUME_PERMISSIONS))
match_access = rate_limited(require_any_permission(*MATCH_PERMISSIONS))
questions_access = rate_limited(require_any_permission(*QUESTIONS_PERMISSIONS))
market_salary_access = rate_limited(require_any_permission(*MARKET_SALARY_PERMISSIONS))
