"""Domain models."""
from app.model.auth_user import AuthenticatedUser
from app.model.candidate_dto import CandidateDto
from app.model.job_dto import JobDto

__all__ = ["AuthenticatedUser", "CandidateDto", "JobDto"]
