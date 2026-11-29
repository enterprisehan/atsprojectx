"""Deterministic resume parsing (no external API required).

Faithful port of the legacy helpers (app.py: extract_text 10811, extract_email/
phone/name 10895-10949, extract_skills_from_resume 10891, extract_experience_
from_resume 2145, calculate_skill_match_percentage 2138).

Heavy libraries (PyMuPDF/fitz, docx2txt, PyPDF2) are imported lazily so the app
boots even when they are not installed; callers get empty text instead of a crash.
"""
from __future__ import annotations

import datetime
import io
import re
import zipfile
from typing import List, Optional, Tuple

# --- skill vocabularies (ported verbatim from parse_resume) ------------------
IT_SKILLS: List[str] = [
    "Data Analysis", "Machine Learning", "Communication", "Project Management",
    "Deep Learning", "SQL", "Tableau", "C++", "C", "Front End Development", "JAVA",
    "Java Full Stack", "React JS", "Node JS", "Programming (Python, Java, C++)",
    "Data Analysis and Visualization", "Artificial Intelligence", "Programming",
    "Database Management (SQL)", "Web Development (HTML, CSS, JavaScript)",
    "Machine Learning and Artificial Intelligence", "Network Administration",
    "Software Development and Testing", "Embedded Systems", "CAD and 3D Modeling",
    "HTML5", "CSS3", "Jquery", "Bootstrap", "XML", "JSON", "ABAP", "SAPUI5",
    "Agile Methodology", "Frontend Development", "Jira", "Odata", "BTP", "Fiori Launchpad",
    "Python", "JavaScript", "HTML", "CSS", "React", "Node.js", "Django", "Git", "AWS",
    "Linux", "DevOps", "Linear Regression", "Logistic Regression", "Decision Tree",
    "SVM (Support Vector Machine)", "Ensembles", "Random Forest", "Clustering",
    "PCA (Principal Component Analysis)", "K-means", "Recommendation System",
    "Market Basket Analysis", "CNN", "RNN", "LSTM", "Natural Language Processing",
    "NLTK", "LGBM", "XGBoost", "Transformers", "Siamese network", "BTYD (Buy Till You Die)",
    "ML Ops Tools: Azure Synapse", "Azure ML", "Azure Databricks", "ML flow", "Airflow",
    "Kubernetes", "Dockers", "Data Streaming – Kafka", "Flask", "LT Spice", "Wireshark",
    "Ansys Lumerical", "Zemax OpticStudio", "Xilinx Vivado", "Google Collab", "MATLAB",
]

# The list above is the legacy vocabulary and is heavily weighted to ML and SAP.
# Everything Han Digital actually hires for was absent from it — a Salesforce
# résumé mentioning Apex and Lightning Web Components matched NOTHING, and the
# annotation delivery org (the business the Freelancer Portal serves) had no
# vocabulary at all. Auto-fill can only offer skills it knows the words for.
#
# Deliberately no bare "Go", "R", "D" or other one/two-letter language names:
# now that matching is on word boundaries they would still fire on the ordinary
# English words, and a skill nobody claimed is worse than a skill missed.
IT_SKILLS += [
    # --- languages & runtimes -------------------------------------------
    "TypeScript", "Golang", "Rust", "Kotlin", "Swift", "Scala", "Ruby", "PHP",
    "C#", ".NET", "ASP.NET", "Perl", "Shell Scripting", "Bash", "PowerShell",
    "Objective-C", "Dart", "VBA", "PL/SQL", "T-SQL",
    # --- web / app frameworks -------------------------------------------
    "Angular", "Vue.js", "Next.js", "Nuxt.js", "Svelte", "Redux", "jQuery",
    # "Spring Boot"/"Spring Framework", never bare "Spring" — that matches
    # "Spring 2023" on an education line.
    "Express.js", "NestJS", "Spring Boot", "Spring Framework", "Hibernate", "Laravel",
    "Ruby on Rails", "FastAPI", "Flutter", "React Native", "Tailwind CSS",
    "Bootstrap 5", "SASS", "Webpack", "Vite",
    # --- data stores -----------------------------------------------------
    "PostgreSQL", "MongoDB", "MySQL", "Oracle", "SQL Server", "Redis",
    "Elasticsearch", "Cassandra", "DynamoDB", "Snowflake", "BigQuery",
    "Redshift", "Neo4j", "SQLite",
    # --- cloud & platform -------------------------------------------------
    "Azure", "GCP", "Google Cloud Platform", "Terraform", "Ansible", "Jenkins",
    "GitHub Actions", "GitLab CI", "CircleCI", "Helm", "Prometheus", "Grafana",
    # The legacy list had "Dockers" and "Data Streaming – Kafka" but neither
    # plain "Docker" nor plain "Kafka" — the two spellings actually used on
    # résumés, and the ones the alias/implies tables below already reference.
    "Docker", "Kafka",
    "Nginx", "Apache Kafka", "RabbitMQ", "Microservices", "REST APIs", "GraphQL",
    # No bare "Lambda": it is the Python keyword as often as the AWS service.
    "gRPC", "CI/CD", "Serverless", "AWS Lambda", "EC2", "S3",
    # --- data engineering / analytics ------------------------------------
    "PySpark", "Apache Spark", "Databricks", "Hadoop", "Hive", "dbt",
    # "Advanced Excel"/"MS Excel", never bare "Excel" — "excel at problem
    # solving" is ordinary résumé prose.
    "Power BI", "Looker", "Advanced Excel", "MS Excel", "Microsoft Excel", "Pandas", "NumPy",
    "Scikit-learn", "PyTorch", "TensorFlow", "Keras", "OpenCV", "Hugging Face",
    "LangChain", "Statistics", "Data Modeling", "ETL",
    # --- QA ---------------------------------------------------------------
    "Selenium", "Cypress", "Playwright", "Appium", "JUnit", "TestNG", "PyTest",
    "Cucumber", "JMeter", "Postman", "REST Assured", "Automation Testing",
    "Manual Testing", "Test Automation",
    # --- CRM / enterprise --------------------------------------------------
    "Salesforce", "Apex", "Lightning Web Components", "SOQL", "Sales Cloud",
    "Service Cloud", "Salesforce CPQ", "ServiceNow", "SAP", "Dynamics 365",
    "Workday", "Zoho CRM", "HubSpot",
    # --- AI-data / annotation delivery -------------------------------------
    # The vocabulary of the annotation business: these appear on the
    # requisitions the ATS actually carries.
    "Data Annotation", "Image Annotation", "Video Annotation", "Bounding Boxes",
    "Semantic Segmentation", "Polygon Annotation", "Keypoint Annotation",
    "Cuboid Labeling", "LiDAR Annotation", "3D Point Cloud", "Sensor Fusion",
    "CVAT", "Label Studio", "Labelbox", "SuperAnnotate", "Named Entity Recognition",
    "Audio Transcription", "Speech Labeling", "Diarization", "Content Moderation",
    "Inter-Annotator Agreement", "Quality Assurance", "Annotation Guidelines",
    # --- ways of working ---------------------------------------------------
    "Scrum", "Kanban", "Confluence", "Figma", "Design Systems", "Accessibility",
    "System Design", "Data Structures", "Algorithms", "Unit Testing", "Code Review",
]

