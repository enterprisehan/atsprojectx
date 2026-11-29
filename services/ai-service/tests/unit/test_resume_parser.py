"""Experience detection from date ranges, and common-sense skill matching."""
from __future__ import annotations

import datetime

from app.service import resume_parser as rp

TODAY = datetime.date(2026, 7, 1)


class TestExperienceFromDateRanges:
    def test_sums_a_single_month_year_range(self) -> None:
        text = "Backend Engineer\nAcme Corp — Jan 2021 – Jan 2024"
        assert rp.extract_experience_months(text, today=TODAY) == 36

    def test_present_range_uses_today(self) -> None:
        # Feb 2022 -> Jul 2026 = 53 months.
        text = "Software Developer, Feb 2022 - Present"
        assert rp.extract_experience_months(text, today=TODAY) == 53

    def test_merges_overlapping_ranges_no_double_count(self) -> None:
        text = "Role A: Jan 2020 - Jan 2023\nRole B (concurrent): Jan 2021 - Jan 2022"
        # Union is Jan2020–Jan2023 = 36 months, not 36+12.
        assert rp.extract_experience_months(text, today=TODAY) == 36

    def test_intern_mention_no_longer_forces_zero(self) -> None:
        text = "Did a summer internship in college.\nEngineer at Acme, Jun 2019 - Jun 2023."
        assert rp.extract_experience_months(text, today=TODAY) == 48

    def test_internship_roles_are_separated_from_professional(self) -> None:
        resume = (
            "EXPERIENCE\n"
            "Acme, Software Engineer, Full-time, Oct 2025 - Present\n"   # 9 mo professional
            "Beta, Software Engineer Intern, Jun 2025 - Sep 2025\n"      # 3 mo internship
            "Gamma, Python Developer Intern, Dec 2023 - Sep 2024\n"      # 9 mo internship
        )
        b = rp.experience_breakdown(resume, today=TODAY)
        assert b["professional_months"] == 9    # only the full-time role
        assert b["internship_months"] == 12     # 3 + 9, merged (no overlap)
        assert rp.extract_experience_months(resume, today=TODAY) == 9
        assert rp.extract_internship_months(resume, today=TODAY) == 12

    def test_education_range_is_not_counted_as_work(self) -> None:
        text = "B.Tech, XYZ University, 2016 - 2020"
        assert rp.extract_experience_months(text, today=TODAY) == 0

    def test_explicit_claim_is_honoured(self) -> None:
        assert rp.extract_experience_months("7+ years of experience", today=TODAY) == 84

    def test_takes_the_larger_of_ranges_and_claim(self) -> None:
        text = "5 years of experience\nEngineer, Jan 2018 - Jan 2026"  # ranges = 96 months
        assert rp.extract_experience_months(text, today=TODAY) == 96

    def test_no_dates_returns_zero(self) -> None:
        assert rp.extract_experience_months("Just a skills list: Python, SQL", today=TODAY) == 0

    def test_only_experience_section_counts(self) -> None:
        # Projects, certifications and training courses have their own dated lines;
        # only the roles under EXPERIENCE should contribute.
        resume = (
            "EXPERIENCE\n"
            "Acme, Software Engineer, Jan 2024 - Jan 2025\n"      # 12 mo
            "PROJECTS\n"
            "Side project, Jan 2020 - Present\n"                   # must NOT count
            "CERTIFICATIONS\n"
            "Some Bootcamp, Training Center, Jan 2019 - Dec 2019\n"  # must NOT count
        )
        assert rp.extract_experience_months(resume, today=TODAY) == 12

    def test_falls_back_when_no_experience_header(self) -> None:
        # No section headers at all → count the dated role line as before.
        assert rp.extract_experience_months("Engineer, Acme, Jan 2021 - Jan 2023", today=TODAY) == 24


