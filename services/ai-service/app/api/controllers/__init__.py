"""API controllers."""
from app.api.controllers.auth_test_controller import router as auth_test_router
from app.api.controllers.health_controller import router as health_router
from app.api.controllers.market_salary_controller import router as market_salary_router
from app.api.controllers.match_controller import router as match_router
from app.api.controllers.questions_controller import router as questions_router
from app.api.controllers.resume_controller import router as resume_router

__all__ = [
    "auth_test_router",
    "health_router",
    "market_salary_router",
    "match_router",
    "questions_router",
    "resume_router",
]