NON_IT_SKILLS: List[str] = [
    "Communication Skills", "Teamwork", "Problem Solving", "Time Management", "Leadership",
    "Creativity", "Adaptability", "Critical Thinking", "Analytical Skills", "Attention to Detail",
    "Customer Service", "Interpersonal Skills", "Negotiation Skills", "Project Management",
    "Presentation Skills", "Research Skills", "Organizational Skills", "Multitasking",
    "Decision Making", "Emotional Intelligence", "Conflict Resolution", "Networking",
    "Strategic Planning", "Public Speaking", "Writing Skills", "Sales Skills", "Marketing",
    "Finance", "Human Resources", "Training and Development", "Event Planning", "Language Proficiency",
    "Problem-Solving", "Sales", "Financial Analysis", "Customer Relationship Management (CRM)",
    "Quality Management", "Supply Chain Management", "Logistics", "Health and Safety", "Public Relations",
    "Social Media Management", "Content Creation", "Graphic Design", "Video Editing", "Photography",
    "Data Entry", "Administrative Support", "Customer Support",
]

# The legacy soft-skill list is generic ("Teamwork", "Leadership") and carries
# none of the vocabulary of the functions Han Digital hires into. Every HR,
# talent-acquisition and delivery-management résumé in the system parsed with
# ZERO skills detected, so auto-fill offered nothing on exactly the roles the
# internal org fills most often.
NON_IT_SKILLS += [
    # --- talent acquisition ------------------------------------------------
    "Technical Recruitment", "Volume Hiring", "Boolean Search", "Sourcing",
    "Campus Hiring", "Offer Negotiation", "Offer Rollout", "Stakeholder Management",
    "Candidate Experience", "Interview Coordination", "Naukri", "LinkedIn Recruiter",
    "ATS Tools", "Time to Fill", "Walk-in Drives",
    # --- HR operations ------------------------------------------------------
    "Employee Relations", "Performance Management", "HR Policy", "Onboarding",
    "Attrition Analysis", "Statutory Compliance", "Grievance Handling",
    "HRMS Tools", "Payroll Processing", "Employee Engagement", "Exit Formalities",
    "Learning and Development", "Compensation and Benefits", "HR Analytics",
    # --- delivery / operations ----------------------------------------------
    "Delivery Management", "SLA Management", "Capacity Planning", "Client Reporting",
    "Escalation Handling", "P&L Ownership", "Vendor Management", "Workforce Planning",
    "Throughput Tracking", "Process Improvement", "Root Cause Analysis",
    "Stakeholder Communication", "Resource Allocation", "Batch Planning",
    # --- finance ------------------------------------------------------------
    "Financial Modelling", "Variance Analysis", "Revenue Reconciliation",
    "Invoice Reconciliation", "Accounts Payable", "Accounts Receivable",
    "GST", "TDS", "Statutory Filings", "Budgeting", "Forecasting", "Tally",
    # --- business analysis ---------------------------------------------------
    "Requirement Gathering", "Process Mapping", "UAT Coordination",
    "Business Analysis", "Gap Analysis", "Documentation",
]


# --- size and DOCX (ZIP) decompression guards -------------------------------
# Ported from the legacy backend_python/app/utils/resume_parser.py (HIGH-08).
MAX_RESUME_BYTES = 10 * 1024 * 1024  # 10 MB

