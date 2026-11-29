"""External client integrations."""
from app.client.candidate_client import CandidateClient
from app.client.gemini_client import GeminiClient
from app.client.job_client import JobClient

__all__ = ["CandidateClient", "GeminiClient", "JobClient"]
