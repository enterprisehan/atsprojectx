"""Unit tests for MatchingService, GeminiClient, and scoring formulas."""
from __future__ import annotations

import importlib.util
import os
import sys
import types
from unittest.mock import MagicMock, patch

import pytest

from app.client.gemini_client import GeminiClient
from app.service.matching_service import (
    MatchingService,
    experience_match_pct,
    resolve_candidate_months,
)
from app.service import resume_parser as rp


class TestMatchingFormulas:
    """Tests for individual scoring helper functions."""

    def test_experience_match_proportional_when_below_minimum(self):
        # 3 years (36 months) candidate against 6 years (72 months) minimum
        score = experience_match_pct(cand_months=36, exp_min="6", exp_max="8")
        assert score == 50.0

    def test_experience_match_full_credit_when_meeting_or_exceeding_minimum(self):
        # 5 years candidate against 5 years minimum
        assert experience_match_pct(cand_months=60, exp_min="5", exp_max="7") == 100.0
        # 8 years candidate against 5 years minimum
        assert experience_match_pct(cand_months=96, exp_min="5", exp_max="7") == 100.0

    def test_experience_match_full_credit_when_minimum_unspecified(self):
        assert experience_match_pct(cand_months=24, exp_min=None, exp_max="5") == 100.0
        assert experience_match_pct(cand_months=24, exp_min="", exp_max="") == 100.0
        assert experience_match_pct(cand_months=24, exp_min="invalid", exp_max="invalid") == 100.0

    def test_resolve_candidate_months_prefers_explicit_experience(self):
        months = resolve_candidate_months(
            resume_text="Some text",
            candidate_experience="3.5",
            breakdown={"professional_months": 24, "internship_months": 6},
        )
        assert months == 42  # 3.5 * 12

    def test_resolve_candidate_months_uses_breakdown_when_no_explicit_experience(self):
        months = resolve_candidate_months(
            resume_text="Some text",
            candidate_experience=None,
            breakdown={"professional_months": 36, "internship_months": 12},
        )
        assert months == 36

    def test_skill_score_credits_matched_fully_and_implied_half(self):
        required = ["Python", "FastAPI", "REST APIs", "Docker"]
        matched = ["Python", "FastAPI"]  # 2.0 pts
        implied = ["REST APIs"]           # 0.5 pts
        # (2.0 + 0.5) / 4.0 * 100 = 62.5%
        score = rp.skill_score(matched, implied, required)
        assert score == 62.5

    def test_skill_score_empty_required_returns_zero(self):
        assert rp.skill_score(["Python"], [], []) == 0.0


class TestGeminiClient:
    """Tests for GeminiClient configuration, fallback, and sub-skill cache."""

    def test_available_is_false_when_api_key_empty(self):
        client = GeminiClient(api_key="")
        assert client.available is False

    def test_available_is_true_when_api_key_provided(self):
        client = GeminiClient(api_key="test-api-key")
        assert client.available is True

    def test_generate_text_returns_empty_when_unavailable(self):
        client = GeminiClient(api_key="")
        assert client.generate_text("test prompt") == ""

    def test_generate_text_catches_api_exceptions_gracefully(self):
        client = GeminiClient(api_key="test-key")
        mock_model = MagicMock()
        mock_model.generate_content.side_effect = RuntimeError("API error")
        client._model = mock_model
        client._configured = True

        assert client.generate_text("prompt") == ""

    def test_sub_skills_caching(self):
        client = GeminiClient(api_key="test-key")
        GeminiClient._sub_skill_cache.clear()

        with patch.object(client, "_fetch_sub_skills", return_value=["numpy", "pandas"]) as mock_fetch:
            res1 = client._sub_skills("python")
            res2 = client._sub_skills("PYTHON")

            assert res1 == ["numpy", "pandas"]
            assert res2 == ["numpy", "pandas"]
            assert mock_fetch.call_count == 1  # Second call was served from cache

    def test_fetch_sub_skills_parses_valid_json_response(self):
        client = GeminiClient(api_key="test-key")
        sample_response = (
            "Here are the skills:\n"
            "sub_categories = {'Python': ['Pandas', 'NumPy', 'AsyncIO']}\n"
            "Hope this helps!"
        )
        with patch.object(client, "generate_text", return_value=sample_response):
            skills = client._fetch_sub_skills("Python")
            assert skills == ["Pandas", "NumPy", "AsyncIO"]

    def test_fetch_sub_skills_handles_malformed_response(self):
        client = GeminiClient(api_key="test-key")
        with patch.object(client, "generate_text", return_value="Not a structured output"):
            assert client._fetch_sub_skills("Python") == []

    def test_skill_match_via_gemini_promotes_skill_when_sub_skill_found(self):
        client = GeminiClient(api_key="test-key")
        resume_text = "I have extensive experience working with pandas and numpy for data pipelines."

        def fake_sub_skills(skill: str):
            if skill.lower() == "python":
                return ["pandas", "scipy"]
            return ["zookeeper", "flume"]

        with patch.object(client, "_sub_skills", side_effect=fake_sub_skills):
            promoted = client.skill_match_via_gemini(resume_text, ["Python", "Kafka"])
            assert "Python" in promoted
            assert "Kafka" not in promoted