# A .docx is a ZIP. docx2txt inflates every entry; a maliciously crafted archive
# (a "zip bomb": few KB on disk, gigabytes inflated) can exhaust memory/CPU
# before any text is produced. These bounds are checked from the central
# directory BEFORE anything is inflated.
_DOCX_MAX_ENTRIES = 512            # a real .docx has dozens, not thousands
_DOCX_MAX_TOTAL_UNCOMPRESSED = 60 * 1024 * 1024   # 60 MB inflated, total
_DOCX_MAX_ENTRY_UNCOMPRESSED = 25 * 1024 * 1024   # 25 MB inflated, per entry
_DOCX_MAX_RATIO = 200             # inflated:stored ratio per entry


def validate_docx_archive(data: bytes) -> tuple[bool, str]:
    """Inspect a DOCX's ZIP central directory and reject a decompression bomb
    BEFORE any entry is inflated.

    Checks entry count, per-entry and total uncompressed size, and per-entry
    compression ratio. Returns ``(ok, reason)``.
    """
    try:
        with zipfile.ZipFile(io.BytesIO(data)) as zf:
            infos = zf.infolist()
            if not infos:
                return False, "DOCX archive is empty or corrupt."
            if len(infos) > _DOCX_MAX_ENTRIES:
                return False, "DOCX archive has too many entries."
            total = 0
            for zi in infos:
                size = zi.file_size
                total += size
                if size > _DOCX_MAX_ENTRY_UNCOMPRESSED:
                    return False, "A DOCX archive entry is too large."
                if total > _DOCX_MAX_TOTAL_UNCOMPRESSED:
                    return False, "DOCX archive expands to too much data."
                if zi.compress_size > 0 and size / zi.compress_size > _DOCX_MAX_RATIO:
                    return False, "DOCX archive has a suspicious compression ratio."
            # A well-formed .docx always contains this part.
            names = set(zf.namelist())
            if "[Content_Types].xml" not in names:
                return False, "Not a valid DOCX (missing [Content_Types].xml)."
    except zipfile.BadZipFile:
        return False, "DOCX file is not a valid ZIP archive."
    except Exception:  # noqa: BLE001 — any parse failure is a reject, not a crash
        return False, "DOCX archive could not be validated."
    return True, "valid"


# --- text extraction ---------------------------------------------------------
def extract_text(data: bytes) -> str:
    """Sniff the file type by magic header and extract plain text."""
    if not data or len(data) > MAX_RESUME_BYTES:
        return ""
    try:
        if data[:4].startswith(b"%PDF"):
            return _pdf_text(data)
        if data[:4].startswith(b"PK\x03\x04"):  # docx (zip)
            return _docx_text(data)
        # Legacy binary .doc (OLE2). docx2txt cannot read it; without a
        # converter the honest answer is no text, which the caller reports as
        # an unsupported file rather than as an empty résumé.
        if data[:8] == b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1":
            return ""
        return _plain_text(data)
    except Exception:
        return ""


def _plain_text(data: bytes) -> str:
    """A .txt/.md résumé. Accepted because rejecting it is a worse answer than
    reading it — but only when the bytes really are text, so a mis-sniffed
    binary does not come back as mojibake the parser then treats as a name."""
    for encoding in ("utf-8", "utf-16", "cp1252"):
        try:
            text = data.decode(encoding)
        except (UnicodeDecodeError, LookupError):
            continue
        printable = sum(ch.isprintable() or ch in "\r\n\t" for ch in text)
        if text and printable / len(text) > 0.9:
            return text
    return ""


def _pdf_text(data: bytes) -> str:
    try:
        import fitz  # PyMuPDF
    except ImportError:
        return _pdf_text_pypdf(data)
    text = ""
    try:
        with fitz.open(stream=data, filetype="pdf") as doc:
            for page in doc:
                text += page.get_text()
    except Exception:
        return _pdf_text_pypdf(data)
    return text


def _pdf_text_pypdf(data: bytes) -> str:
    try:
        from PyPDF2 import PdfReader
        reader = PdfReader(io.BytesIO(data))
        return "".join((p.extract_text() or "") for p in reader.pages)
    except Exception:
        return ""


def _docx_text(data: bytes) -> str:
    # Guard the ZIP before docx2txt inflates it (HIGH-08).
    ok, _reason = validate_docx_archive(data)
    if not ok:
        return ""
    try:
        import docx2txt
        return docx2txt.process(io.BytesIO(data)) or ""
    except Exception:
        return ""


# --- field extraction --------------------------------------------------------
_EMAIL_LABEL = re.compile(r"\b(?:e-?mail|mail id|email id)\b", re.IGNORECASE)


def extract_email(text: str) -> str:
    """The candidate's email address.

    Prefers an address on a line that labels itself ("Email: …"), then the
    first address in the document. It used to return the LAST match anywhere,
    which on a résumé listing a referee — or a previous employer's address in
    the experience section — filed the candidate under somebody else's email.
    That address is what the duplicate check keys on, so getting it wrong is
    not a cosmetic error.
    """
    labelled: List[str] = []
    for line in (text or "").split("\n"):
        if _EMAIL_LABEL.search(line):
            labelled.extend(_EMAIL_RE.findall(line))
    if labelled:
        return labelled[0].rstrip(".,")
    matches = _EMAIL_RE.findall(text or "")
    return matches[0].rstrip(".,") if matches else "No email found"


_PHONE_LABEL = re.compile(r"\b(?:phone|mobile|mob|cell|contact|tel|telephone|whats\s*app)\b",
                          re.IGNORECASE)
