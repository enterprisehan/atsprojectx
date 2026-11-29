"""Résumé size and DOCX archive-safety regression tests (legacy HIGH-08 / LOW-24)."""
from __future__ import annotations

import base64
import io
import zipfile
from unittest.mock import patch

import pytest
from fastapi.testclient import TestClient

from app.core.rate_limit import SlidingWindowRateLimiter
from app.service import resume_parser as rp

CONTENT_TYPES = (
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
    '<Default Extension="xml" ContentType="application/xml"/></Types>'
)


def _docx(entries: dict[str, bytes], compression: int = zipfile.ZIP_DEFLATED) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=compression) as zf:
        for name, data in entries.items():
            zf.writestr(name, data)
    return buf.getvalue()


def _valid_docx(text: str = "Jane Doe Python") -> bytes:
    body = (
        '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
        f"<w:body><w:p><w:r><w:t>{text}</w:t></w:r></w:p></w:body></w:document>"
    ).encode()
    return _docx({"[Content_Types].xml": CONTENT_TYPES.encode(), "word/document.xml": body})


class TestValidateDocxArchive:
    def test_well_formed_docx_is_accepted(self):
        assert rp.validate_docx_archive(_valid_docx()) == (True, "valid")

    def test_high_compression_ratio_is_rejected(self):
        bomb = _docx({"[Content_Types].xml": CONTENT_TYPES.encode(), "word/document.xml": b"\0" * (5 * 1024 * 1024)})
        ok, reason = rp.validate_docx_archive(bomb)
        assert not ok
        assert "compression ratio" in reason

    def test_oversized_entry_is_rejected(self):
        # Stored (no compression) keeps the ratio at 1, so the size bound is what trips.
        big = _docx(
            {"[Content_Types].xml": CONTENT_TYPES.encode(), "word/document.xml": b"a" * (26 * 1024 * 1024)},
            compression=zipfile.ZIP_STORED,
        )
        ok, reason = rp.validate_docx_archive(big)
        assert not ok
        assert "too large" in reason

    def test_total_inflated_size_is_rejected(self):
        entries = {"[Content_Types].xml": CONTENT_TYPES.encode()}
        for i in range(3):
            entries[f"word/media/part{i}.bin"] = b"b" * (21 * 1024 * 1024)
        ok, reason = rp.validate_docx_archive(_docx(entries, compression=zipfile.ZIP_STORED))
        assert not ok
        assert "too much data" in reason

    def test_too_many_entries_is_rejected(self):
        entries = {"[Content_Types].xml": CONTENT_TYPES.encode()}
        entries.update({f"word/p{i}.xml": b"x" for i in range(rp._DOCX_MAX_ENTRIES + 1)})
        ok, reason = rp.validate_docx_archive(_docx(entries, compression=zipfile.ZIP_STORED))
        assert not ok
        assert "too many entries" in reason

    def test_missing_content_types_is_rejected(self):
        ok, reason = rp.validate_docx_archive(_docx({"word/document.xml": b"<w:document/>"}))
        assert not ok
        assert "Content_Types" in reason

    def test_corrupt_zip_is_rejected(self):
        ok, reason = rp.validate_docx_archive(b"PK\x03\x04" + b"\x00" * 64)
        assert not ok