class TestMatchingService:
    """Tests for MatchingService end-to-end evaluation."""

    @pytest.fixture
    def resume_text(self):
        return (
            "Jane Doe\n"
            "jane.doe@example.com | +1 555-123-4567\n"
            "Experience:\n"
            "Senior Backend Developer at TechCorp\n"
            "Jan 2021 - Present\n"
            "Built microservices using Python and Flask. Designed REST APIs and managed PostgreSQL databases.\n"
            "\n"
            "Intern Software Engineer at StartupInc\n"
            "Jun 2020 - Dec 2020\n"
            "Assisted with front-end React components.\n"
        )

    def test_empty_resume_returns_error(self):
        service = MatchingService(gemini_client=GeminiClient(api_key=""))
        result = service.match_resume_to_job(
            resume_bytes=b"",
            job_skills=["Python"],
            experience_min="2",
            experience_max="5",
        )
        assert result == {"error": "No text found in resume"}

    def test_deterministic_matching_without_gemini(self, resume_text):
        service = MatchingService(gemini_client=GeminiClient(api_key=""))
        required = ["Python", "PostgreSQL", "Docker"]
        result = service.match_resume_to_job(
            resume_bytes=resume_text.encode("utf-8"),
            job_skills=required,
            experience_min="3",
            experience_max="6",
        )

        assert result["ai_used"] is False
        assert "Python" in result["matched_skills"]
        assert "PostgreSQL" in result["matched_skills"]
        assert "Docker" in result["missing_skills"]
        assert result["candidate"]["name"] == "Jane Doe"
        assert result["candidate"]["email"] == "jane.doe@example.com"
        assert result["candidate"]["phone"] == "+15551234567"
        assert result["candidate"]["internship_years"] > 0
        assert result["skill_match_percentage"] == round((2 / 3) * 100, 1)
        # Experience: ~5 years from 2021 to 2026 >= 3 yrs req -> 100%
        assert result["experience_match_percentage"] == 100.0
        expected_overall = round((2 / 3) * 100 * 0.6 + 100.0 * 0.4, 1)
        assert result["overall_match_percentage"] == expected_overall

    def test_gemini_promotion_enhances_score(self, resume_text):
        mock_gemini = MagicMock(spec=GeminiClient)
        mock_gemini.available = True
        # Simulate Gemini discovering that a missing skill (Kafka) is promoted
        mock_gemini.skill_match_via_gemini.return_value = ["Kafka"]

        service = MatchingService(gemini_client=mock_gemini)
        required = ["Python", "Kafka", "Kubernetes"]

        result = service.match_resume_to_job(
            resume_bytes=resume_text.encode("utf-8"),
            job_skills=required,
            experience_min="2",
            experience_max="5",
        )

        assert result["ai_used"] is True
        # Python was matched deterministically, Kafka was promoted by Gemini
        assert "Python" in result["matched_skills"]
        assert "Kafka" in result["matched_skills"]
        assert "Kubernetes" in result["missing_skills"]
        # 2 out of 3 matched -> ~66.7%
        assert result["skill_match_percentage"] == round((2 / 3) * 100, 1)