# A run that could be a phone number: digits with the separators people actually
# type. Anchored on a digit at both ends so trailing punctuation is not absorbed.
_PHONE_CANDIDATE = re.compile(r"\+?\d[\d\s().\-]{7,20}\d")


def _clean_phone(raw: str) -> Optional[str]:
    """A phone candidate reduced to '+<cc><number>' / '<number>', or None.

    None for anything not phone-shaped, which is what keeps employment date
    ranges and id numbers out of the mobile field.
    """
    plus = raw.strip().startswith("+")
    digits = re.sub(r"\D", "", raw)
    # 10 digits is an Indian mobile and also an STD-coded landline; 13 covers a
    # country code. The floor is 10 rather than 8 because "2020 - 2023" is
    # eight digits with a separator — indistinguishable from a short number by
    # length alone, and a résumé has far more date ranges than phone numbers.
    if not 10 <= len(digits) <= 13:
        return None
    # A run of year-shaped groups is a date range however many digits it adds
    # up to: "2019 2020 2021" is twelve digits and would otherwise qualify.
    groups = re.findall(r"\d+", raw)
    if len(groups) > 1 and all(re.fullmatch(r"(?:19|20)\d{2}", g) for g in groups):
        return None
    return ("+" + digits) if plus else digits


def extract_phone_number(text: str) -> str:
    """The candidate's phone number, in whatever format the résumé wrote it.

    Handles the separators real résumés use — "+91 98765 43210",
    "98765-43210", "(080) 4123 4567" — none of which the previous ``\\b\\d{10}\\b``
    could see, so an Indian mobile written with the customary space was simply
    reported as missing. It also took the LAST 10-digit run in the document,
    which is an arbitrary choice on any résumé that quotes another number
    later.

    A labelled line wins; otherwise the first plausible number in the document.
    """
    labelled: List[str] = []
    for line in (text or "").split("\n"):
        if not _PHONE_LABEL.search(line):
            continue
        for m in _PHONE_CANDIDATE.finditer(line):
            cleaned = _clean_phone(m.group(0))
            if cleaned:
                labelled.append(cleaned)
    if labelled:
        return labelled[0]
    for m in _PHONE_CANDIDATE.finditer(text or ""):
        cleaned = _clean_phone(m.group(0))
        if cleaned:
            return cleaned
    return "No phone number found"


# Lines that are never a name, however early they appear.
_DOC_HEADING = re.compile(
    r"^\s*(?:curriculum\s+vitae|resum[eé]|c\.?v\.?|bio\s*-?\s*data|profile|"
    r"personal\s+(?:details?|information)|contact(?:\s+details?)?)\s*[:.]?\s*$",
    re.IGNORECASE,
)
# Words that make a line a JOB TITLE or a location, not a person. A résumé
# almost always puts one of these directly under the name, which is exactly the
# line the old parser swallowed.
_TITLE_WORD = re.compile(
    r"\b(?:engineer|developer|programmer|analyst|manager|consultant|architect|"
    r"specialist|executive|officer|designer|administrator|lead|head|director|"
    r"associate|assistant|intern|trainee|scientist|researcher|recruiter|"
    r"accountant|advocate|teacher|professor|nurse|technician|operator|"
    r"coordinator|supervisor|strategist|marketer|writer|editor|freelancer|"
    r"student|graduate|fresher|senior|junior|sr\.?|jr\.?|full\s*stack|frontend|"
    r"front\s*end|backend|back\s*end|software|data|web|cloud|devops|qa|"
    r"experience|summary|objective|about\s+me)\b",
    re.IGNORECASE,
)
_HONORIFIC = re.compile(r"\b(?:mr|mrs|ms|miss|dr|prof|sir|madam|shri|smt)\.?\s*",
                        re.IGNORECASE)
# A name word: letters plus the punctuation real names carry (O'Brien, D'Souza,
# Al-Rashid, R.), optionally an initial. No digits, no @, no symbols.
_NAME_WORD = re.compile(r"^[A-Za-z][A-Za-z'’\-.]*$")
_EMAIL_RE = re.compile(r"[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}")
_URLISH = re.compile(r"https?://|www\.|linkedin|github|\.com\b|\.in\b|\.org\b", re.IGNORECASE)


def _looks_like_name(line: str) -> Optional[str]:
    """The line as a person's name, or None if it is anything else."""
    cleaned = _HONORIFIC.sub("", line).strip(" \t|•·-–—:,")
    if not cleaned or len(cleaned) > 60:
        return None
    if _EMAIL_RE.search(cleaned) or _URLISH.search(cleaned) or _DOC_HEADING.match(cleaned):
        return None
    if any(ch.isdigit() for ch in cleaned):
        return None
    if _TITLE_WORD.search(cleaned):
        return None
    words = cleaned.split()
    # Two to four words. One word is too weak to trust as a full name, and five
    # is a sentence — the summary line, typically.
    if not 2 <= len(words) <= 4:
        return None
    if not all(_NAME_WORD.match(w) for w in words):
        return None
    return _titlecase_name(words)


