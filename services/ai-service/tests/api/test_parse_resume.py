"""API integration tests for POST /api/v1/ai/parse-resume."""
from __future__ import annotations

import base64
import io
import zipfile

import fitz
from fastapi.testclient import TestClient


def _make_pdf_bytes(text: str) -> bytes:
    """Generates an in-memory PDF with the provided text."""
    doc = fitz.open()
    page = doc.new_page()
    page.insert_text((50, 72), text)
    return doc.tobytes()


def _make_docx_bytes(text: str) -> bytes:
    """Generates an in-memory DOCX with the provided text."""
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr(
            "[Content_Types].xml",
            '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
            '<Default Extension="xml" ContentType="application/xml"/></Types>',
        )
        xml_content = (
            '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
            '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
            f"<w:body><w:p><w:r><w:t>{text}</w:t></w:r></w:p></w:body></w:document>"
        )
        zf.writestr("word/document.xml", xml_content)
    return buf.getvalue()


class TestParseResumeSuccess:
    def test_parse_plain_text_resume_success(self, client: TestClient, make_token) -> None:
        """Verifies that a plain text resume is parsed and returns the verified contract envelope."""
        token = make_token(user_id=1, username="recruiter1", tenant_id="default")
        resume_text = (
            "Priya Menon\n"
            "priya.menon@example.com\n"
            "+91 98765 43210\n"
            "EXPERIENCE\n"
            "Acme Corp - Senior Software Engineer\n"
            "Jan 2021 - Jan 2024\n"
            "SKILLS\n"
            "Python, FastAPI, SQL, Docker, Machine Learning\n"
        )
        payload = {"resume": base64.b64encode(resume_text.encode("utf-8")).decode("utf-8")}

        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": token},
        )

        assert response.status_code == 200
        body = response.json()
        assert body["status"] == "success"
        assert body["message"] == "Resume parsed successfully"

        data = body["data"]
        assert data["name"] == "Priya Menon"
        assert data["email"] == "priya.menon@example.com"
        assert data["phone"] == "+919876543210"
        assert "Python" in data["it_skills"]
        assert "SQL" in data["it_skills"]
        assert data["experience_months"] == 36
        assert data["experience_years"] == 3.0
        assert data["internship_months"] == 0
        assert data["internship_years"] == 0.0

    def test_parse_pdf_resume_success(self, client: TestClient, make_token) -> None:
        """Verifies that a text-based PDF resume is parsed successfully."""
        token = make_token(user_id=2, username="recruiter2", tenant_id="default")
        resume_text = (
            "Rahul Sharma\n"
            "rahul.sharma@example.com\n"
            "+91 98765 12345\n"
            "EXPERIENCE\n"
            "Cloud Architect\n"
            "Jan 2020 - Jan 2023\n"
            "SKILLS\n"
            "Kubernetes, Linux, AWS, Python\n"
        )
        pdf_bytes = _make_pdf_bytes(resume_text)
        payload = {"resume": base64.b64encode(pdf_bytes).decode("utf-8")}

        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": token},
        )

        assert response.status_code == 200
        data = response.json()["data"]
        assert data["name"] == "Rahul Sharma"
        assert data["email"] == "rahul.sharma@example.com"
        assert data["phone"] == "+919876512345"
        assert "Kubernetes" in data["it_skills"]
        assert data["experience_months"] == 36
        assert data["experience_years"] == 3.0

    def test_parse_docx_resume_success(self, client: TestClient, make_token) -> None:
        """Verifies that a DOCX resume is parsed successfully."""
        token = make_token(user_id=3, username="recruiter3", tenant_id="default")
        resume_text = (
            "Ananya Patel\n"
            "ananya.patel@example.com\n"
            "+91 91234 56789\n"
            "EXPERIENCE\n"
            "Full Stack Developer\n"
            "Feb 2021 - Feb 2024\n"
            "SKILLS\n"
            "React, Node.js, TypeScript\n"
        )
        docx_bytes = _make_docx_bytes(resume_text)
        payload = {"resume": base64.b64encode(docx_bytes).decode("utf-8")}

        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": token},
        )

        assert response.status_code == 200
        data = response.json()["data"]
        assert data["name"] == "Ananya Patel"
        assert data["email"] == "ananya.patel@example.com"
        assert "React" in data["it_skills"]
        assert data["experience_months"] == 36
        assert data["experience_years"] == 3.0

    def test_parse_resume_separates_internship_and_professional(self, client: TestClient, make_token) -> None:
        """Verifies that internship tenure is separated from professional experience."""
        token = make_token(user_id=4, username="recruiter4", tenant_id="default")
        resume_text = (
            "Amit Kumar\n"
            "amit.kumar@example.com\n"
            "+91 98765 00000\n"
            "EXPERIENCE\n"
            "Acme Corp, Software Engineer, Jan 2023 - Jan 2024\n"
            "Beta Corp, Software Engineer Intern, Jun 2022 - Dec 2022\n"
            "SKILLS\n"
            "Java, Spring Boot\n"
        )
        payload = {"resume": base64.b64encode(resume_text.encode("utf-8")).decode("utf-8")}

        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": token},
        )

        assert response.status_code == 200
        data = response.json()["data"]
        assert data["experience_months"] == 12
        assert data["experience_years"] == 1.0
        assert data["internship_months"] == 6
        assert data["internship_years"] == 0.5