class TestMatchCandidateRecord:
    """Unit tests for single candidate evaluation within a batch."""

    @pytest.fixture
    def service(self):
        return MatchingService(gemini_client=GeminiClient(api_key=""))

    def test_missing_resume_bytes_returns_skipped_no_resume(self, service):
        res, skipped = service.match_candidate_record(
            candidate_id=101,
            candidate_name="Bob Jones",
            candidate_email="bob@example.com",
            candidate_status="APPLIED",
            candidate_recruiter="Recruiter A",
            candidate_experience="3.0",
            resume_bytes=None,
            job_skills=["Python"],
            experience_min="2",
            experience_max="5",
        )
        assert res is None
        assert skipped == {
            "candidate_id": 101,
            "name": "Bob Jones",
            "reason": "No résumé on file",
        }

    def test_empty_resume_bytes_returns_skipped_unparseable(self, service):
        res, skipped = service.match_candidate_record(
            candidate_id=102,
            candidate_name=None,
            candidate_email=None,
            candidate_status=None,
            candidate_recruiter=None,
            candidate_experience=None,
            resume_bytes=b"",
            job_skills=["Python"],
            experience_min="2",
            experience_max="5",
        )
        assert res is None
        assert skipped == {
            "candidate_id": 102,
            "name": "#102",
            "reason": "No text found in resume",
        }

    def test_successful_match_enriches_candidate_metadata(self, service):
        resume = (
            "Charlie Brown\n"
            "charlie@example.com | 1234567890\n"
            "Experience:\n"
            "Senior Engineer\n"
            "Jan 2020 - Present\n"
            "Python development with FastAPI and Docker\n"
        ).encode("utf-8")

        res, skipped = service.match_candidate_record(
            candidate_id=103,
            candidate_name="Charlie Brown",
            candidate_email="charlie@example.com",
            candidate_status="SHORTLISTED",
            candidate_recruiter="Recruiter B",
            candidate_experience="5.0",
            resume_bytes=resume,
            job_skills=["Python", "Docker"],
            experience_min="3",
            experience_max="6",
        )
        assert skipped is None
        assert res is not None
        assert res["candidate_id"] == 103
        assert res["name"] == "Charlie Brown"
        assert res["email"] == "charlie@example.com"
        assert res["status"] == "SHORTLISTED"
        assert res["recruiter"] == "Recruiter B"
        assert res["stored_experience"] == "5.0"
        assert res["skill_match_percentage"] == 100.0
        assert res["overall_match_percentage"] == 100.0


LEGACY_ATS_AI_SERVICE_PATH = os.environ.get(
    "LEGACY_ATS_AI_SERVICE_PATH",
    r"C:\tooools\ATS-main\backend\app\services\ai_service.py",
)


