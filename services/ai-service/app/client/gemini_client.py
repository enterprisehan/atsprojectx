"""Google Gemini AI client wrapper for skill intelligence and expansion."""
from __future__ import annotations

import json
import logging
import re
from typing import ClassVar, List, Optional

from app.config.settings import get_settings

logger = logging.getLogger(__name__)


class GeminiClient:
    """Wrapper around Google Gemini API.

    Gracefully degrades to an inert fallback if GEMINI_API_KEY is not configured
    or if API calls fail, timeout, or return unparseable text.
    """

    # Sub-skill expansions keyed by lowercase skill name.
    # Shared across instances so repeated checks in batch or single matches
    # do not re-query Gemini for identical skills.
    _sub_skill_cache: ClassVar[dict[str, List[str]]] = {}
    _SUB_SKILL_CACHE_MAX: ClassVar[int] = 500

    def __init__(self, api_key: Optional[str] = None, model_name: Optional[str] = None) -> None:
        settings = get_settings()
        self._api_key = api_key if api_key is not None else (settings.gemini_api_key or "")
        self._model_name = model_name or settings.gemini_model
        self._model = None
        self._configured = False

    @property
    def available(self) -> bool:
        """Indicates if the Gemini API is configured and eligible to be called."""
        return bool(self._api_key and self._api_key.strip())

    def _get_model(self):
        """Lazily configures and returns the GenerativeModel, or None if unavailable."""
        if not self.available:
            return None
        if self._model is None and not self._configured:
            self._configured = True
            try:
                import google.generativeai as genai
                genai.configure(api_key=self._api_key)
                self._model = genai.GenerativeModel(self._model_name)
            except Exception as exc:
                logger.warning("Failed to configure Google Gemini GenerativeModel: %s", type(exc).__name__)
                self._model = None
        return self._model

    def generate_text(self, prompt: str) -> str:
        """Executes a text generation prompt.

        Returns an empty string on any failure, timeout, or missing configuration.
        """
        model = self._get_model()
        if model is None:
            return ""
        try:
            response = model.generate_content(prompt)
            return getattr(response, "text", "") or ""
        except Exception as exc:
            logger.warning("Gemini content generation failed: %s", type(exc).__name__)
            return ""

    def skill_match_via_gemini(self, resume_text: str, missing_skills: List[str]) -> List[str]:
        """Discovers if any missing skill can be credited via sub-skill expansion in resume text."""
        low = resume_text.lower()
        matched = set(s for s in missing_skills if s.lower() in low)  # direct lowercase check first
        for skill in missing_skills:
            if skill in matched:
                continue
            for sub in self._sub_skills(skill):
                if sub and sub.lower() in low:
                    matched.add(skill)
                    break
        return list(matched)

    def _sub_skills(self, skill: str) -> List[str]:
        key = skill.strip().lower()
        cached = self._sub_skill_cache.get(key)
        if cached is not None:
            return cached

        result = self._fetch_sub_skills(skill)
        # Cache the result (even if empty) to prevent repeated roundtrips for the same skill
        if len(self._sub_skill_cache) >= self._SUB_SKILL_CACHE_MAX:
            self._sub_skill_cache.clear()
        self._sub_skill_cache[key] = result
        return result

    def _fetch_sub_skills(self, skill: str) -> List[str]:
        prompt = (
            f"With the following skill: {skill}, outline 30 prerequisite technical "
            "skills and related branches. Exclude soft skills. Structure as:\n"
            f"sub_categories = {{'{skill}': ['Topic1', 'Topic2', ...]}}"
        )
        text = self.generate_text(prompt)
        if not text:
            return []
        m = re.search(r"sub_categories\s*=\s*({.*})", text, re.DOTALL)
        if not m:
            return []
        try:
            data = json.loads(m.group(1).replace("'", '"'))
            for _k, v in data.items():
                return [str(item).strip() for item in v]
        except Exception:
            return []
        return []