def _titlecase_name(words: List[str]) -> str:
    """Preserve deliberate capitalisation; fix only SHOUTED or lowercase names.

    ``str.capitalize()`` on every word — what this replaces — turned "McDonald"
    into "Mcdonald" and "D'Souza" into "D'souza". Names are the one field where
    a system rewriting the spelling is plainly wrong, so mixed-case input is
    left exactly as the résumé wrote it.
    """
    out = []
    for w in words:
        if w.isupper() or w.islower():
            # Capitalise after each internal separator: o'brien -> O'Brien.
            out.append(re.sub(r"(^|['’\-.])([a-z])",
                              lambda m: m.group(1) + m.group(2).upper(), w.lower()))
        else:
            out.append(w)
    return " ".join(out).rstrip(".,")


def extract_name(text: str) -> str:
    """The candidate's name from the résumé header.

    Reads whole LINES and accepts one only if it looks like a person's name. The
    previous version accumulated words ACROSS lines and returned the first
    three, so a header of

        priya.menon@example.com
        Priya Menon
        Senior Salesforce Developer

    produced "Priya Menon Senior" — the job title welded onto the name, which
    then auto-filled the Add Candidate form.
    """
    lines = [ln.strip() for ln in (text or "").split("\n")]
    # Eight non-empty lines: enough for a header carrying a heading, an address
    # and contact details before the name, without wandering into the summary.
    considered = [ln for ln in lines if ln][:8]
    for line in considered:
        name = _looks_like_name(line)
        if name:
            return name
    # Fall back to the first line's alphabetic words rather than giving up — a
    # header the rules do not recognise is still more likely to hold the name
    # than nothing is.
    for line in considered:
        words = [w for w in _HONORIFIC.sub("", line).split() if _NAME_WORD.match(w)]
        if len(words) >= 2:
            return _titlecase_name(words[:4])
    return "No name found"


def extract_skills(text: str, skills_list: List[str]) -> List[str]:
    """Skills from ``skills_list`` that the résumé actually mentions.

    Matched on word boundaries, not as raw substrings. The substring test this
    replaces credited a skill whenever its letters appeared ANYWHERE, which on a
    normal résumé meant:

        "C"     matched the 'c' in every other word  -> every résumé "knew C"
        "Sales" matched "Salesforce"
        "JAVA"  matched "JavaScript"
        "R"-like one-letter entries were unusable

    Since this feeds the Add Candidate auto-fill, every parsed résumé was
    arriving with skills its owner never claimed.

    Aliases are honoured too (``_variants_of``), so "Node.js" is found when the
    résumé says "nodejs".
    """
    resume_norm = _normalize(text)
    found: List[str] = []
    seen_variants: List[set] = []
    for skill in skills_list:
        variants = set(_variants_of(_normalize(skill)))
        if not any(_has_term(resume_norm, v) for v in variants):
            continue
        # The vocabulary lists both "React" and "React JS", and they are aliases
        # of one another — so a résumé saying "React" matched both and the
        # auto-filled skills read "React JS, React". Keep the first spelling and
        # drop later ones that mean the same thing.
        if any(variants & prev for prev in seen_variants):
            continue
        seen_variants.append(variants)
        found.append(skill)
    return found


def calculate_skill_match_percentage(matched_skills: List[str], skills: List[str]) -> float:
    if not skills:
        return 0.0
    return (len(matched_skills) / len(skills)) * 100


# --- common-sense skill matching --------------------------------------------
# The literal-substring matcher used to flag "REST APIs" as missing when the
# résumé said "REST", or "FastAPI" when it said "Fast API". These tables teach it
# what a human reviewer knows: the same skill written differently, and the skills
# a given technology self-evidently implies.

# Alternate spellings/abbreviations that mean the SAME skill. Matching any variant
# credits the skill fully.
SKILL_ALIASES: dict[str, List[str]] = {
    "javascript": ["js", "es6", "es2015", "ecmascript", "vanilla js"],
    "typescript": ["ts"],
    "postgresql": ["postgres", "psql", "postgre", "postgres sql"],
    "mysql": ["my sql"],
    "mongodb": ["mongo"],
    "rest apis": ["rest api", "rest", "restful", "restful api", "restful apis", "rest ful", "restful services"],
    "graphql": ["graph ql"],
    "fastapi": ["fast api"],
    "node.js": ["nodejs", "node js", "node"],
    "react": ["react.js", "reactjs", "react js"],
    "react native": ["react-native"],
    "next.js": ["nextjs", "next js"],
    "vue.js": ["vue", "vuejs", "vue js"],
    "angular": ["angularjs", "angular js"],
    "kubernetes": ["k8s"],
    "docker": ["dockerized", "dockerised", "containerization", "containerisation"],
    "ci/cd": ["cicd", "ci cd", "continuous integration", "continuous delivery", "continuous deployment"],
    "amazon web services": ["aws"],
    "aws": ["amazon web services"],
    "google cloud platform": ["gcp"],
    "microsoft azure": ["azure"],
    "sqlalchemy": ["sql alchemy"],
    "tailwind css": ["tailwind", "tailwindcss"],
    "sql": ["structured query language"],
    "html": ["html5"],
    "css": ["css3"],
}