@pytest.mark.skipif(
    not os.path.exists(LEGACY_ATS_AI_SERVICE_PATH),
    reason=f"Legacy ATS backend file not found at {LEGACY_ATS_AI_SERVICE_PATH}",
)
class TestLegacyParityVerification:
    """Verifies that the new MatchingService produces 100% identical outputs to legacy AIService."""

    def test_parity_with_legacy_ai_service(self):
        # Bridge legacy imports dynamically
        sys.modules["app.utils"] = types.ModuleType("app.utils")
        sys.modules["app.utils"].resume_parser = rp
        sys.modules["app.config"] = types.ModuleType("app.config")
        sys.modules["app.config"].settings = types.SimpleNamespace(gemini_api_key="", gemini_model="")

        legacy_path = LEGACY_ATS_AI_SERVICE_PATH
        spec = importlib.util.spec_from_file_location("legacy_ai_service_mod", legacy_path)
        legacy_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(legacy_mod)
        LegacyAIService = legacy_mod.AIService

        legacy_svc = LegacyAIService()
        new_svc = MatchingService(gemini_client=GeminiClient(api_key=""))

        sample_resume = (
            "Alice Smith\n"
            "alice.smith@example.com | 9876543210\n"
            "Experience:\n"
            "Software Developer at CloudNine\n"
            "Jan 2019 - Present\n"
            "Developed backend services using Python, FastAPI, and PostgreSQL. Integrated REST APIs.\n"
        ).encode("utf-8")

        job_skills = ["Python", "FastAPI", "Docker", "Kubernetes"]
        exp_min = "4"
        exp_max = "7"

        legacy_result = legacy_svc.match_resume_to_job(sample_resume, job_skills, exp_min, exp_max)
        new_result = new_svc.match_resume_to_job(sample_resume, job_skills, exp_min, exp_max)

        # Assert 100% parity across all keys and values
        assert new_result["candidate"] == legacy_result["candidate"]
        assert new_result["matched_skills"] == legacy_result["matched_skills"]
        assert new_result["implied_skills"] == legacy_result["implied_skills"]
        assert new_result["missing_skills"] == legacy_result["missing_skills"]
        assert new_result["required_skills"] == legacy_result["required_skills"]
        assert new_result["skill_match_percentage"] == legacy_result["skill_match_percentage"]
        assert new_result["experience_match_percentage"] == legacy_result["experience_match_percentage"]
        assert new_result["overall_match_percentage"] == legacy_result["overall_match_percentage"]
        assert new_result["ai_used"] == legacy_result["ai_used"]

    def test_batch_matching_parity_with_legacy_logic(self):
        """Simulates legacy batch processing vs migrated batch processing across multiple candidates."""
        legacy_path = LEGACY_ATS_AI_SERVICE_PATH
        spec = importlib.util.spec_from_file_location("legacy_ai_service_mod_batch", legacy_path)
        legacy_mod = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(legacy_mod)
        LegacyAIService = legacy_mod.AIService

        legacy_svc = LegacyAIService()
        new_svc = MatchingService(gemini_client=GeminiClient(api_key=""))

        job_skills = ["Python", "Docker", "PostgreSQL", "React"]
        exp_min = "3"
        exp_max = "5"

        candidates = [
            {
                "id": 1,
                "name": "Full Match",
                "email": "full@example.com",
                "status": "APPLIED",
                "recruiter": "Rec A",
                "experience": "4.0",
                "resume_bytes": (
                    "Full Match\nfull@example.com\nExperience:\nJan 2020 - Present\n"
                    "Proficient in Python, Docker, PostgreSQL, and React.\n"
                ).encode("utf-8"),
            },
            {
                "id": 2,
                "name": "Partial Match",
                "email": "partial@example.com",
                "status": "INTERVIEW",
                "recruiter": "Rec B",
                "experience": "2.0",
                "resume_bytes": (
                    "Partial Match\npartial@example.com\nExperience:\nJan 2023 - Present\n"
                    "Proficient in Python only.\n"
                ).encode("utf-8"),
            },
            {
                "id": 3,
                "name": "No Resume Candidate",
                "email": "noresume@example.com",
                "status": "NEW",
                "recruiter": None,
                "experience": None,
                "resume_bytes": None,
            },
            {
                "id": 4,
                "name": "Corrupted Resume Candidate",
                "email": "corrupt@example.com",
                "status": "NEW",
                "recruiter": None,
                "experience": None,
                "resume_bytes": b"",
            },
        ]

        # 1. Simulate legacy backend/app/api/v1/ai.py batch matching logic
        legacy_results = []
        legacy_skipped = []
        for c in candidates:
            r_bytes = c["resume_bytes"]
            if not r_bytes:  # In legacy Python ATS, if candidate.resume is None
                if r_bytes is None:
                    legacy_skipped.append({"candidate_id": c["id"], "name": c["name"], "reason": "No résumé on file"})
                    continue
                else:
                    outcome = legacy_svc.match_resume_to_job(r_bytes, job_skills, exp_min, exp_max, c["experience"])
                    if outcome.get("error"):
                        legacy_skipped.append({"candidate_id": c["id"], "name": c["name"], "reason": outcome["error"]})
                        continue
            else:
                outcome = legacy_svc.match_resume_to_job(r_bytes, job_skills, exp_min, exp_max, c["experience"])
                if outcome.get("error"):
                    legacy_skipped.append({"candidate_id": c["id"], "name": c["name"], "reason": outcome["error"]})
                    continue

            legacy_results.append({
                **outcome,
                "candidate_id": c["id"],
                "name": c["name"],
                "email": c["email"],
                "status": c["status"],
                "recruiter": c["recruiter"],
                "stored_experience": c["experience"],
            })
        legacy_results.sort(key=lambda r: r["overall_match_percentage"], reverse=True)

        # 2. Migrated MatchingService match_candidate_record
        migrated_results = []
        migrated_skipped = []
        for c in candidates:
            res, skipped = new_svc.match_candidate_record(
                candidate_id=c["id"],
                candidate_name=c["name"],
                candidate_email=c["email"],
                candidate_status=c["status"],
                candidate_recruiter=c["recruiter"],
                candidate_experience=c["experience"],
                resume_bytes=c["resume_bytes"],
                job_skills=job_skills,
                experience_min=exp_min,
                experience_max=exp_max,
            )
            if skipped:
                migrated_skipped.append(skipped)
            if res:
                migrated_results.append(res)
        migrated_results.sort(key=lambda r: r["overall_match_percentage"], reverse=True)

        # Compare parity
        assert len(migrated_results) == len(legacy_results)
        assert len(migrated_skipped) == len(legacy_skipped)
        assert migrated_skipped == legacy_skipped

        for mig, leg in zip(migrated_results, legacy_results):
            assert mig["candidate_id"] == leg["candidate_id"]
            assert mig["name"] == leg["name"]
            assert mig["email"] == leg["email"]
            assert mig["status"] == leg["status"]
            assert mig["recruiter"] == leg["recruiter"]
            assert mig["stored_experience"] == leg["stored_experience"]
            assert mig["matched_skills"] == leg["matched_skills"]
            assert mig["implied_skills"] == leg["implied_skills"]
            assert mig["missing_skills"] == leg["missing_skills"]
            assert mig["skill_match_percentage"] == leg["skill_match_percentage"]
            assert mig["experience_match_percentage"] == leg["experience_match_percentage"]
            assert mig["overall_match_percentage"] == leg["overall_match_percentage"]
            assert mig["ai_used"] == leg["ai_used"]