class TestCommonSenseSkillMatch:
    def test_synonyms_count_as_matched(self) -> None:
        resume = "Built services in Fast API, deployed on k8s, DB was Postgres."
        matched, implied, missing = rp.match_skills(resume, ["FastAPI", "Kubernetes", "PostgreSQL"])
        assert set(matched) == {"FastAPI", "Kubernetes", "PostgreSQL"}
        assert missing == []

    def test_rest_apis_implied_by_flask(self) -> None:
        resume = "Python developer. Built web apps with Flask and SQLAlchemy."
        matched, implied, missing = rp.match_skills(resume, ["Python", "REST APIs", "Flask"])
        assert "Flask" in matched and "Python" in matched
        assert "REST APIs" in implied
        assert missing == []

    def test_genuine_gap_stays_missing(self) -> None:
        resume = "Python developer with Flask and PostgreSQL."
        _matched, implied, missing = rp.match_skills(resume, ["Go", "Kafka"])
        assert set(missing) == {"Go", "Kafka"}
        assert implied == []

    def test_word_boundaries_avoid_false_positives(self) -> None:
        # "Java" must not match inside "JavaScript"; "REST" not inside "restaurant".
        matched, _implied, missing = rp.match_skills("I worked at a restaurant. JavaScript only.", ["Java", "REST APIs"])
        assert "Java" not in matched
        assert "Java" in missing

    def test_score_credits_implied_at_half(self) -> None:
        # 1 matched + 1 implied out of 4 required -> (1 + 0.5)/4 = 37.5%
        assert rp.skill_score(["a"], ["b"], ["a", "b", "c", "d"]) == 37.5


# A header of the shape virtually every résumé uses: name, then job title, then
# location, with contact details lower down. Each assertion below corresponds to
# a field the parser previously got wrong on exactly this input.
HEADER_RESUME = """Priya Menon
Senior Salesforce Developer
Bengaluru, Karnataka

PROFESSIONAL SUMMARY
Salesforce professional with 6 years of experience building Apex triggers
and Lightning Web Components.

CONTACT
Email: priya.menon@example.com
Phone: +91 98765 43210
"""


class TestNameExtraction:
    def test_does_not_swallow_the_job_title_on_the_next_line(self) -> None:
        # Was "Priya Menon Senior": words were accumulated ACROSS lines and the
        # first three returned.
        assert rp.extract_name(HEADER_RESUME) == "Priya Menon"

    def test_skips_a_document_heading_above_the_name(self) -> None:
        assert rp.extract_name("CURRICULUM VITAE\n\nRahul Sharma\nData Analyst") == "Rahul Sharma"

    def test_skips_contact_lines_above_the_name(self) -> None:
        text = "rahul.sharma@example.com | +91 98765 43210\nRahul Sharma\nQA Engineer"
        assert rp.extract_name(text) == "Rahul Sharma"

    def test_keeps_deliberate_capitalisation(self) -> None:
        # str.capitalize() per word turned these into "Mcdonald" / "D'souza".
        assert rp.extract_name("Ronan McDonald\nAccountant") == "Ronan McDonald"
        assert rp.extract_name("Alisha D'Souza\nRecruiter") == "Alisha D'Souza"

    def test_fixes_a_shouted_name(self) -> None:
        assert rp.extract_name("RAVI KUMAR NAIR\nProject Manager") == "Ravi Kumar Nair"

    def test_accepts_a_middle_initial(self) -> None:
        assert rp.extract_name("Arjun K. Nair\nDeveloper") == "Arjun K. Nair"

    def test_strips_an_honorific(self) -> None:
        assert rp.extract_name("Dr. Meera Pillai\nResearcher") == "Meera Pillai"

    def test_reports_absence_rather_than_guessing(self) -> None:
        assert rp.extract_name("") == "No name found"


class TestPhoneExtraction:
    def test_reads_an_indian_mobile_written_with_a_space(self) -> None:
        # r"\b\d{10}\b" could not see this at all — the single most common way
        # an Indian mobile is written.
        assert rp.extract_phone_number(HEADER_RESUME) == "+919876543210"

    def test_reads_hyphen_and_bracket_formats(self) -> None:
        assert rp.extract_phone_number("Mobile: 98765-43210") == "9876543210"
        assert rp.extract_phone_number("Tel: (080) 4123 4567") == "08041234567"

    def test_prefers_the_labelled_number_over_a_stray_digit_run(self) -> None:
        text = "Order id 1234567890 processed\nPhone: 98765 43210"
        assert rp.extract_phone_number(text) == "9876543210"

    def test_ignores_a_date_range(self) -> None:
        assert rp.extract_phone_number("Worked 2020 - 2023") == "No phone number found"

    def test_ignores_a_run_of_years(self) -> None:
        assert rp.extract_phone_number("2019 2020 2021") == "No phone number found"

    def test_ignores_an_over_long_digit_run(self) -> None:
        assert rp.extract_phone_number("Account 1234 5678 9012 3456 7890") == "No phone number found"