class TestExtractTextGuards:
    def test_docx_bomb_is_never_inflated(self):
        bomb = _docx({"[Content_Types].xml": CONTENT_TYPES.encode(), "word/document.xml": b"\0" * (5 * 1024 * 1024)})
        with patch("docx2txt.process") as process:
            assert rp.extract_text(bomb) == ""
            process.assert_not_called()

    def test_valid_docx_still_extracts(self):
        assert "Jane Doe" in rp.extract_text(_valid_docx("Jane Doe Python"))

    def test_input_over_cap_is_not_parsed(self):
        data = b"Jane Doe python " * (rp.MAX_RESUME_BYTES // 16 + 1)
        assert len(data) > rp.MAX_RESUME_BYTES
        assert rp.extract_text(data) == ""

    def test_cap_matches_legacy(self):
        assert rp.MAX_RESUME_BYTES == 10 * 1024 * 1024


class TestEndpointResumeBounds:
    def test_docx_bomb_rejected_by_parse_resume(self, client: TestClient, make_token):
        bomb = _docx({"[Content_Types].xml": CONTENT_TYPES.encode(), "word/document.xml": b"\0" * (5 * 1024 * 1024)})
        resp = client.post(
            "/api/v1/ai/parse-resume",
            json={"resume": base64.b64encode(bomb).decode()},
            cookies={"auth_access": make_token()},
        )
        assert resp.status_code == 422

    @pytest.mark.parametrize("path", ["/api/v1/ai/parse-resume", "/api/v1/ai/match", "/api/v1/ai/questions"])
    def test_over_long_base64_rejected_before_decode(self, client: TestClient, make_token, path):
        too_long = "A" * ((rp.MAX_RESUME_BYTES * 4) // 3 + 8)
        # Spy on the controllers' own base64 binding only; the rest of the stack keeps the real module.
        with (
            patch("app.api.controllers.resume_controller.base64") as b64_resume,
            patch("app.api.controllers.questions_controller.base64") as b64_questions,
        ):
            resp = client.post(
                path, json={"resume": too_long, "job_id": "job-1"}, cookies={"auth_access": make_token()}
            )
            b64_resume.b64decode.assert_not_called()
            b64_questions.b64decode.assert_not_called()
        assert resp.status_code == 422
        assert "10 MB" in resp.json()["message"]


class TestSlidingWindowRateLimiter:
    def test_window_slides(self):
        now = [1000.0]
        limiter = SlidingWindowRateLimiter(clock=lambda: now[0])
        assert limiter.try_acquire("k", 2, 60) is None
        assert limiter.try_acquire("k", 2, 60) is None
        assert limiter.try_acquire("k", 2, 60) == 60
        now[0] += 30
        assert limiter.try_acquire("k", 2, 60) == 30
        now[0] += 31
        assert limiter.try_acquire("k", 2, 60) is None

    def test_bucket_count_is_bounded(self):
        limiter = SlidingWindowRateLimiter(max_buckets=3)
        for i in range(10):
            limiter.try_acquire(f"k{i}", 1, 60)
        assert len(limiter._buckets) == 3


class TestDevelopmentEndpointExposure:
    @pytest.mark.parametrize("app_env", [None, "production", "Production", "prod", "staging", ""])
    def test_dev_endpoints_absent_outside_named_dev_environments(self, monkeypatch, app_env):
        from app.config.settings import get_settings
        from app.main import create_application

        if app_env is None:
            monkeypatch.delenv("APP_ENV", raising=False)
            from app.config.settings import Settings
            from pydantic_settings import SettingsConfigDict
            monkeypatch.setattr(Settings, "model_config", SettingsConfigDict(env_file=None, extra="ignore", case_sensitive=False))
        else:
            monkeypatch.setenv("APP_ENV", app_env)
        monkeypatch.setenv("DEBUG", "true")  # DEBUG alone must not open them
        get_settings.cache_clear()
        try:
            dev_client = TestClient(create_application())
            for path in ("/docs", "/redoc", "/openapi.json", "/api/v1/auth-test/me"):
                assert dev_client.get(path).status_code == 404, path
            assert dev_client.get("/health").status_code == 200
        finally:
            get_settings.cache_clear()

    @pytest.mark.parametrize("app_env", ["development", "DEV", "local", "test"])
    def test_dev_endpoints_present_in_named_dev_environments(self, monkeypatch, app_env):
        from app.config.settings import get_settings
        from app.main import create_application

        monkeypatch.setenv("APP_ENV", app_env)
        get_settings.cache_clear()
        try:
            dev_client = TestClient(create_application())
            assert dev_client.get("/openapi.json").status_code == 200
            assert dev_client.get("/api/v1/auth-test/me").status_code == 401
        finally:
            get_settings.cache_clear()


class TestRequestBodyLimit:
    def test_declared_oversized_body_rejected_before_auth(self, client: TestClient):
        from app.core.body_limit import MAX_REQUEST_BODY_BYTES

        body = b"{" + b" " * MAX_REQUEST_BODY_BYTES + b"}"
        resp = client.post("/api/v1/ai/parse-resume", content=body, headers={"content-type": "application/json"})
        assert resp.status_code == 413
        assert resp.json()["error"] == "PAYLOAD_TOO_LARGE"

    def test_chunked_oversized_body_rejected(self, client: TestClient, make_token):
        from app.core.body_limit import MAX_REQUEST_BODY_BYTES

        chunk = b" " * (1024 * 1024)

        def stream():
            yield b'{"resume": "'
            for _ in range(MAX_REQUEST_BODY_BYTES // len(chunk) + 2):
                yield chunk
            yield b'"}'

        resp = client.post(
            "/api/v1/ai/parse-resume",
            content=stream(),
            headers={"content-type": "application/json"},
            cookies={"auth_access": make_token()},
        )
        assert "content-length" not in {k.lower() for k in resp.request.headers.keys()}
        assert resp.status_code == 413

    def test_largest_legal_resume_fits_under_the_limit(self, client: TestClient, make_token):
        # Exactly 10 MB: passes the body limit and the decoder. These bytes parse
        # quickly (a 10 MB English-text résumé takes tens of seconds).
        data = b"\x00\x01" * (rp.MAX_RESUME_BYTES // 2)
        assert len(data) == rp.MAX_RESUME_BYTES
        resp = client.post(
            "/api/v1/ai/parse-resume",
            json={"resume": base64.b64encode(data).decode()},
            cookies={"auth_access": make_token()},
        )
        assert resp.status_code in (200, 422)
        assert resp.json().get("error") != "PAYLOAD_TOO_LARGE"
