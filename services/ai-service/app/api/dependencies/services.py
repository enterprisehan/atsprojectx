"""Service and client factory dependencies for FastAPI dependency injection."""
from __future__ import annotations

from functools import lru_cache

from app.client.candidate_client import CandidateClient
from app.client.gemini_client import GeminiClient
from app.client.job_client import JobClient
from app.service.market_salary_service import MarketSalaryService
from app.service.matching_service import MatchingService
from app.service.question_service import QuestionService


@lru_cache()
def get_gemini_client() -> GeminiClient:
    """Returns singleton GeminiClient instance."""
    return GeminiClient()


def get_job_client() -> JobClient:
    """Returns a JobClient instance connected to Job Service."""
    return JobClient()


def get_candidate_client() -> CandidateClient:
    """Returns a CandidateClient instance connected to Candidate Service."""
    return CandidateClient()


def get_matching_service() -> MatchingService:
    """Returns a MatchingService instance wired with the GeminiClient."""
    return MatchingService(gemini_client=get_gemini_client())


def get_question_service() -> QuestionService:
    """Returns a QuestionService instance wired with the GeminiClient."""
    return QuestionService(gemini_client=get_gemini_client())


def get_market_salary_service() -> MarketSalaryService:
    """Returns a MarketSalaryService instance wired with the GeminiClient."""
    return MarketSalaryService(gemini_client=get_gemini_client())