# "Having X clearly implies competence in Y" — market common sense. Credited as a
# partial ("probe") match, not a full one, so the score reflects real confidence.
SKILL_IMPLIES: dict[str, List[str]] = {
    "flask": ["rest apis", "python", "api development", "backend"],
    "fastapi": ["rest apis", "python", "api development", "backend", "async"],
    "django": ["rest apis", "python", "orm", "backend"],
    "express": ["rest apis", "node.js", "javascript", "backend"],
    "express.js": ["rest apis", "node.js", "javascript", "backend"],
    "spring boot": ["rest apis", "java", "backend"],
    "spring": ["rest apis", "java", "backend"],
    "react": ["javascript", "frontend", "jsx", "spa"],
    "next.js": ["react", "javascript", "frontend", "ssr"],
    "angular": ["typescript", "javascript", "frontend", "spa"],
    "vue.js": ["javascript", "frontend", "spa"],
    "typescript": ["javascript"],
    "sqlalchemy": ["sql", "orm", "databases", "postgresql"],
    "django orm": ["sql", "orm", "databases"],
    "pandas": ["python", "data analysis"],
    "numpy": ["python"],
    "pytorch": ["python", "deep learning", "machine learning"],
    "tensorflow": ["python", "deep learning", "machine learning"],
    "kubernetes": ["docker", "devops", "containers"],
    "docker": ["devops", "containers"],
    "postgresql": ["sql", "databases"],
    "mysql": ["sql", "databases"],
    "node.js": ["javascript", "backend"],
}


def _normalize(s: str) -> str:
    """Lowercase and collapse punctuation so 'Node.js' ~ 'node js' ~ 'nodejs'.
    '+' is kept so 'C++' stays distinct."""
    return re.sub(r"[^a-z0-9+]+", " ", (s or "").lower()).strip()


def _has_term(resume_norm: str, term: str) -> bool:
    t = _normalize(term)
    if not t:
        return False
    # Word-ish boundaries so 'rest' does not match 'restaurant', 'java' not
    # 'javascript'. '+' counts as part of the word: without it the boundary
    # falls between the 'c' and the '+' of "C++", so a résumé listing only C++
    # was also credited with plain C — two different skills.
    return re.search(
        r"(?<![a-z0-9+])" + re.escape(t) + r"(?![a-z0-9+])", resume_norm
    ) is not None


def _variants_of(skill_norm: str) -> List[str]:
    """All spellings that count as a full match for this skill."""
    variants = {skill_norm}
    if skill_norm in SKILL_ALIASES:
        variants.update(_normalize(a) for a in SKILL_ALIASES[skill_norm])
    # Reverse: the skill might itself be an alias of a canonical entry.
    for canon, aliases in SKILL_ALIASES.items():
        if skill_norm == _normalize(canon) or skill_norm in {_normalize(a) for a in aliases}:
            variants.add(_normalize(canon))
            variants.update(_normalize(a) for a in aliases)
    return [v for v in variants if v]


def _implied_by(resume_norm: str, skill_norm: str) -> bool:
    for src, targets in SKILL_IMPLIES.items():
        if skill_norm in {_normalize(t) for t in targets} and _has_term(resume_norm, src):
            return True
    return False


def match_skills(resume_text: str, job_skills: List[str]) -> Tuple[List[str], List[str], List[str]]:
    """Classify each required skill as matched (found or synonym), implied (a
    related skill in the résumé strongly suggests it), or missing.

    Returns (matched, implied, missing), preserving the requirement's order.
    """
    resume_norm = _normalize(resume_text)
    matched, implied, missing = [], [], []
    for skill in job_skills:
        sn = _normalize(skill)
        if any(_has_term(resume_norm, v) for v in _variants_of(sn)):
            matched.append(skill)
        elif _implied_by(resume_norm, sn):
            implied.append(skill)
        else:
            missing.append(skill)
    return matched, implied, missing


def skill_score(matched: List[str], implied: List[str], required: List[str]) -> float:
    """Percentage that credits a full point per matched skill and a half point per
    implied one — a 'probe to confirm' is worth less than a proven skill."""
    if not required:
        return 0.0
    return min(100.0, (len(matched) + 0.5 * len(implied)) / len(required) * 100)


# --- experience --------------------------------------------------------------
_MON3 = {"jan": 1, "feb": 2, "mar": 3, "apr": 4, "may": 5, "jun": 6,
         "jul": 7, "aug": 8, "sep": 9, "oct": 10, "nov": 11, "dec": 12}

# A single "Month Year" / "MM/YYYY" / "YYYY" date token (year restricted to 19xx/20xx
# so stray 4-digit numbers are not mistaken for dates).
_TOKEN = (
    r"(?:(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\.?\s*"
    r"|(?:0?[1-9]|1[0-2])[/\-.]\s*)?(?:19|20)\d{2}"
)
_PRESENT = r"present|current|till\s*date|to\s*date|now|ongoing|date"
_RANGE = re.compile(
    rf"(?P<start>{_TOKEN})\s*(?:-|–|—|to|until)\s*(?P<end>{_PRESENT}|{_TOKEN})",
    re.IGNORECASE,
)
# Ranges on a line that looks like schooling are education, not work. Degree
# abbreviations require dots/suffixes so 'M.E' can't match 'me' inside 'Acme'.
_EDU_HINT = re.compile(
    r"b\.?tech|m\.?tech|b\.e\b|m\.e\b|b\.sc\b|m\.sc\b|bachelor|master|mba|ph\.?d|"
    r"degree|universit|college|institute of technology|school|cgpa|gpa|diploma|"
    r"intermediate|higher secondary|\b10th\b|\b12th\b|class\s*x",
    re.IGNORECASE,
)


def _line_at(text: str, pos: int) -> str:
    start = text.rfind("\n", 0, pos) + 1
    end = text.find("\n", pos)
    return text[start: end if end != -1 else len(text)]


