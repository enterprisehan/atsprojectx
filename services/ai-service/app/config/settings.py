"""Validated application configuration loaded from environment or .env file."""
from __future__ import annotations

from functools import lru_cache
from pathlib import Path
from typing import Optional

from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric.rsa import RSAPublicKey
from pydantic import AliasChoices, Field, field_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


DEVELOPMENT_ENVIRONMENTS = frozenset({"development", "dev", "local", "test"})


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
        case_sensitive=False,
    )

    # Server settings
    server_host: str = Field(default="0.0.0.0", alias="SERVER_HOST")
    server_port: int = Field(default=8088, alias="SERVER_PORT")
    # Fail closed: unset or unrecognised means production. Only the names in
    # DEVELOPMENT_ENVIRONMENTS turn on /docs, /redoc, /openapi.json and /api/v1/auth-test.
    app_env: str = Field(default="production", alias="APP_ENV")
    debug: bool = Field(default=False, alias="DEBUG")

    @field_validator("debug", mode="before")
    @classmethod
    def parse_debug(cls, v):
        if isinstance(v, str):
            return v.strip().lower() in {"true", "1", "yes", "on", "debug"}
        return bool(v)
    log_level: str = Field(default="INFO", alias="LOG_LEVEL")

    # JWT Authentication settings
    # Can be an inline PEM string, absolute path, or relative path to public_key.pem
    auth_jwt_public_key: str = Field(
        default="keys/public_key.pem",
        validation_alias=AliasChoices("AUTH_JWT_PUBLIC_KEY", "AUTH_JWT_PUBLIC_KEY_PATH"),
    )

    # Inter-service URLs
    auth_service_url: str = Field(default="http://localhost:8081", alias="AUTH_SERVICE_URL")
    job_service_url: str = Field(default="http://localhost:8082", alias="JOB_SERVICE_URL")
    candidate_service_url: str = Field(default="http://localhost:8083", alias="CANDIDATE_SERVICE_URL")
    document_service_url: str = Field(default="http://localhost:8085", alias="DOCUMENT_SERVICE_URL")

    # Google Gemini settings (for subsequent phases)
    gemini_api_key: Optional[str] = Field(default="", alias="GEMINI_API_KEY")
    gemini_model: str = Field(default="gemini-flash-lite-latest", alias="GEMINI_MODEL")

    # Comma-separated browser origins allowed to call this service directly.
    # Empty (default): no CORS headers. "*" is rejected because cookies are credentials.
    cors_allowed_origins: str = Field(default="", alias="AI_CORS_ALLOWED_ORIGINS")

    # Per-caller request budget for /api/v1/ai/** (legacy ai_rate_limit: 20 per 60 s).
    # Counted per tenant, user and endpoint, in this process only.
    ai_rate_limit_requests: int = Field(default=20, ge=1, alias="AI_RATE_LIMIT_REQUESTS")
    ai_rate_limit_window_seconds: int = Field(default=60, ge=1, alias="AI_RATE_LIMIT_WINDOW_SECONDS")

    # Client timeouts
    http_connect_timeout: float = Field(default=3.0, alias="HTTP_CONNECT_TIMEOUT")
    http_read_timeout: float = Field(default=15.0, alias="HTTP_READ_TIMEOUT")

    def development_endpoints_enabled(self) -> bool:
        """True only for an explicitly named development or test environment."""
        return (self.app_env or "").strip().lower() in DEVELOPMENT_ENVIRONMENTS

    def cors_allowed_origin_list(self) -> list[str]:
        origins = [o.strip() for o in (self.cors_allowed_origins or "").split(",") if o.strip()]
        if "*" in origins:
            raise ValueError("AI_CORS_ALLOWED_ORIGINS must list explicit origins, not '*'.")
        return origins

    def get_public_key_pem(self) -> str:
        """Resolves the RSA public key PEM string from inline value or file."""
        raw = (self.auth_jwt_public_key or "").strip()
        if not raw:
            # Fall back to default location relative to project root
            raw = "keys/public_key.pem"

        if raw.startswith("-----BEGIN"):
            return raw

        path = Path(raw)
        if not path.is_absolute():
            # Try relative to working directory first
            if path.exists():
                return path.read_text(encoding="utf-8")
            # Try relative to services/ai-service directory
            service_root = Path(__file__).resolve().parent.parent.parent
            candidate_path = service_root / raw
            if candidate_path.exists():
                return candidate_path.read_text(encoding="utf-8")

        if path.exists():
            return path.read_text(encoding="utf-8")

        raise FileNotFoundError(
            f"JWT public key not found at '{raw}'. Configure AUTH_JWT_PUBLIC_KEY with a valid path or inline PEM."
        )

    def load_public_key(self) -> RSAPublicKey:
        """Loads and parses the RSA public key for RS256 token verification."""
        pem_text = self.get_public_key_pem()
        public_key = serialization.load_pem_public_key(pem_text.encode("utf-8"))
        if not isinstance(public_key, RSAPublicKey):
            raise TypeError("Configured public key is not an RSA public key.")
        return public_key


@lru_cache()
def get_settings() -> Settings:
    """Returns cached Settings instance."""
    return Settings()