class TestParseResumeValidationAndErrors:
    def test_scanned_pdf_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that scanned PDFs (no selectable text) return the exact legacy 422 error."""
        token = make_token(user_id=1, tenant_id="default")
        # Empty PDF page contains no selectable text
        doc = fitz.open()
        doc.new_page()
        pdf_bytes = doc.tobytes()
        payload = {"resume": base64.b64encode(pdf_bytes).decode("utf-8")}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        body = response.json()
        assert "This PDF has no selectable text" in body["message"]

    def test_legacy_doc_format_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that legacy OLE2 .doc files return the exact legacy 422 error."""
        token = make_token(user_id=1, tenant_id="default")
        ole2_magic = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"\x00" * 32
        payload = {"resume": base64.b64encode(ole2_magic).decode("utf-8")}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        body = response.json()
        assert "Old-format .doc files are not supported" in body["message"]

    def test_unsupported_binary_format_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that arbitrary binary without extractable text returns 422."""
        token = make_token(user_id=1, tenant_id="default")
        raw_garbage = b"\x00" * 64
        payload = {"resume": base64.b64encode(raw_garbage).decode("utf-8")}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        body = response.json()
        assert "No text found in the resume" in body["message"]

    def test_invalid_base64_string_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that malformed base64 input returns HTTP 422 with 'Invalid resume data'."""
        token = make_token(user_id=1, tenant_id="default")
        payload = {"resume": "%%%not-valid-base64-string%%%"}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        body = response.json()
        assert body["message"] == "Invalid resume data"

    def test_empty_resume_payload_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that an empty resume payload is rejected with 422."""
        token = make_token(user_id=1, tenant_id="default")
        payload = {"resume": "   "}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        assert "empty" in response.json()["message"]

    def test_oversized_payload_rejected_with_422(self, client: TestClient, make_token) -> None:
        """Verifies that resume payload exceeding the legacy 10 MB cap is rejected with 422."""
        token = make_token(user_id=1, tenant_id="default")
        # One byte over the 10 MB cap: under the body limit, rejected by the decoder.
        large_bytes = b"X" * (10 * 1024 * 1024 + 1)
        payload = {"resume": base64.b64encode(large_bytes).decode("utf-8")}

        response = client.post("/api/v1/ai/parse-resume", json=payload, cookies={"auth_access": token})
        assert response.status_code == 422
        assert "maximum allowed size" in response.json()["message"]


class TestParseResumeSecurityAndTenantIsolation:
    def test_unauthenticated_request_rejected_with_401(self, client: TestClient) -> None:
        """Verifies that an unauthenticated call to parse-resume receives 401 UNAUTHORIZED."""
        payload = {"resume": base64.b64encode(b"Dummy resume text").decode("utf-8")}
        response = client.post("/api/v1/ai/parse-resume", json=payload)
        assert response.status_code == 401
        assert response.json()["error"] == "UNAUTHORIZED"

    def test_expired_token_rejected_with_401(self, client: TestClient, make_token) -> None:
        """Verifies that an expired token receives 401 UNAUTHORIZED."""
        expired_token = make_token(expires_in_seconds=-3600)
        payload = {"resume": base64.b64encode(b"Dummy resume text").decode("utf-8")}
        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": expired_token},
        )
        assert response.status_code == 401
        assert response.json()["message"] == "Token has expired."

    def test_tenant_mismatch_rejected_with_403(self, client: TestClient, make_token) -> None:
        """Verifies that mismatched X-Tenant-Id header returns 403 PERMISSION_DENIED."""
        token = make_token(tenant_id="tenant-alpha")
        payload = {"resume": base64.b64encode(b"Dummy resume text").decode("utf-8")}
        response = client.post(
            "/api/v1/ai/parse-resume",
            json=payload,
            cookies={"auth_access": token},
            headers={"X-Tenant-Id": "tenant-beta"},
        )
        assert response.status_code == 403
        assert response.json()["message"] == "Tenant mismatch"