# How many preceding lines belong to the same résumé entry as a date range.
# A job entry is written as title / company / dates, so the words that say what
# the role WAS sit above the dates, not on the same line.
_ENTRY_LOOKBACK = 3


def _entry_context(text: str, pos: int) -> str:
    """The résumé entry a date range belongs to: its own line plus the lines
    directly above it, stopping at a blank line.

    Classifying a range by its own line alone is what made the internship split
    a no-op. Almost every résumé writes

        Software Engineering Intern - Infosys
        Jun 2023 - Dec 2023

    so the line holding the dates never contains the word "Intern", and every
    internship was banked as professional experience. The blank-line stop is
    what keeps the lookback from reaching into the entry above.
    """
    line_start = text.rfind("\n", 0, pos) + 1
    end = text.find("\n", pos)
    lines = [text[line_start: end if end != -1 else len(text)]]

    cursor = line_start
    for _ in range(_ENTRY_LOOKBACK):
        if cursor <= 0:
            break
        prev_end = cursor - 1                      # the '\n' before this line
        prev_start = text.rfind("\n", 0, prev_end) + 1
        prev = text[prev_start:prev_end]
        if not prev.strip():                       # blank line = entry boundary
            break
        # A line carrying its own date range belongs to the PREVIOUS entry.
        # Without this stop, a résumé that lists jobs back to back with no blank
        # line between them lets an internship at the top tag every role under
        # it — turning three years of real experience into three years of
        # internship, which is a worse error than the one being fixed.
        if _RANGE.search(prev):
            break
        lines.append(prev)
        cursor = prev_start
    return "\n".join(lines)


# Section headers. Only date ranges under a work-experience heading count toward
# years of experience — projects, certifications and training courses have their
# own dated lines that would otherwise inflate the total (a personal side-project
# running "2023 – Present", a "Aug 2022 – Apr 2023" training course, etc.).
_EXP_HEADER = re.compile(
    r"^\s*(?:work\s+|professional\s+|employment\s+|relevant\s+)?"
    r"(?:experience|employment|work history|professional background|career history)\s*:?\s*$",
    re.IGNORECASE,
)
_SECTION_HEADER = re.compile(
    r"^\s*(?:projects?|personal projects?|education|certifications?|licenses?|"
    r"skills|technical skills|achievements?|awards?|honou?rs|publications?|"
    r"summary|professional summary|profile|objective|interests|hobbies|languages|"
    r"personal details?|volunteer\w*|training|courses?|references|contact)\s*:?\s*$",
    re.IGNORECASE,
)


def _experience_section(text: str) -> tuple[str, bool]:
    """Return (text under experience heading(s), found?). Everything from an
    EXPERIENCE header until the next section header belongs to work history."""
    inside, found, out = False, False, []
    for line in text.split("\n"):
        if _EXP_HEADER.match(line):
            inside, found = True, True
            continue
        if _SECTION_HEADER.match(line):
            inside = False
            continue
        if inside:
            out.append(line)
    return "\n".join(out), found


def _month_index(token: str) -> Optional[int]:
    low = token.strip().lower()
    ym = re.search(r"(?:19|20)\d{2}", low)
    if not ym:
        return None
    year = int(ym.group(0))
    month = 1
    name = re.search(r"[a-z]{3}", low)
    num = re.match(r"\s*(0?[1-9]|1[0-2])[/\-.]", token)
    if name and name.group(0) in _MON3:
        month = _MON3[name.group(0)]
    elif num:
        month = int(num.group(1))
    return year * 12 + (month - 1)


# A role is an internship (not full professional experience) when its line says so.
_INTERN_HINT = re.compile(r"\bintern(?:ship)?\b|\btrainee\b|\barticleship\b", re.IGNORECASE)


def _merge_months(intervals: List[Tuple[int, int]]) -> int:
    """Total months across intervals with overlaps merged (concurrent roles are
    not double-counted)."""
    if not intervals:
        return 0
    intervals = sorted(intervals)
    merged = [list(intervals[0])]
    for s, e in intervals[1:]:
        if s <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], e)
        else:
            merged.append([s, e])
    return sum(e - s for s, e in merged)


def _collect_ranges(text: str, today: datetime.date) -> Tuple[int, int]:
    """Return (professional_months, internship_months) from employment date
    ranges. Education ranges are skipped; internship-titled roles are counted in
    their own bucket so they don't inflate professional experience — in the
    Indian market an internship is a distinct category, not full-time tenure."""
    cap = today.year * 12 + (today.month - 1)
    pro: List[Tuple[int, int]] = []
    intern: List[Tuple[int, int]] = []
    for m in _RANGE.finditer(text):
        line = _line_at(text, m.start())
        # Education is judged on the date's own line — a degree and its years
        # are written together.
        #
        # The intern/professional split needs more: résumés usually put the job
        # title on the line ABOVE the dates, so the date line alone never says
        # what the role was. But only look up when the date line does not
        # already carry its own title. "Engineer at Acme, Jun 2019 - Jun 2023"
        # is a complete entry; looking above it would let an unrelated sentence
        # ("Did a summer internship in college.") reclassify four years of real
        # work as an internship.
        # "Carries its own title" means a ROLE word, not merely any words. The
        # common layout "2024 - Present  |  Bengaluru, Karnataka" leaves a
        # location behind, and treating that as a title stopped the lookback
        # from ever reaching the "Software Engineer Intern" line above it.
        residual = _RANGE.sub(" ", line)
        titled = bool(_TITLE_WORD.search(residual) or _INTERN_HINT.search(residual))
        context = line if titled else _entry_context(text, m.start())
        if _EDU_HINT.search(line):
            continue
        start = _month_index(m.group("start"))
        if start is None or start > cap:
            continue
        end_raw = m.group("end").strip()
        end = cap if re.fullmatch(_PRESENT, end_raw, re.IGNORECASE) else _month_index(end_raw)
        if end is None or end < start:
            continue
        (intern if _INTERN_HINT.search(context) else pro).append((start, min(end, cap)))
    return _merge_months(pro), _merge_months(intern)