class TestEmailExtraction:
    def test_prefers_the_labelled_address(self) -> None:
        assert rp.extract_email(HEADER_RESUME) == "priya.menon@example.com"

    def test_does_not_take_a_referees_address_from_the_bottom(self) -> None:
        # Was matches[-1]: the last address anywhere in the document won, so a
        # referee's address was filed as the candidate's — and that address is
        # what the duplicate check keys on.
        text = ("Rahul Sharma\nrahul.sharma@example.com\n\n"
                "REFERENCES\nS. Iyer, Manager, s.iyer@bigcorp.com")
        assert rp.extract_email(text) == "rahul.sharma@example.com"


class TestSkillExtraction:
    def test_does_not_credit_c_for_the_letter_c(self) -> None:
        # "C" is in the vocabulary and the old matcher was a raw substring test,
        # so `"c" in text` made EVERY résumé claim C.
        assert "C" not in rp.extract_skills(HEADER_RESUME, rp.IT_SKILLS)

    def test_does_not_credit_sales_for_salesforce(self) -> None:
        assert "Sales" not in rp.extract_skills(HEADER_RESUME, rp.NON_IT_SKILLS)

    def test_does_not_credit_java_for_javascript(self) -> None:
        found = rp.extract_skills("Skills: JavaScript, React", rp.IT_SKILLS)
        assert "JAVA" not in found and "JavaScript" in found

    def test_c_plus_plus_is_not_also_plain_c(self) -> None:
        found = rp.extract_skills("Languages: C++", rp.IT_SKILLS)
        assert "C++" in found and "C" not in found

    def test_plain_c_is_still_found_when_actually_listed(self) -> None:
        assert "C" in rp.extract_skills("Languages: C, Python", rp.IT_SKILLS)

    def test_finds_the_skills_the_resume_really_names(self) -> None:
        found = rp.extract_skills(HEADER_RESUME, rp.IT_SKILLS)
        assert {"Salesforce", "Apex", "Lightning Web Components"} <= set(found)

    def test_matches_an_alias_spelling(self) -> None:
        # "nodejs" is neither of the spellings the vocabulary lists, and it is
        # still credited — once, under whichever spelling comes first.
        found = [s for s in rp.extract_skills("Backend in nodejs", rp.IT_SKILLS)
                 if "node" in s.lower()]
        assert len(found) == 1

    def test_does_not_credit_excel_for_the_verb(self) -> None:
        assert rp.extract_skills("I excel at problem solving", rp.IT_SKILLS) == []


