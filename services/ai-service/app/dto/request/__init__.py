"""Request DTO schemas."""
from app.dto.request.market_salary_request import MarketSalaryRequest
from app.dto.request.match_batch_request import MatchBatchRequest
from app.dto.request.match_request import MatchRequest
from app.dto.request.parse_resume_request import ParseResumeRequest
from app.dto.request.questions_request import DEFAULT_RECRUITER_PROMPT, QuestionsRequest

__all__ = [
    "DEFAULT_RECRUITER_PROMPT",
    "MarketSalaryRequest",
    "MatchBatchRequest",
    "MatchRequest",
    "ParseResumeRequest",
    "QuestionsRequest",
]
