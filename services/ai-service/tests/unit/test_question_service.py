"""Unit tests for QuestionService, markdown parser, and parity with legacy AIService."""
from __future__ import annotations

import importlib.util
import os
import sys
import types
from unittest.mock import MagicMock, patch

import pytest

from app.client.gemini_client import GeminiClient
from app.service.question_service import QuestionService, structure_questions
from app.service import resume_parser as rp


class TestStructureQuestions:
    """Tests for structure_questions markdown parser."""

    def test_empty_text_returns_empty_list(self):
        assert structure_questions("") == []
        assert structure_questions("   \n\n  ") == []

    def test_text_without_colons_returns_empty_list(self):
        text = "Here are some questions\n1. Tell me about yourself\n2. What is Python?"
        assert structure_questions(text) == []

    def test_parses_single_heading_with_subcategories_and_questions(self):
        raw = (
            "Python Technical Questions:\n"
            "**Core Concepts**\n"
            "What is GIL in Python?\n"
            "Explain list comprehension vs generators.\n"
            "**Web Frameworks**\n"
            "How does FastAPI handle dependency injection?\n"
        )
        sections = structure_questions(raw)
        assert len(sections) == 1
        assert sections[0]["heading"] == "Python Technical Questions"
        questions = sections[0]["questions"]
        assert "Core Concepts" in questions
        assert questions["Core Concepts"] == [
            "What is GIL in Python?",
            "Explain list comprehension vs generators.",
        ]
        assert "Web Frameworks" in questions
        assert questions["Web Frameworks"] == [
            "How does FastAPI handle dependency injection?",
        ]

    def test_parses_multiple_headings_and_strips_markdown_hashes(self):
        raw = (
            "### Backend Architecture:\n"
            "**Microservices**\n"
            "What is saga pattern?\n"
            "## Database Systems:\n"
            "**PostgreSQL**\n"
            "What are B-Tree indexes?\n"
        )
        sections = structure_questions(raw)
        assert len(sections) == 2
        assert sections[0]["heading"] == "Backend Architecture"
        assert sections[0]["questions"]["Microservices"] == ["What is saga pattern?"]
        assert sections[1]["heading"] == "Database Systems"
        assert sections[1]["questions"]["PostgreSQL"] == ["What are B-Tree indexes?"]

    def test_json_payload_returns_empty_sections(self):
        json_raw = '[{"topic":"Python","qa":[{"q":"What is GIL?","a":"Global interpreter lock"}]}]'
        assert structure_questions(json_raw) == []


class TestQuestionService:
    """Tests for QuestionService business logic and degradation paths."""

    @pytest.fixture
    def sample_resume_bytes(self):
        return (
            "Alex Mercer\n"
            "alex@example.com | 1234567890\n"
            "Experience:\n"
            "Senior Backend Engineer at TechCorp\n"
            "Jan 2020 - Present\n"
            "Developed REST APIs using Python, FastAPI, and PostgreSQL.\n"
        ).encode("utf-8")

    def test_empty_resume_returns_no_text_message(self):
        service = QuestionService(gemini_client=GeminiClient(api_key="test-key"))
        result = service.generate_questions(resume_bytes=b"", recruiter_prompt="Prompt")
        assert result["available"] is True
        assert result["sections"] == []
        assert result["message"] == "No text found in resume"

    def test_ai_not_configured_returns_unconfigured_message(self, sample_resume_bytes):
        service = QuestionService(gemini_client=GeminiClient(api_key=""))
        result = service.generate_questions(resume_bytes=sample_resume_bytes, recruiter_prompt="Prompt")
        assert result["available"] is False
        assert result["sections"] == []
        assert result["message"] == "AI is not configured (set GEMINI_API_KEY)."

    def test_empty_ai_response_returns_empty_response_message(self, sample_resume_bytes):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = ""

        service = QuestionService(gemini_client=mock_gemini)
        result = service.generate_questions(resume_bytes=sample_resume_bytes, recruiter_prompt="Prompt")
        assert result["available"] is True
        assert result["sections"] == []
        assert result["message"] == "Empty response from AI."

    def test_successful_markdown_generation(self, sample_resume_bytes):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_markdown = (
            "Technical Questions:\n"
            "**FastAPI**\n"
            "What is Depends in FastAPI?\n"
        )
        mock_gemini.generate_text.return_value = mock_markdown

        service = QuestionService(gemini_client=mock_gemini)
        result = service.generate_questions(
            resume_bytes=sample_resume_bytes,
            recruiter_prompt="Focus on FastAPI",
        )
        assert result["available"] is True
        assert "message" not in result
        assert len(result["sections"]) == 1
        assert result["sections"][0]["heading"] == "Technical Questions"
        assert result["sections"][0]["questions"]["FastAPI"] == ["What is Depends in FastAPI?"]
        assert result["raw"] == mock_markdown

        # Verify prompt format: "{recruiter_prompt}\n\n{resume_text}"
        call_prompt = mock_gemini.generate_text.call_args[0][0]
        assert call_prompt.startswith("Focus on FastAPI\n\nAlex Mercer")

    def test_successful_json_generation_retains_raw(self, sample_resume_bytes):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_json = '[{"topic":"Python","qa":[{"q":"What is GIL?","a":"Global Interpreter Lock."}]}]'
        mock_gemini.generate_text.return_value = mock_json

        service = QuestionService(gemini_client=mock_gemini)
        result = service.generate_questions(
            resume_bytes=sample_resume_bytes,
            recruiter_prompt="Return JSON",
        )
        assert result["available"] is True
        assert result["sections"] == []
        assert result["raw"] == mock_json


