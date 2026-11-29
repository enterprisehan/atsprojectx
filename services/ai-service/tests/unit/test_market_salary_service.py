"""Unit tests for MarketSalaryService and parity with legacy AIService.market_salary."""
from __future__ import annotations

import importlib.util
import os
import sys
import types
from unittest.mock import MagicMock, patch

import pytest

from app.client.gemini_client import GeminiClient
from app.service.market_salary_service import MarketSalaryService
from app.service import resume_parser as rp


class TestMarketSalaryPrompt:
    """Verifies that the prompt composition matches the legacy prompt template exactly."""

    def test_prompt_includes_all_candidate_attributes(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = '{"currency":"INR","market_min":1000000,"median":1200000,"market_max":1500000,"demand":"High","insight":"High demand"}'

        service = MarketSalaryService(gemini_client=mock_gemini)
        service.estimate_market_salary(
            role="Lead Data Engineer",
            skills="Spark, Kafka, Python",
            experience="7",
            location="Bengaluru",
            current_ctc="18 LPA",
            currency="INR",
        )

        prompt = mock_gemini.generate_text.call_args[0][0]
        assert "Role: Lead Data Engineer" in prompt
        assert "Key skills: Spark, Kafka, Python" in prompt
        assert "Experience: 7 years" in prompt
        assert "Location: Bengaluru" in prompt
        assert "Candidate current CTC: 18 LPA" in prompt
        assert '{"currency":"INR"' in prompt
        assert "compensation analyst for the tech job market in Bengaluru" in prompt

    def test_prompt_defaults_when_optional_fields_are_none(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = '{"currency":"USD","market_min":90000,"median":110000,"market_max":130000,"demand":"Medium","insight":"Moderate demand"}'

        service = MarketSalaryService(gemini_client=mock_gemini)
        service.estimate_market_salary(
            role="DevOps Engineer",
            skills=None,
            experience=None,
            location=None,
            current_ctc=None,
            currency="USD",
        )

        prompt = mock_gemini.generate_text.call_args[0][0]
        assert "Role: DevOps Engineer" in prompt
        assert "Key skills: N/A" in prompt
        assert "Experience: N/A years" in prompt
        assert "Location: India" in prompt
        assert "Candidate current CTC: unknown" in prompt
        assert '{"currency":"USD"' in prompt
        assert "compensation analyst for the tech job market in India" in prompt


class TestMarketSalaryExecution:
    """Verifies business logic, graceful fallbacks, and response parsing."""

    def test_unconfigured_ai_returns_unconfigured_message(self):
        service = MarketSalaryService(gemini_client=GeminiClient(api_key=""))
        result = service.estimate_market_salary(role="Java Developer")
        assert result == {
            "available": False,
            "message": "AI is not configured (set GEMINI_API_KEY).",
        }

    def test_empty_response_returns_empty_response_message(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = ""

        service = MarketSalaryService(gemini_client=mock_gemini)
        result = service.estimate_market_salary(role="Frontend Developer")
        assert result == {
            "available": True,
            "message": "Empty response from AI.",
        }

    def test_no_json_found_returns_parse_error_message(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = "Sorry, I am unable to estimate salary for this position."

        service = MarketSalaryService(gemini_client=mock_gemini)
        result = service.estimate_market_salary(role="Product Manager")
        assert result == {
            "available": True,
            "message": "Could not parse the market estimate.",
        }

    def test_malformed_json_returns_parse_error_message(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        mock_gemini.generate_text.return_value = "{currency: 'INR', market_min: invalid_json}"

        service = MarketSalaryService(gemini_client=mock_gemini)
        result = service.estimate_market_salary(role="QA Engineer")
        assert result == {
            "available": True,
            "message": "Could not parse the market estimate.",
        }

    def test_successful_parsing_of_markdown_wrapped_json(self):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        ai_output = (
            "Here is the market salary breakdown:\n"
            "```json\n"
            "{\n"
            '  "currency": "INR",\n'
            '  "market_min": 1400000,\n'
            '  "median": 1800000,\n'
            '  "market_max": 2200000,\n'
            '  "demand": "High",\n'
            '  "insight": "Python and FastAPI engineers in Bengaluru command high compensation."\n'
            "}\n"
            "```\n"
        )
        mock_gemini.generate_text.return_value = ai_output

        service = MarketSalaryService(gemini_client=mock_gemini)
        result = service.estimate_market_salary(
            role="Senior Python Engineer",
            skills="Python, FastAPI, Docker",
            experience="5",
            location="Bengaluru",
            current_ctc="15 LPA",
            currency="INR",
        )

        assert result["available"] is True
        assert result["currency"] == "INR"
        assert result["market_min"] == 1400000
        assert result["median"] == 1800000
        assert result["market_max"] == 2200000
        assert result["demand"] == "High"
        assert "FastAPI" in result["insight"]


LEGACY_ATS_AI_SERVICE_PATH = os.environ.get(
    "LEGACY_ATS_AI_SERVICE_PATH",
    r"C:\tooools\ATS-main\backend\app\services\ai_service.py",
)


@pytest.mark.skipif(
    not os.path.exists(LEGACY_ATS_AI_SERVICE_PATH),
    reason=f"Legacy ATS backend file not found at {LEGACY_ATS_AI_SERVICE_PATH}",
)
class TestLegacyMarketSalaryParity:
    """Verifies 100% exact parity with legacy AIService.market_salary."""

    @pytest.fixture
    def legacy_service(self):
        sys.modules["app.utils"] = types.ModuleType("app.utils")
        sys.modules["app.utils"].resume_parser = rp
        sys.modules["app.config"] = types.ModuleType("app.config")
        sys.modules["app.config"].settings = types.SimpleNamespace(
            gemini_api_key="dummy-key", gemini_model="gemini-1.5-flash"
        )

        legacy_path = LEGACY_ATS_AI_SERVICE_PATH
        spec = importlib.util.spec_from_file_location("legacy_ai_service_mod_salary", legacy_path)
        legacy_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(legacy_mod)
        return legacy_mod.AIService

    def test_parity_unconfigured_ai(self, legacy_service):
        leg_svc = legacy_service()
        leg_svc._configured = True
        with patch.object(sys.modules["app.config"].settings, "gemini_api_key", ""):
            leg_res = leg_svc.market_salary("Go Developer", "Go, GRPC", "4", "Remote", "15 LPA", "USD")

        new_svc = MarketSalaryService(gemini_client=GeminiClient(api_key=""))
        new_res = new_svc.estimate_market_salary("Go Developer", "Go, GRPC", "4", "Remote", "15 LPA", "USD")

        assert new_res == leg_res

    def test_parity_empty_ai_response(self, legacy_service):
        leg_svc = legacy_service()
        leg_svc._configured = True
        with patch.object(leg_svc, "_generate", return_value=""):
            leg_res = leg_svc.market_salary("QA Lead", "Selenium", "6", "Pune", None, "INR")

        mock_gem = MagicMock(spec=GeminiClient)
        mock_gem.available = True
        mock_gem.generate_text.return_value = ""
        new_svc = MarketSalaryService(gemini_client=mock_gem)
        new_res = new_svc.estimate_market_salary("QA Lead", "Selenium", "6", "Pune", None, "INR")

        assert new_res == leg_res

    def test_parity_unparseable_ai_response(self, legacy_service):
        leg_svc = legacy_service()
        leg_svc._configured = True
        raw_text = "I cannot provide salary data for that role."
        with patch.object(leg_svc, "_generate", return_value=raw_text):
            leg_res = leg_svc.market_salary("SRE", "Linux", "3", "Hyderabad", "10 LPA", "INR")

        mock_gem = MagicMock(spec=GeminiClient)
        mock_gem.available = True
        mock_gem.generate_text.return_value = raw_text
        new_svc = MarketSalaryService(gemini_client=mock_gem)
        new_res = new_svc.estimate_market_salary("SRE", "Linux", "3", "Hyderabad", "10 LPA", "INR")

        assert new_res == leg_res

    def test_parity_valid_json_response(self, legacy_service):
        sample_json = (
            '{"currency":"INR","market_min":1200000,"median":1500000,'
            '"market_max":1900000,"demand":"High","insight":"Consistently high demand for Full Stack."}'
        )
        leg_svc = legacy_service()
        leg_svc._configured = True
        with patch.object(leg_svc, "_generate", return_value=sample_json):
            leg_res = leg_svc.market_salary("Full Stack", "React, Node", "5", "Bengaluru", "12 LPA", "INR")

        mock_gem = MagicMock(spec=GeminiClient)
        mock_gem.available = True
        mock_gem.generate_text.return_value = sample_json
        new_svc = MarketSalaryService(gemini_client=mock_gem)
        new_res = new_svc.estimate_market_salary("Full Stack", "React, Node", "5", "Bengaluru", "12 LPA", "INR")

        assert new_res == leg_res