_CLAIM = re.compile(
    r"(\d{1,2}(?:\.\d+)?)\s*\+?\s*(?:years?|yrs?)(?:\s*(\d{1,2})\s*(?:months?|mos?))?",
    re.IGNORECASE,
)


def _explicit_experience_months(text: str) -> Tuple[int, int]:
    """Honour an explicit claim like '5+ years of experience' / '3 yrs 6 months'.

    Returns (professional, internship). A claim written on a line that calls
    itself an internship counts as internship: "1 year of internship
    experience" is a fresher describing their internship, and banking it as
    professional tenure was turning freshers into one-year-experienced hires —
    which is also the thing the requisition's fresher band screens on.
    """
    pro = intern = 0
    for m in _CLAIM.finditer(text or ""):
        total = int(round(float(m.group(1)) * 12)) + (int(m.group(2)) if m.group(2) else 0)
        if not 0 < total < 600:
            continue
        # Judged on the whole entry, not the claim's own line — "Data Science
        # Intern" sits above "2 years of experience in analytics" just as a job
        # title sits above its dates.
        if _INTERN_HINT.search(_entry_context(text, m.start())):
            intern = max(intern, total)
        else:
            pro = max(pro, total)
    return pro, intern


def experience_breakdown(resume_text: str, today: Optional[datetime.date] = None) -> dict:
    """Split résumé tenure into professional vs internship months.

    Date ranges are read only from the Experience section (falling back to the
    whole résumé when there is no such heading), so projects/certifications don't
    inflate the total.

    INTERNSHIPS ARE NOT PROFESSIONAL EXPERIENCE. A role whose entry calls itself
    an internship, traineeship or articleship is counted in its own bucket and
    kept out of ``professional_months`` entirely — in this market an internship
    is a distinct category, and it is the difference between a fresher and a
    one-year-experienced hire, which is exactly what a requisition's experience
    band screens on. The two figures are reported side by side so nothing is
    hidden: the tenure is still visible, it is simply not counted as tenure.
    """
    if not resume_text:
        return {"professional_months": 0, "internship_months": 0}
    today = today or datetime.date.today()
    no_phone = re.sub(r"\b(\+?\d[\d\-.\s]+)?\d{10}\b", "", resume_text)
    section, found = _experience_section(no_phone)
    pro, intern = _collect_ranges(section if found else no_phone, today)
    claim_pro, claim_intern = _explicit_experience_months(no_phone)
    pro = max(pro, claim_pro)
    intern = max(intern, claim_intern)
    return {
        "professional_months": pro if 0 < pro < 600 else 0,
        "internship_months": intern if 0 < intern < 600 else 0,
    }


def extract_experience_months(resume_text: str, today: Optional[datetime.date] = None) -> int:
    """Professional (non-internship) experience in months. See experience_breakdown."""
    return experience_breakdown(resume_text, today)["professional_months"]


def extract_internship_months(resume_text: str, today: Optional[datetime.date] = None) -> int:
    """Internship/trainee experience in months, tracked apart from full-time tenure."""
    return experience_breakdown(resume_text, today)["internship_months"]


def parse_resume_fields(data: bytes) -> dict:
    """Full deterministic parse used by POST /ai/parse-resume."""
    text = extract_text(data)
    if not text.strip():
        # Distinguish the two reasons, because the fixes are different: a
        # scanned résumé needs a text-based copy, an unsupported format needs
        # converting. "No text found" alone left the user with nothing to act on.
        if data[:4].startswith(b"%PDF"):
            message = ("This PDF has no selectable text — it looks like a scan or "
                       "an image. Upload a text-based PDF or a DOCX.")
        elif data[:8] == b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1":
            message = ("Old-format .doc files are not supported. Save it as .docx "
                       "or PDF and upload again.")
        else:
            message = "No text found in the resume — supported formats are PDF, DOCX and TXT."
        return {"ok": False, "message": message}
    it = extract_skills(text, IT_SKILLS)
    # Ordered by the vocabulary, not by set iteration: an unordered result made
    # two parses of the same file disagree about the order of the skills field.
    it_set = set(it)
    non_it = [s for s in extract_skills(text, NON_IT_SKILLS) if s not in it_set]
    exp = experience_breakdown(text)
    pro_m, intern_m = exp["professional_months"], exp["internship_months"]
    return {
        "ok": True,
        "name": extract_name(text),
        "email": extract_email(text),
        "phone": extract_phone_number(text),
        "it_skills": ", ".join(it) if it else "",
        "soft_skills": ", ".join(non_it) if non_it else "",
        "experience_months": pro_m,
        "experience_years": round(pro_m / 12, 1),
        "internship_months": intern_m,
        "internship_years": round(intern_m / 12, 1),
    }