class TestParseResumeFields:
    def test_reports_a_scanned_pdf_distinctly(self) -> None:
        out = rp.parse_resume_fields(b"%PDF-1.4 no text here")
        assert out["ok"] is False and "scan" in out["message"].lower()

    def test_reports_legacy_doc_distinctly(self) -> None:
        out = rp.parse_resume_fields(b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1" + b"\x00" * 32)
        assert out["ok"] is False and ".docx" in out["message"]

    def test_reads_a_plain_text_resume(self) -> None:
        out = rp.parse_resume_fields(HEADER_RESUME.encode())
        assert out["ok"] is True
        assert out["name"] == "Priya Menon"
        assert out["email"] == "priya.menon@example.com"
        assert out["phone"] == "+919876543210"
        assert "Salesforce" in out["it_skills"]

    def test_is_deterministic_across_runs(self) -> None:
        # Soft skills were built from a set(), so two parses of one file could
        # disagree about the order of the stored skills string.
        first = rp.parse_resume_fields(HEADER_RESUME.encode())
        assert all(rp.parse_resume_fields(HEADER_RESUME.encode()) == first for _ in range(5))


class TestSkillDeduplication:
    def test_does_not_report_the_same_skill_twice_under_two_spellings(self) -> None:
        # The vocabulary carries both "React" and "React JS" and they are
        # aliases, so one mention produced "React JS, React" in the auto-fill.
        found = rp.extract_skills("Frontend in React", rp.IT_SKILLS)
        assert len([s for s in found if "react" in s.lower()]) == 1

    def test_keeps_genuinely_different_skills(self) -> None:
        found = rp.extract_skills("Python and PostgreSQL and Docker", rp.IT_SKILLS)
        assert {"Python", "PostgreSQL", "Docker"} <= set(found)


class TestInternshipIsNotProfessionalExperience:
    """An internship is a distinct category, never full-time tenure.

    The split existed but did nothing: the intern/trainee test ran against the
    line holding the DATES, and every résumé writes the job title on the line
    above — so every internship was banked as professional experience. That is
    the difference between a fresher and a one-year-experienced hire, which is
    exactly what a requisition's experience band screens on.
    """

    def test_an_internship_alone_is_zero_professional(self) -> None:
        text = "EXPERIENCE\nSoftware Engineering Intern - Infosys\nJun 2023 - Dec 2023\n"
        b = rp.experience_breakdown(text, today=TODAY)
        assert b["professional_months"] == 0
        assert b["internship_months"] == 6

    def test_internship_and_a_real_job_are_counted_apart(self) -> None:
        text = ("EXPERIENCE\n"
                "Software Engineering Intern - Infosys\nJan 2022 - Jun 2022\n\n"
                "Software Engineer - Wipro\nJul 2022 - Present\n")
        b = rp.experience_breakdown(text, today=TODAY)
        assert b["professional_months"] == 48
        assert b["internship_months"] == 5

    def test_entries_without_a_blank_line_do_not_bleed(self) -> None:
        # The lookback must stop at the previous entry's dates. Otherwise an
        # internship at the top tags every role beneath it and real experience
        # disappears into the internship bucket — worse than the original bug.
        text = ("EXPERIENCE\n"
                "Intern - Acme\nJan 2021 - Jun 2021\n"
                "Software Engineer - Beta Ltd\nJul 2021 - Jul 2024\n")
        b = rp.experience_breakdown(text, today=TODAY)
        assert b["professional_months"] == 36
        assert b["internship_months"] == 5

    def test_trainee_and_articleship_count_as_internship(self) -> None:
        trainee = rp.experience_breakdown(
            "EXPERIENCE\nGraduate Trainee - TCS\nAug 2021 - Aug 2023\n", today=TODAY)
        assert (trainee["professional_months"], trainee["internship_months"]) == (0, 24)
        ca = rp.experience_breakdown(
            "EXPERIENCE\nArticleship - Deloitte\nMay 2020 - May 2023\n", today=TODAY)
        assert (ca["professional_months"], ca["internship_months"]) == (0, 36)

    def test_an_explicit_internship_claim_is_not_professional(self) -> None:
        b = rp.experience_breakdown(
            "PROFESSIONAL SUMMARY\nFresher with 1 year of internship experience.\n",
            today=TODAY)
        assert b["professional_months"] == 0
        assert b["internship_months"] == 12

    def test_an_explicit_claim_inside_an_internship_entry_is_not_professional(self) -> None:
        b = rp.experience_breakdown(
            "EXPERIENCE\nData Science Intern - Acme\n2 years of experience in analytics\n",
            today=TODAY)
        assert b["professional_months"] == 0
        assert b["internship_months"] == 24

    def test_a_normal_career_is_untouched(self) -> None:
        b = rp.experience_breakdown(
            "EXPERIENCE\nSenior Engineer - Zoho\nMar 2019 - Present\n", today=TODAY)
        assert b["professional_months"] == 88
        assert b["internship_months"] == 0
        assert rp.extract_experience_months(
            "SUMMARY\n6 years of experience in backend engineering.\n", today=TODAY) == 72

    def test_the_public_helpers_agree_with_the_breakdown(self) -> None:
        text = "EXPERIENCE\nMarketing Intern - Zomato\nJan 2024 - Jul 2024\n"
        assert rp.extract_experience_months(text, today=TODAY) == 0
        assert rp.extract_internship_months(text, today=TODAY) == 6

    def test_a_location_on_the_date_line_does_not_hide_the_title(self) -> None:
        # "2024 - Present  |  Bengaluru, Karnataka" is the layout the seeded
        # résumés use. The leftover text is a LOCATION, not a job title, so the
        # lookback must still reach the "Intern" line above it.
        text = ("EXPERIENCE\n"
                "Software Engineer Intern - Virtusa\n"
                "2024 - Present  |  Bengaluru, Karnataka\n")
        b = rp.experience_breakdown(text, today=TODAY)
        assert b["professional_months"] == 0
        assert b["internship_months"] == 30

    def test_a_title_on_the_date_line_keeps_the_entry_self_contained(self) -> None:
        # A passing mention of an internship in prose must not reclassify the
        # real job written beneath it.
        text = ("Did a summer internship in college.\n"
                "Engineer at Acme, Jun 2019 - Jun 2023.\n")
        b = rp.experience_breakdown(text, today=TODAY)
        assert b["professional_months"] == 48
        assert b["internship_months"] == 0