LEGACY_ATS_AI_SERVICE_PATH = os.environ.get(
    "LEGACY_ATS_AI_SERVICE_PATH",
    r"C:\tooools\ATS-main\backend\app\services\ai_service.py",
)


@pytest.mark.skipif(
    not os.path.exists(LEGACY_ATS_AI_SERVICE_PATH),
    reason=f"Legacy ATS backend file not found at {LEGACY_ATS_AI_SERVICE_PATH}",
)
class TestLegacyQuestionParityVerification:
    """Verifies 100% exact parity with legacy AIService.generate_questions across representative cases."""

    @pytest.fixture
    def legacy_service(self):
        # Bridge legacy imports dynamically
        sys.modules["app.utils"] = types.ModuleType("app.utils")
        sys.modules["app.utils"].resume_parser = rp
        sys.modules["app.config"] = types.ModuleType("app.config")
        sys.modules["app.config"].settings = types.SimpleNamespace(gemini_api_key="dummy-key", gemini_model="gemini-1.5-flash")

        legacy_path = LEGACY_ATS_AI_SERVICE_PATH
        spec = importlib.util.spec_from_file_location("legacy_ai_service_mod_q", legacy_path)
        legacy_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(legacy_mod)
        return legacy_mod.AIService

    @pytest.fixture
    def resume_bytes(self):
        return (
            "Alice Smith\n"
            "alice.smith@example.com | 9876543210\n"
            "Experience:\n"
            "Software Developer at CloudNine\n"
            "Jan 2019 - Present\n"
            "Developed backend services using Python, FastAPI, and PostgreSQL.\n"
        ).encode("utf-8")

    def test_parity_empty_resume(self, legacy_service):
        leg_svc = legacy_service()
        leg_svc._configured = True
        new_svc = QuestionService(gemini_client=GeminiClient(api_key="dummy-key"))

        leg_res = leg_svc.generate_questions(b"", "Test Prompt")
        new_res = new_svc.generate_questions(b"", "Test Prompt")

        assert new_res == leg_res

    def test_parity_unconfigured_ai(self, legacy_service, resume_bytes):
        leg_svc = legacy_service()
        leg_svc._configured = True
        # Set gemini_api_key to empty for unconfigured test
        with patch.object(sys.modules["app.config"].settings, "gemini_api_key", ""):
            leg_res = leg_svc.generate_questions(resume_bytes, "Test Prompt")

        new_svc = QuestionService(gemini_client=GeminiClient(api_key=""))
        new_res = new_svc.generate_questions(resume_bytes, "Test Prompt")

        assert new_res == leg_res

    def test_parity_empty_ai_response(self, legacy_service, resume_bytes):
        leg_svc = legacy_service()
        leg_svc._configured = True
        with patch.object(leg_svc, "_generate", return_value=""):
            leg_res = leg_svc.generate_questions(resume_bytes, "Test Prompt")

        mock_gem = MagicMock(spec=GeminiClient)
        mock_gem.available = True
        mock_gem.generate_text.return_value = ""
        new_svc = QuestionService(gemini_client=mock_gem)
        new_res = new_svc.generate_questions(resume_bytes, "Test Prompt")

        assert new_res == leg_res

    def test_parity_structured_markdown_output(self, legacy_service, resume_bytes):
        sample_output = (
            "Core Python:\n"
            "**Data Structures**\n"
            "Explain difference between tuple and list.\n"
            "What is time complexity of dict lookup?\n"
            "**Concurrency**\n"
            "Explain threading vs multiprocessing.\n"
            "Web APIs:\n"
            "**FastAPI**\n"
            "How does Pydantic validation work?\n"
        )

        leg_svc = legacy_service()
        leg_svc._configured = True
        with patch.object(leg_svc, "_generate", return_value=sample_output):
            leg_res = leg_svc.generate_questions(resume_bytes, "Sample Prompt")

        mock_gem = MagicMock(spec=GeminiClient)
        mock_gem.available = True
        mock_gem.generate_text.return_value = sample_output
        new_svc = QuestionService(gemini_client=mock_gem)
        new_res = new_svc.generate_questions(resume_bytes, "Sample Prompt")

        assert new_res == leg_res
