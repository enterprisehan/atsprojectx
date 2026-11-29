"""Response DTOs."""
from app.dto.response.api_response import ApiResponse
from app.dto.response.batch_match_response import (
    BatchCandidateResult,
    BatchJobSummary,
    BatchMatchResult,
    BatchSkippedCandidate,
)
from app.dto.response.error_response import ApiErrorResponse
from app.dto.response.market_salary_response import MarketSalaryResult
from app.dto.response.match_response import CandidateMatchSummary, MatchResult
from app.dto.response.parse_resume_response import ParseResumeResult
from app.dto.response.questions_response import QuestionSection, QuestionsResult

__all__ = [
    "ApiResponse",
    "ApiErrorResponse",
    "BatchCandidateResult",
    "BatchJobSummary",
    "BatchMatchResult",
    "BatchSkippedCandidate",
    "CandidateMatchSummary",
    "MarketSalaryResult",
    "MatchResult",
    "ParseResumeResult",
    "QuestionSection",
    "QuestionsResult",
]
