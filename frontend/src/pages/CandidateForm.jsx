// Add / edit a candidate as a full page (routes: /candidates/new and
// /candidates/:id/edit), replacing the old CandidateFormModal. Same shape as
// the requirement form: numbered sections on the left, a sticky completion
// rail and live preview on the right.
//
// Beyond the layout it fixes three things the modal got wrong:
//   * `client` is NOT NULL on the candidates table (models/candidate.py:36) but
//     the modal left it optional — a blank client meant a 500 on save. It is
//     now required and auto-filled from the chosen requirement.
//   * Résumé upload came last, after the fields it can auto-fill. It is now
//     section 2, so the natural order is pick job → drop résumé → review.
//   * A duplicate email/mobile was only discovered after the candidate existed
//     twice; the form now looks for one while you type.
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useNavigate, useParams } from "react-router-dom";
import { api } from "../lib/api.js";
import { fileToBase64 } from "../lib/download.js";
import { emit, EVT } from "../lib/events.js";
import { PERM } from "../lib/constants.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { Badge, CenterLoad, ErrorBox } from "../components/ui/primitives.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import ReviewModal from "../components/ui/ReviewModal.jsx";
import { employmentTypeLabel } from "../lib/employmentTypes.js";
import { findWorkMode } from "../lib/referenceData.js";
import { Search, Mail, Phone, Building2, Check } from "lucide-react";

const YES_NO = [["", "Not specified"], ["yes", "Yes"], ["no", "No"]];
const MAX_RESUME_MB = 5;
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;

// Only an ACTIVE job takes new candidates: HOLD pauses a job, CLOSED and
// ARCHIVED end it. The list is fetched unfiltered and narrowed client-side on
// JobResponse's `status` field.
const ELIGIBLE_JOB_STATUSES = new Set(["ACTIVE"]);

// Job Service returns camelCase fields and enum names; older payloads used the
// legacy snake_case names. Read either, so the picker shows real job details.
// Work-mode labels come from Job Service's reference data (V20); unknown codes pass through.
const workModeLabel = (code) => findWorkMode(code)?.label;
const pick = (...values) => values.find((v) => v !== null && v !== undefined && v !== "");
function jobView(j) {
  if (!j) return null;
  const currency = j.currency || "INR";
  const money = (v) => {
    if (v === undefined) return "?";
    const n = Number(v);
    return Number.isFinite(n) ? `${currency} ${n.toLocaleString(currency === "INR" ? "en-IN" : "en-US")}` : String(v);
  };
  return {
    shortId: String(j.id ?? "").slice(0, 8),
    title: pick(j.title, j.role) || "",
    type: employmentTypeLabel(pick(j.employmentType, j.job_type)),
    mode: workModeLabel(j.workMode) || pick(j.workMode, j.mode),
    expMin: pick(j.minExperienceYears, j.experience_min) ?? "?",
    expMax: pick(j.maxExperienceYears, j.experience_max) ?? "?",
    budgetMin: money(pick(j.minSalary, j.budget_min)),
    budgetMax: money(pick(j.maxSalary, j.budget_max)),
    openings: pick(j.numberOfPositions, j.no_of_positions) ?? "?",
  };
}

const BLANK = {
  job_id: "", client: "", name: "", email: "", mobile: "", linkedin: "",
  current_job_location: "", preferred_job_location: "", current_company: "",
  position: "", profile: "", qualifications: "", experience: "",
  relevant_experience: "", current_ctc: "", expected_ctc: "",
  reason_for_job_change: "", skills: [], serving_notice_period: "",
  last_working_date: "", period_of_notice: "", buyout: "false",
  holding_offer: "", total_offers: "", highest_package: "", remarks: "",
};

const splitList = (v) => String(v || "").split(",").map((s) => s.trim()).filter(Boolean);
const num = (v) => (String(v ?? "").trim() === "" || isNaN(Number(v)) ? null : Number(v));
const digits = (v) => String(v || "").replace(/\D/g, "");

function fromCandidate(c) {
  return {
    ...BLANK,
    job_id: c.job_id != null ? String(c.job_id) : "",
    client: c.client || "", name: c.name || "", email: c.email || "", mobile: c.mobile || "",
    // Candidate Service's CandidateResponse is camelCase, except linkedinUrl,
    // which it serializes as `linkedin` (the same key the request takes).
    linkedin: c.linkedin || "",
    current_job_location: c.currentJobLocation || "", preferred_job_location: c.preferredJobLocation || "",
    current_company: c.currentCompany || "", position: c.position || "", profile: c.profile || "",
    qualifications: c.qualifications || "", experience: c.experience || "",
    relevant_experience: c.relevantExperience || "", current_ctc: c.currentCtc || "",
    expected_ctc: c.expectedCtc || "", reason_for_job_change: c.reasonForJobChange || "",
    skills: splitList(c.skills),
    // The yes/no answer is servingNoticePeriod. Records migrated from Python
    // carry it in noticePeriod instead (Python stored it there), so fall back.
    serving_notice_period: c.servingNoticePeriod || c.noticePeriod || "",
    last_working_date: (c.lastWorkingDate || "").slice(0, 10),
    period_of_notice: c.periodOfNotice || "",
    buyout: c.buyout ? "true" : "false",
    holding_offer: c.holdingOffer || "",
    // Candidate Service parses totalOffers/highestPackage into total/packageInLpa.
    total_offers: c.total != null ? String(c.total) : "",
    highest_package: c.packageInLpa != null ? String(c.packageInLpa) : "",
    remarks: c.remarks || "",
  };
}

function validate(f, { editing }) {
  const e = {};
  if (!editing && !f.job_id) e.job_id = "Pick the requirement this candidate is for";
  // client is NOT NULL in the database — a blank one fails the insert, not validation.
  if (!f.client.trim()) e.client = "Client is required";
  if (f.name.trim().length < 2) e.name = "Full name is required";
  if (!f.email.trim()) e.email = "Email is required";
  else if (!EMAIL_RE.test(f.email.trim())) e.email = "That does not look like an email address";
  const mob = digits(f.mobile);
  if (!f.mobile.trim()) e.mobile = "Mobile is required";
  else if (mob.length < 7 || mob.length > 15) e.mobile = "Enter 7–15 digits";

  const exp = num(f.experience), rel = num(f.relevant_experience);
  if (f.experience.trim() && (exp === null || exp < 0 || exp > 60)) e.experience = "0–60 years";
  if (f.relevant_experience.trim()) {
    if (rel === null || rel < 0 || rel > 60) e.relevant_experience = "0–60 years";
    else if (exp !== null && rel > exp) e.relevant_experience = "Cannot exceed total experience";
  }
  if (f.linkedin.trim() && !/^https?:\/\/\S+\.\S+/i.test(f.linkedin.trim())) {
    e.linkedin = "Include the full URL (https://…)";
  }

  if (f.serving_notice_period === "yes" && !f.last_working_date) e.last_working_date = "Required while serving notice";
  if (f.serving_notice_period === "no" && !f.period_of_notice.trim()) e.period_of_notice = "Required — e.g. 30 days";

  if (f.holding_offer === "yes") {
    const n = num(f.total_offers), p = num(f.highest_package);
    if (!String(f.total_offers).trim()) e.total_offers = "Required";
    else if (n === null || !Number.isInteger(n) || n < 1) e.total_offers = "Whole number, 1 or more";
    if (!String(f.highest_package).trim()) e.highest_package = "Required";
    else if (p === null || p <= 0) e.highest_package = "Enter a positive number";
  }
  return e;
}

const CHECKLIST = [
  { label: "Requirement", keys: ["job_id"], createOnly: true },
  { label: "Client", keys: ["client"] },
  { label: "Full name", keys: ["name"] },
  { label: "Email", keys: ["email"] },
  { label: "Mobile", keys: ["mobile"] },
  { label: "Notice details", keys: ["last_working_date", "period_of_notice"], whenServing: true },
  { label: "Offer details", keys: ["total_offers", "highest_package"], whenHolding: true },
];

// Not required by the API, but a candidate record missing these is thin — the
// rail scores them separately so the required meter stays honest.
const RECOMMENDED = [
  { label: "Résumé on file", ok: (f, ctx) => ctx.hasResume },
  { label: "Skills", ok: (f) => f.skills.length > 0 },
  { label: "Current company", ok: (f) => !!f.current_company.trim() },
  { label: "Position", ok: (f) => !!f.position.trim() },
  { label: "Total experience", ok: (f) => !!f.experience.trim() },
  { label: "Current & expected CTC", ok: (f) => !!f.current_ctc.trim() && !!f.expected_ctc.trim() },
  { label: "Notice period answered", ok: (f) => !!f.serving_notice_period },
];

export default function CandidateForm() {
  const { id } = useParams();
  const editing = !!id;
  const navigate = useNavigate();
  const toast = useToast();
  const auth = useAuth();
  const { openModal } = useModal();

  const [form, setForm] = useState(BLANK);
  const [touched, setTouched] = useState({});
  const [submitAttempted, setSubmitAttempted] = useState(false);
  const [saving, setSaving] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [loadState, setLoadState] = useState({ loading: true, error: null });
  const [existing, setExisting] = useState(null);
  const [jobs, setJobs] = useState([]);

  const [skillDraft, setSkillDraft] = useState("");
  const [file, setFile] = useState(null);
  const [fileError, setFileError] = useState("");
  const [dragOver, setDragOver] = useState(false);
  const [parsing, setParsing] = useState(false);
  const [parseHint, setParseHint] = useState("");
  const [dupes, setDupes] = useState([]);
  const [emailSearch, setEmailSearch] = useState("");
  const [searchingEmail, setSearchingEmail] = useState(false);
  const [emailSearchResults, setEmailSearchResults] = useState([]);
  const [hasSearchedEmail, setHasSearchedEmail] = useState(false);
  const [autofilledCandidate, setAutofilledCandidate] = useState(null);

  const fileRef = useRef(null);
  const dupeTimer = useRef(null);
  const emailSearchTimer = useRef(null);

  const canSave = auth.has(editing ? PERM.C_EDIT : PERM.C_CREATE);

  // --- bootstrap ---------------------------------------------------------
  useEffect(() => {
    if (!canSave) {
      toast("You do not have permission to do that", "err");
      navigate("/candidates", { replace: true });
    }
  }, [canSave, navigate, toast]);

  useEffect(() => {
    let alive = true;
    (async () => {
      try {
        const roleStr = String(auth.role || auth.user?.user_type || auth.user?.role || "").toUpperCase();
        const isRecruiter = roleStr === "RECRUITER";
        const isHiringManager = roleStr === "HIRING_MANAGER";
        const currentUserId = auth.user?.id ?? auth.user?.user_id;

        const params = new URLSearchParams({ size: "100" });
        if (isRecruiter && currentUserId != null) {
          params.set("recruiterUserId", String(currentUserId));
        } else if (isHiringManager && currentUserId != null) {
          params.set("hiringManagerUserId", String(currentUserId));
        }

        const [cand, jobList] = await Promise.all([
          editing ? api.get(`/candidates/${id}`).then((r) => r.data) : Promise.resolve(null),
          api.get(`/jobs?${params.toString()}`)
            .then((r) => {
              let items = (r.data?.items || []).filter((j) => ELIGIBLE_JOB_STATUSES.has(j.status));
              if (isRecruiter && currentUserId != null) {
                items = items.filter((j) => {
                  if (Array.isArray(j.recruiters)) {
                    return j.recruiters.some((rec) => {
                      const rId = rec.recruiterUserId ?? rec.id ?? rec;
                      return String(rId) === String(currentUserId);
                    });
                  }
                  return true;
                });
              } else if (isHiringManager && currentUserId != null) {
                items = items.filter((j) => {
                  if (j.hiringManagerUserId != null) {
                    return String(j.hiringManagerUserId) === String(currentUserId);
                  }
                  return true;
                });
              }
              return items;
            })
            .catch(() => []),
        ]);
        if (!alive) return;
        if (!editing && !jobList.length) {
          if (isRecruiter) {
            toast("No active requirements assigned to you. You must be added to a requirement before adding candidates.", "err");
            navigate("/candidates", { replace: true });
          } else {
            toast("No active requirements to add candidates to. Post one first.", "err");
            navigate("/requirements/new", { replace: true });
          }
          return;
        }
        setJobs(jobList);
        if (cand) { setExisting(cand); setForm(fromCandidate(cand)); }
        else setForm((f) => ({ ...f, job_id: String(jobList[0].id), client: jobList[0].client || "" }));
        setLoadState({ loading: false, error: null });
      } catch (error) {
        if (alive) setLoadState({ loading: false, error });
      }
    })();
    return () => { alive = false; };
  }, [editing, id, auth.role, auth.user?.id, auth.user?.user_id, auth.user?.role, auth.user?.user_type]);

  useEffect(() => {
    if (!dirty) return undefined;
    const handler = (e) => { e.preventDefault(); e.returnValue = ""; };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [dirty]);

  useEffect(() => {
    return () => {
      clearTimeout(emailSearchTimer.current);
    };
  }, []);

  // Duplicate lookup — debounced, advisory only. A re-application is a real
  // thing, so this warns and links out rather than blocking the save.
  useEffect(() => {
    const email = form.email.trim(), mobile = digits(form.mobile);
    if (!EMAIL_RE.test(email) && mobile.length < 7) { setDupes([]); return undefined; }
    clearTimeout(dupeTimer.current);
    dupeTimer.current = setTimeout(async () => {
      try {
        const term = EMAIL_RE.test(email) ? email : mobile;
        const r = await api.get(`/candidates/search?size=5&page=1&q=${encodeURIComponent(term)}`);
        const hits = (r.data?.items || []).filter((c) =>
          String(c.id) !== String(id) &&
          ((email && (c.email || "").toLowerCase() === email.toLowerCase()) ||
           (mobile.length >= 7 && digits(c.mobile) === mobile)));
        setDupes(hits);
      } catch { setDupes([]); }
    }, 450);
    return () => clearTimeout(dupeTimer.current);
  }, [form.email, form.mobile, id]);

  // --- derived state -----------------------------------------------------
  const errors = useMemo(() => validate(form, { editing }), [form, editing]);
  const showErr = useCallback(
    (key) => (submitAttempted || touched[key]) && !!errors[key],
    [submitAttempted, touched, errors]
  );

  const checklist = useMemo(() => CHECKLIST
    .filter((c) => !(c.createOnly && editing))
    .filter((c) => !c.whenServing || !!form.serving_notice_period)
    .filter((c) => !c.whenHolding || form.holding_offer === "yes")
    .map((c) => ({ ...c, done: c.keys.every((k) => !errors[k]) })),
  [errors, editing, form.serving_notice_period, form.holding_offer]);

  const hasResume = !!file || !!existing?.resume_present;
  const strength = useMemo(
    () => RECOMMENDED.map((r) => ({ label: r.label, done: r.ok(form, { hasResume }) })),
    [form, hasResume]
  );

  const doneCount = checklist.filter((c) => c.done).length;
  const completion = Math.round((doneCount / checklist.length) * 100);
  const strengthPct = Math.round((strength.filter((s) => s.done).length / strength.length) * 100);
  const valid = Object.keys(errors).length === 0 && !fileError;
  const selectedJob = jobs.find((j) => String(j.id) === String(form.job_id));

  // --- field helpers -----------------------------------------------------
  const set = useCallback((key, value) => {
    setForm((f) => ({ ...f, [key]: value }));
    setDirty(true);
  }, []);
  const blur = useCallback((key) => setTouched((t) => ({ ...t, [key]: true })), []);

  function pickJob(jobId) {
    const job = jobs.find((j) => String(j.id) === String(jobId));
    // Client is the job's, so prefill it directly from the chosen requirement.
    // Candidate position in Section 4 represents their past/current role at their current company,
    // not the job being applied for.
    setForm((f) => ({
      ...f,
      job_id: jobId,
      client: job?.client || "",
    }));
    setDirty(true);
  }

  const addSkill = (raw) => {
    const parts = splitList(raw);
    if (!parts.length) return;
    setForm((f) => {
      const lower = new Set(f.skills.map((s) => s.toLowerCase()));
      const next = [...f.skills];
      parts.forEach((p) => { if (!lower.has(p.toLowerCase())) { next.push(p); lower.add(p.toLowerCase()); } });
      return { ...f, skills: next };
    });
    setDirty(true);
    setSkillDraft("");
  };
  const removeSkill = (s) => set("skills", form.skills.filter((x) => x !== s));

  function acceptFile(f) {
    if (!f) return;
    if (!/\.(pdf|docx)$/i.test(f.name)) { setFileError("Only PDF or DOCX files are accepted"); setFile(null); return; }
    if (f.size > MAX_RESUME_MB * 1024 * 1024) { setFileError(`File must be under ${MAX_RESUME_MB} MB`); setFile(null); return; }
    setFileError(""); setFile(f); setDirty(true); setParseHint("");
  }

  async function parseResume() {
    if (!file) { toast("Choose a résumé file first", "err"); return; }
    setParsing(true);
    try {
      const b64 = await fileToBase64(file);
      const d = (await api.post("/ai/parse-resume", { resume: b64 })).data;
      // Only fill blanks: a parse run after manual typing must not overwrite it.
      const clean = (v) => (v && !String(v).startsWith("No ") ? String(v) : "");
      let filled = 0;
      setForm((f) => {
        const next = { ...f };
        const put = (k, v) => { if (clean(v) && !String(next[k]).trim()) { next[k] = clean(v); filled++; } };
        put("name", d.name); put("email", d.email); put("mobile", d.phone);
        put("experience", d.experience_years);
        if (clean(d.it_skills) && !next.skills.length) {
          next.skills = splitList(d.it_skills);
          filled++;
        }
        return next;
      });
      setDirty(true);
      setParseHint(filled ? `✓ ${filled} empty field(s) filled — review before saving.` : "No new fields to fill — everything was already entered.");
      toast("Résumé parsed");
    } catch (err) { toast(err.message, "err"); }
    finally { setParsing(false); }
  }

  const performEmailSearch = useCallback(async (query) => {
    clearTimeout(emailSearchTimer.current);
    const q = (query !== undefined ? query : emailSearch).trim();
    if (!q) {
      setEmailSearchResults([]);
      setHasSearchedEmail(false);
      return;
    }
    setSearchingEmail(true);
    setHasSearchedEmail(true);
    try {
      const res = await api.get(`/candidates/search?size=10&page=1&q=${encodeURIComponent(q)}`);
      const items = res.data?.items || [];
      const lower = q.toLowerCase();
      // Prioritize and filter by email
      const sorted = [...items].sort((a, b) => {
        const aMatch = (a.email || "").toLowerCase() === lower;
        const bMatch = (b.email || "").toLowerCase() === lower;
        if (aMatch && !bMatch) return -1;
        if (!aMatch && bMatch) return 1;
        return 0;
      });
      setEmailSearchResults(sorted);
    } catch {
      setEmailSearchResults([]);
    } finally {
      setSearchingEmail(false);
    }
  }, [emailSearch]);

  const handleEmailSearchChange = (val) => {
    setEmailSearch(val);
    clearTimeout(emailSearchTimer.current);
    if (!val.trim()) {
      setEmailSearchResults([]);
      setHasSearchedEmail(false);
      return;
    }
    if (val.trim().length >= 3) {
      emailSearchTimer.current = setTimeout(() => {
        performEmailSearch(val);
      }, 350);
    }
  };

  const handleAutofillCandidate = async (candSummary) => {
    try {
      let fullCand = candSummary;
      try {
        const fullRes = await api.get(`/candidates/${candSummary.id}`);
        if (fullRes?.data) fullCand = fullRes.data;
      } catch {
        // Fallback to summary object
      }
      const mapped = fromCandidate(fullCand);

      setForm((prev) => ({
        ...mapped,
        // Preserve current requirement and client selection
        job_id: prev.job_id || mapped.job_id,
        client: prev.client || mapped.client,
      }));
      setDirty(true);
      setAutofilledCandidate({
        id: fullCand.id,
        name: fullCand.name,
        email: fullCand.email,
      });
      setEmailSearchResults([]);
      setHasSearchedEmail(false);
      toast(`Autofilled details for ${fullCand.name || fullCand.email}`);
    } catch (err) {
      toast(err.message || "Failed to autofill candidate details", "err");
    }
  };

  const clearEmailSearch = () => {
    clearTimeout(emailSearchTimer.current);
    setEmailSearch("");
    setEmailSearchResults([]);
    setHasSearchedEmail(false);
  };

  function jumpTo(key) {
    const el = document.querySelector(`[data-fk="${key}"]`);
    if (el) { el.scrollIntoView?.({ behavior: "smooth", block: "center" }); el.focus?.({ preventScroll: true }); }
  }

  function leave() {
    if (dirty && !window.confirm("Discard your changes and leave this page?")) return;
    navigate("/candidates");
  }

  // --- submit ------------------------------------------------------------
  // The values as they will be STORED, read back for confirmation. The
  // requisition is resolved to its role and client rather than shown as a bare
  // id, because "Job 12" is not something anyone can check.
  function reviewRows() {
    const job = selectedJob;
    const notice = form.serving_notice_period === "yes"
      ? `Serving notice${form.last_working_date ? ` · last working day ${form.last_working_date}` : ""}`
      : (form.period_of_notice.trim() || "Not serving notice");
    return [
      { label: "Name", value: form.name.trim() },
      { label: "Email", value: form.email.trim() },
      { label: "Mobile", value: form.mobile.trim() },
      { label: "Applying for", value: job ? `#${jobView(job).shortId} ${jobView(job).title} — ${job.client}` : form.job_id },
      { label: "Current company", value: form.current_company.trim() },
      { label: "Current position", value: form.position.trim() },
      { label: "Experience", value: form.experience.trim() ? `${form.experience.trim()} yrs total${form.relevant_experience.trim() ? ` · ${form.relevant_experience.trim()} yrs relevant` : ""}` : "" },
      { label: "Qualifications", value: form.qualifications.trim() },
      { label: "Skills", value: form.skills.join(", ") },
      { label: "Location", value: [form.current_job_location.trim(), form.preferred_job_location.trim() && `prefers ${form.preferred_job_location.trim()}`].filter(Boolean).join(" · ") },
      { label: "Current CTC", value: form.current_ctc.trim() },
      { label: "Expected CTC", value: form.expected_ctc.trim() },
      { label: "Notice", value: notice },
      { label: "Holding an offer", value: form.holding_offer === "yes" ? `Yes — ${form.total_offers} offer(s), highest ${form.highest_package}` : (form.holding_offer === "no" ? "No" : "") },
      { label: "Résumé", value: file ? file.name : (existing?.resume_present ? "Already on file" : "") },
      { label: "Remarks", value: form.remarks.trim() },
    ];
  }

  // Adding is what needs a last look: the row is created against a live
  // requisition, it enters the recruiter's pipeline immediately, and its email
  // is what the duplicate check keys on. Editing skips the dialog — the record
  // already exists and its current state is on screen.
  function onSubmit(e, { again = false } = {}) {
    e?.preventDefault();
    setSubmitAttempted(true);

    // Resume is only mandatory when creating: an existing candidate may
    // already have one on file (or not), and editing must not force a
    // re-upload just to save an unrelated field.
    if (!editing && !file) {
      toast("Resume is required", "err");
      return;
    }

    if (!valid) {
      const first = Object.keys(errors)[0];
      if (first) jumpTo(first);
      toast("Please fix the highlighted fields", "err");
      return;
    }
    if (editing) return save({ again });

    openModal((close) => (
      <ReviewModal
        title="Add this candidate?"
        intro={form.name.trim()}
        rows={reviewRows()}
        warnings={[
          selectedJob
            ? `They enter the pipeline for ${jobView(selectedJob).title} at SCREENING.`
            : "They enter the pipeline at SCREENING.",
          // The duplicate check already ran while typing; repeating its verdict
          // here is the last point at which acting on it is cheap.
          ...(dupes.length
            ? [`Existing candidate detected: ${dupes.map((d) => `#${d.id} ${d.name || d.email} (${d.status || "no status"})`).join(", ")}. The candidate will be attached to this requirement using their existing candidate profile.`]
            : []),
          ...(!hasResume ? ["No résumé attached — this candidate cannot be screened by Profile Analysis."] : []),
        ]}
        confirmLabel="Add candidate"
        onClose={close}
        onConfirm={() => { close(); save({ again }); }}
      />
    ));
  }

  async function save({ again = false } = {}) {
    setSaving(true);
    const payload = {
      client: form.client.trim(), name: form.name.trim(), email: form.email.trim(),
      mobile: form.mobile.trim(), profile: form.profile.trim() || null,
      skills: form.skills.join(", ") || null,
      // Candidate Service binds camelCase (CandidateCreateRequest /
      // CandidateUpdateRequest) and silently ignores unknown keys, so every
      // multi-word field must use the Java name.
      currentCompany: form.current_company.trim() || null,
      position: form.position.trim() || null,
      currentJobLocation: form.current_job_location.trim() || null,
      preferredJobLocation: form.preferred_job_location.trim() || null,
      qualifications: form.qualifications.trim() || null,
      experience: form.experience.trim() || null,
      relevantExperience: form.relevant_experience.trim() || null,
      reasonForJobChange: form.reason_for_job_change.trim() || null,
      currentCtc: form.current_ctc.trim() || null,
      expectedCtc: form.expected_ctc.trim() || null,
      linkedin: form.linkedin.trim() || null,
      remarks: form.remarks.trim() || null,
      servingNoticePeriod: form.serving_notice_period || null,
      buyout: form.buyout === "true",
      holdingOffer: form.holding_offer || null,
      recruiter: auth.user?.name || auth.user?.username || null,
    };
    // job_id is an opaque identifier (a UUID string from Java Job Service) —
    // never coerce it with parseInt()/Number(), which would mangle a UUID.
    if (!editing) payload.job_id = form.job_id;
    // An empty string is not a date and not a number — send the field only when
    // the branch that owns it is actually active.
    if (form.serving_notice_period === "yes" && form.last_working_date) payload.lastWorkingDate = form.last_working_date;
    if (form.serving_notice_period === "no") payload.periodOfNotice = form.period_of_notice.trim();
    if (form.holding_offer === "yes") {
      payload.totalOffers = String(form.total_offers).trim();
      payload.highestPackage = String(form.highest_package).trim();
    }

    try {
      if (file) payload.resume = await fileToBase64(file);

      if (editing) {
        await api.put(`/candidates/${id}`, payload);
      } else {
        // Check if candidate already exists (by email match in dupes or search)
        const normalizedEmail = form.email.trim().toLowerCase();
        let existingCandidate = dupes.find(
          (d) => (d.email && d.email.trim().toLowerCase() === normalizedEmail)
        );

        if (!existingCandidate && normalizedEmail) {
          try {
            const res = await api.get(`/candidates/search?size=5&page=1&q=${encodeURIComponent(normalizedEmail)}`);
            const items = res?.data?.items || [];
            existingCandidate = items.find(
              (c) => (c.email && c.email.trim().toLowerCase() === normalizedEmail)
            );
          } catch {
            // Ignore search error and proceed
          }
        }

        let candidateId = existingCandidate?.id;

        if (!candidateId) {
          // Candidate Service owns identity/profile only — it no longer creates
          // the Application. Job Service already validated this job when it was
          // loaded into the picker, so a second, explicit call to Application
          // Service is what actually puts the candidate in this job's pipeline.
          const created = await api.post("/candidates", payload);
          candidateId = created?.data?.id;
        }

        try {
          const appPayload = {
            candidateId,
            jobId: form.job_id,
            source: "PORTAL",
          };
          const recName = auth.user?.name || auth.user?.username;
          const recId = auth.user?.id || auth.user?.user_id;
          if (recName) appPayload.recruiter = recName;
          if (recId != null) appPayload.recruiterUserId = recId;
          await api.post("/applications", appPayload);
        } catch (appErr) {
          if (!existingCandidate) {
            // The candidate record now genuinely exists — reporting this as a
            // plain success would hide that they were never attached to the
            // requirement's pipeline. There is no rollback API, so the record
            // is left as-is and the recruiter is told exactly what happened.
            emit(EVT.CANDIDATES);
            setDirty(false);
            toast(
              `Candidate #${candidateId} was added, but could not be attached to this requirement: ${appErr.message}`,
              "err"
            );
            setSaving(false);
            navigate("/candidates");
            return;
          } else {
            // Reused existing candidate profile: report application rejection directly (e.g. duplicate on same job)
            toast(appErr.message || "Failed to add candidate to this requirement", "err");
            setSaving(false);
            return;
          }
        }
      }

      emit(EVT.CANDIDATES);
      toast(editing ? "Candidate updated" : "Candidate added");
      setDirty(false);

      if (again && !editing) {
        // Same requirement, new person.
        setForm({ ...BLANK, job_id: form.job_id, client: form.client });
        setTouched({}); setSubmitAttempted(false); setFile(null); setParseHint("");
        setDupes([]); setSaving(false);
        window.scrollTo({ top: 0, behavior: "smooth" });
        return;
      }
      navigate("/candidates");
    } catch (err) {
      toast(err.message, "err");
      setSaving(false);
    }
  }

  // --- render ------------------------------------------------------------
  if (loadState.loading) return <CenterLoad />;
  if (loadState.error) return <ErrorBox err={loadState.error} />;

  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);
  const cls = (key) => (showErr(key) ? "invalid" : "");
  const text = (key, label, opts = {}) => (
    <div className="field">
      <label>{label}{opts.required ? " *" : ""}</label>
      <input
        data-fk={key} className={cls(key)} type={opts.type || "text"} placeholder={opts.placeholder}
        inputMode={opts.inputMode} value={form[key]}
        onChange={(e) => set(key, e.target.value)} onBlur={() => blur(key)}
      />
      {err(key) || (opts.hint ? <div className="hint">{opts.hint}</div> : null)}
    </div>
  );

  return (
    <form className="req-page" onSubmit={onSubmit} noValidate>
      <div className="page-head req-head">
        <div>
          <div className="crumbs">
            <Link to="/candidates">Candidates</Link>
            <span>/</span>
            <span>{editing ? `Edit #${id}` : "New candidate"}</span>
          </div>
          <h1>{editing ? "Edit Candidate" : "Add Candidate"}</h1>
          <p className="muted req-sub">
            {editing
              ? `Editing ${existing?.name || "this candidate"} — currently ${existing?.status || "in the pipeline"}.`
              : "Pick the requirement, drop the résumé, and the rest auto-fills where it can."}
          </p>
        </div>
        <div className="spacer" />
        <div className="chip-row">
          <button type="button" className="btn" onClick={leave}>Cancel</button>
          {!editing && (
            <button type="button" className="btn" disabled={saving} onClick={(e) => onSubmit(e, { again: true })}>
              Save &amp; add another
            </button>
          )}
          <SubmitButton loading={saving}>{editing ? "Save changes" : "Add candidate"}</SubmitButton>
        </div>
      </div>

      {dupes.length > 0 && (
        <div className="notice-bar warn flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2">
            <span>⚠</span>
            <div>
              Existing candidate found: {dupes.map((d) => `#${d.id} ${d.name || d.email} (${d.status || "no status"})`).join(", ")}.
              The candidate will be added to this requirement using the existing candidate profile.
            </div>
          </div>
          <button
            type="button"
            className="btn btn-xs btn-outline shrink-0 font-bold"
            onClick={() => handleAutofillCandidate(dupes[0])}
          >
            Autofill from #{dupes[0].id}
          </button>
        </div>
      )}

      <div className="req-layout">
        <div className="req-main">
          {!editing && (
            <div className="card mb-5 p-4 border border-primary/20 bg-gradient-to-r from-primary/10 via-surface to-primary/5 rounded-xl shadow-xs space-y-3">
              <div className="flex items-center justify-between gap-2">
                <div className="flex items-center gap-2">
                  <div className="w-7 h-7 rounded-lg bg-indigo-600 text-white flex items-center justify-center shadow-xs shrink-0">
                    <Search className="w-4 h-4" />
                  </div>
                  <div>
                    <h3 className="text-xs font-bold text-text uppercase tracking-wider">
                      Search &amp; Autofill Existing Candidate
                    </h3>
                    <p className="text-[11px] text-text-muted mt-0.5">
                      Search by candidate email to automatically fill their profile details into this form (excluding résumé).
                    </p>
                  </div>
                </div>
                {autofilledCandidate && (
                  <span className="text-[11px] font-semibold text-emerald-700 bg-emerald-50 border border-emerald-200 px-2.5 py-1 rounded-full flex items-center gap-1 shrink-0">
                    <Check className="w-3 h-3" /> Autofilled: {autofilledCandidate.name || autofilledCandidate.email}
                  </span>
                )}
              </div>

              <div className="relative">
                <div className="flex gap-2">
                  <div className="relative flex-1">
                    <input
                      type="email"
                      className="w-full text-xs px-3 py-2 pl-9 rounded-lg border border-border bg-surface text-text focus:outline-none focus:border-primary shadow-xs"
                      placeholder="Enter candidate email (e.g. candidate@example.com)..."
                      value={emailSearch}
                      onChange={(e) => handleEmailSearchChange(e.target.value)}
                      onKeyDown={(e) => {
                        if (e.key === "Enter") {
                          e.preventDefault();
                          performEmailSearch();
                        }
                      }}
                    />
                    <Search className="w-4 h-4 text-text-faint absolute left-3 top-2.5" />
                    {emailSearch && (
                      <button
                        type="button"
                        className="text-text-faint hover:text-text absolute right-3 top-2 text-xs font-bold px-1 py-0.5 rounded cursor-pointer"
                        onClick={clearEmailSearch}
                        title="Clear search"
                      >
                        ✕
                      </button>
                    )}
                  </div>
                  <button
                    type="button"
                    className="btn btn-sm btn-primary text-xs flex items-center gap-1.5 px-4 shadow-xs"
                    disabled={searchingEmail || !emailSearch.trim()}
                    onClick={() => performEmailSearch()}
                  >
                    {searchingEmail ? (
                      <span>Searching...</span>
                    ) : (
                      <>
                        <Search className="w-3.5 h-3.5" />
                        <span>Search</span>
                      </>
                    )}
                  </button>
                </div>

                {/* Search Results Dropdown */}
                {hasSearchedEmail && (
                  <div className="mt-2 rounded-xl border border-border bg-surface shadow-xl overflow-hidden divide-y divide-border/60 z-20">
                    {searchingEmail ? (
                      <div className="p-4 text-center text-xs text-text-muted">
                        Searching candidates...
                      </div>
                    ) : emailSearchResults.length === 0 ? (
                      <div className="p-4 text-center text-xs text-text-muted">
                        No candidate found matching <span className="font-semibold text-text">"{emailSearch}"</span>.
                      </div>
                    ) : (
                      emailSearchResults.map((cand) => (
                        <div
                          key={cand.id}
                          onClick={() => handleAutofillCandidate(cand)}
                          className="p-3 hover:bg-primary-50/60 transition-colors cursor-pointer flex items-center justify-between gap-3 group"
                          title="Click to autofill candidate details"
                        >
                          <div className="space-y-0.5">
                            <div className="flex items-center gap-2">
                              <span className="text-xs font-bold text-text group-hover:text-primary transition-colors">
                                {cand.name || "Unnamed Candidate"}
                              </span>
                              <span className="text-[10px] text-text-faint font-mono">#{cand.id}</span>
                              {cand.position && (
                                <span className="text-[11px] text-text-muted">· {cand.position}</span>
                              )}
                            </div>
                            <div className="flex items-center gap-3 text-[11px] text-text-faint">
                              <span className="flex items-center gap-1">
                                <Mail className="w-3 h-3 text-text-faint" />
                                {cand.email}
                              </span>
                              {cand.mobile && (
                                <span className="flex items-center gap-1">
                                  <Phone className="w-3 h-3 text-text-faint" />
                                  {cand.mobile}
                                </span>
                              )}
                              {cand.currentCompany && (
                                <span className="flex items-center gap-1">
                                  <Building2 className="w-3 h-3 text-text-faint" />
                                  {cand.currentCompany}
                                </span>
                              )}
                            </div>
                          </div>
                        </div>
                      ))
                    )}
                  </div>
                )}
              </div>
            </div>
          )}

          <section className="card form-section">
            <header><span className="sec-no">1</span><div><h3>Requirement &amp; client</h3><p className="muted">Which open role this person is being put forward for.</p></div></header>
            <div className="sec-body">
              {editing ? (
                <div className="field">
                  <label>Requirement</label>
                  <div className="static-value">
                    {existing?.job_id ? `#${existing.job_id}` : "—"}
                    <span className="hint"> · the requirement cannot be changed after a candidate is created</span>
                  </div>
                </div>
              ) : (
                <div className="field">
                  <label>Requirement / Job *</label>
                  <select data-fk="job_id" className={cls("job_id")} value={form.job_id}
                    onChange={(e) => pickJob(e.target.value)} onBlur={() => blur("job_id")}>
                    <option value="">— Select a requirement —</option>
                    {jobs.map((j) => {
                      const v = jobView(j);
                      return (
                        <option key={j.id} value={j.id}>#{v.shortId} · {v.title} — {j.client} ({j.location})</option>
                      );
                    })}
                  </select>
                  {err("job_id")}
                  {selectedJob && (() => {
                    const v = jobView(selectedJob);
                    return (
                      <div className="chip-row" style={{ marginTop: 8 }}>
                        <Badge text={v.type || "—"} color="gray" />
                        <Badge text={v.mode || "—"} color="gray" />
                        <span className="hint">
                          {v.expMin}–{v.expMax} yrs · {v.budgetMin} – {v.budgetMax} · {v.openings} opening(s)
                        </span>
                      </div>
                    );
                  })()}
                </div>
              )}
              <div style={{ maxWidth: 420 }}>
                {text("client", "Client", { required: true, placeholder: "e.g. Han Digital (Internal)", hint: "Prefilled from the requirement — required by the record." })}
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">2</span><div><h3>Résumé</h3><p className="muted">Upload first — the parser fills the empty fields below for you.</p></div></header>
            <div className="sec-body">
              <div className="field">
                <div
                  className={`dropzone${dragOver ? " over" : ""}${fileError ? " invalid" : ""}`}
                  onClick={() => fileRef.current?.click()}
                  onDragOver={(e) => { e.preventDefault(); setDragOver(true); }}
                  onDragLeave={() => setDragOver(false)}
                  onDrop={(e) => { e.preventDefault(); setDragOver(false); acceptFile(e.dataTransfer.files?.[0]); }}
                >
                  <input ref={fileRef} type="file" accept=".pdf,.docx" hidden
                    onChange={(e) => acceptFile(e.target.files?.[0])} />
                  {file ? (
                    <>
                      <div className="dz-ico ok">▣</div>
                      <div><strong>{file.name}</strong><div className="cell-sub">{(file.size / 1024 / 1024).toFixed(2)} MB · click to replace</div></div>
                      <div className="spacer" />
                      <button type="button" className="btn btn-sm" onClick={(e) => { e.stopPropagation(); setFile(null); setParseHint(""); if (fileRef.current) fileRef.current.value = ""; }}>Remove</button>
                    </>
                  ) : (
                    <>
                      <div className="dz-ico">⭱</div>
                      <div>
                        <strong>Drop a résumé here or click to browse</strong>
                        <div className="cell-sub">
                          {existing?.resume_present ? "A résumé is already on file — uploading replaces it." : `PDF or DOCX, max ${MAX_RESUME_MB} MB`}
                        </div>
                      </div>
                    </>
                  )}
                </div>
                {fileError && <div className="field-err">{fileError}</div>}
                <div className="chip-row" style={{ marginTop: 10 }}>
                  <button type="button" className="btn btn-sm" onClick={parseResume} disabled={parsing || !file}>
                    {parsing ? <span className="loader" /> : "✨ Auto-fill from résumé"}
                  </button>
                  <span className="hint">{parseHint || (file ? "" : "Attach a file to enable auto-fill.")}</span>
                </div>
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">3</span><div><h3>Candidate details</h3><p className="muted">How to reach them, and where they are.</p></div></header>
            <div className="sec-body">
              <div className="grid-2">
                {text("name", "Full name", { required: true, placeholder: "e.g. Priya Raman" })}
                {text("email", "Email", { required: true, type: "email", placeholder: "name@example.com" })}
                {text("mobile", "Mobile", { required: true, inputMode: "tel", placeholder: "+91 98765 43210" })}
                {text("linkedin", "LinkedIn URL", { placeholder: "https://linkedin.com/in/…" })}
                {text("current_job_location", "Current location", { placeholder: "e.g. Chennai" })}
                {text("preferred_job_location", "Preferred location", { placeholder: "e.g. Bengaluru" })}
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">4</span><div><h3>Experience &amp; compensation</h3><p className="muted">What screening and the offer stage will be based on.</p></div></header>
            <div className="sec-body">
              <div className="grid-2">
                {text("current_company", "Current company", { placeholder: "e.g. Infosys" })}
                {text("position", "Position", { placeholder: "e.g. Senior Backend Engineer" })}
                {text("profile", "Profile", { placeholder: "e.g. Java Backend" })}
                {text("qualifications", "Qualifications", { placeholder: "e.g. B.E. Computer Science" })}
                {text("experience", "Total experience (yrs)", { inputMode: "decimal", placeholder: "e.g. 7" })}
                {text("relevant_experience", "Relevant experience (yrs)", { inputMode: "decimal", placeholder: "e.g. 5" })}
                {text("current_ctc", "Current CTC", { placeholder: "e.g. 18 LPA" })}
                {text("expected_ctc", "Expected CTC", { placeholder: "e.g. 24 LPA" })}
              </div>
              {text("reason_for_job_change", "Reason for job change", { placeholder: "e.g. Looking for more ownership of architecture" })}
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">5</span><div><h3>Skills</h3><p className="muted">Press Enter or comma to add. Used by profile matching and search.</p></div></header>
            <div className="sec-body">
              <div className="field">
                <label>Skills</label>
                <div className="chip-input" onClick={() => document.querySelector('[data-fk="skills"]')?.focus()}>
                  {form.skills.map((s) => (
                    <span className="chip" key={s}>{s}
                      <button type="button" onClick={(e) => { e.stopPropagation(); removeSkill(s); }} aria-label={`Remove ${s}`}>✕</button>
                    </span>
                  ))}
                  <input data-fk="skills" placeholder={form.skills.length ? "Add another…" : "e.g. Java, Spring Boot, Kafka"}
                    value={skillDraft}
                    onChange={(e) => { const v = e.target.value; if (v.includes(",")) addSkill(v); else setSkillDraft(v); }}
                    onKeyDown={(e) => {
                      if (e.key === "Enter") { e.preventDefault(); addSkill(skillDraft); }
                      else if (e.key === "Backspace" && !skillDraft && form.skills.length) removeSkill(form.skills[form.skills.length - 1]);
                    }}
                    onBlur={() => { if (skillDraft.trim()) addSkill(skillDraft); }}
                  />
                </div>
                <div className="hint">{form.skills.length} skill{form.skills.length === 1 ? "" : "s"} added</div>
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">6</span><div><h3>Availability &amp; offers</h3><p className="muted">Drives joining dates and how hard the negotiation will be.</p></div></header>
            <div className="sec-body">
              <div className="field" style={{ maxWidth: 420 }}>
                <label>Serving notice period?</label>
                <div className="pillset" data-fk="serving_notice_period" tabIndex={-1}>
                  {YES_NO.map(([v, l]) => (
                    <button type="button" key={v || "none"} className={`pill${form.serving_notice_period === v ? " on" : ""}`}
                      onClick={() => set("serving_notice_period", v)}>{l}</button>
                  ))}
                </div>
              </div>
              {form.serving_notice_period && (
                <div className="grid-2 reveal">
                  {form.serving_notice_period === "yes"
                    ? text("last_working_date", "Last working date", { required: true, type: "date" })
                    : text("period_of_notice", "Notice period", { required: true, placeholder: "e.g. 30 days" })}
                  <div className="field">
                    <label>Buyout option available?</label>
                    <div className="pillset">
                      {[["false", "No"], ["true", "Yes"]].map(([v, l]) => (
                        <button type="button" key={v} className={`pill${form.buyout === v ? " on" : ""}`}
                          onClick={() => set("buyout", v)}>{l}</button>
                      ))}
                    </div>
                  </div>
                </div>
              )}

              <div className="field" style={{ maxWidth: 420, marginTop: 6 }}>
                <label>Holding any other offer?</label>
                <div className="pillset" data-fk="holding_offer" tabIndex={-1}>
                  {YES_NO.map(([v, l]) => (
                    <button type="button" key={v || "none"} className={`pill${form.holding_offer === v ? " on" : ""}`}
                      onClick={() => set("holding_offer", v)}>{l}</button>
                  ))}
                </div>
              </div>
              {form.holding_offer === "yes" && (
                <div className="grid-2 reveal">
                  {text("total_offers", "No. of offers held", { required: true, inputMode: "numeric", placeholder: "e.g. 2" })}
                  {text("highest_package", "Highest package (LPA)", { required: true, inputMode: "decimal", placeholder: "e.g. 26.5" })}
                </div>
              )}
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">7</span><div><h3>Remarks</h3><p className="muted">Screening notes the next person in the pipeline should see.</p></div></header>
            <div className="sec-body">
              <div className="field">
                <label>Remarks</label>
                <textarea data-fk="remarks" rows={5} value={form.remarks}
                  placeholder="Screening summary, availability caveats, anything the interviewer should know…"
                  onChange={(e) => set("remarks", e.target.value)} />
                <div className="hint">{form.remarks.trim().length} characters</div>
              </div>
            </div>
          </section>
        </div>

        <aside className="req-side">
          <div className="card card-pad">
            <div className="side-title">
              <span>Required</span>
              <strong className={completion === 100 ? "ok" : ""}>{completion}%</strong>
            </div>
            <div className="meter" style={{ marginTop: 8 }}><span style={{ width: `${completion}%` }} /></div>
            <div className="hint" style={{ marginTop: 6 }}>{doneCount} of {checklist.length} required fields complete</div>
            <ul className="req-check">
              {checklist.map((c) => (
                <li key={c.label} className={c.done ? "done" : ""}>
                  <span className="tick">{c.done ? "✓" : "○"}</span>
                  <span>{c.label}</span>
                  {!c.done && (
                    <button type="button" className="linkish" onClick={() => jumpTo(c.keys.find((k) => errors[k]) || c.keys[0])}>Fix</button>
                  )}
                </li>
              ))}
            </ul>
          </div>

          <div className="card card-pad">
            <div className="side-title"><span>Profile strength</span><strong>{strengthPct}%</strong></div>
            <div className="meter" style={{ marginTop: 8 }}><span style={{ width: `${strengthPct}%` }} /></div>
            <div className="hint" style={{ marginTop: 6 }}>Optional, but a thin profile slows screening down.</div>
            <ul className="req-check soft">
              {strength.map((s) => (
                <li key={s.label} className={s.done ? "done" : ""}>
                  <span className="tick">{s.done ? "✓" : "○"}</span><span>{s.label}</span>
                </li>
              ))}
            </ul>
          </div>

          <div className="card card-pad preview">
            <div className="side-title"><span>Live preview</span></div>
            <h3 className="pv-role">{form.name.trim() || "Candidate name"}</h3>
            <div className="pv-client">
              {form.position.trim() || "Position"}{form.current_company.trim() ? ` · ${form.current_company.trim()}` : ""}
            </div>
            <div className="chip-row" style={{ margin: "12px 0" }}>
              <Badge text={editing ? (existing?.status || "—") : "SCREENING"} />
              {form.serving_notice_period === "yes" && <Badge text="Serving notice" color="amber" />}
              {form.holding_offer === "yes" && <Badge text="Holding offer" color="red" />}
            </div>
            <dl className="kv pv-kv">
              <dt>Email</dt><dd>{form.email.trim() || "—"}</dd>
              <dt>Mobile</dt><dd>{form.mobile.trim() || "—"}</dd>
              <dt>Experience</dt>
              <dd>{form.experience.trim() || "—"}{form.relevant_experience.trim() ? ` yrs (${form.relevant_experience.trim()} relevant)` : form.experience.trim() ? " yrs" : ""}</dd>
              <dt>CTC</dt><dd>{form.current_ctc.trim() || "—"} → {form.expected_ctc.trim() || "—"}</dd>
              <dt>Location</dt><dd>{form.current_job_location.trim() || "—"}{form.preferred_job_location.trim() ? ` → ${form.preferred_job_location.trim()}` : ""}</dd>
              <dt>Client</dt><dd>{form.client.trim() || "—"}</dd>
              <dt>Résumé</dt><dd>{hasResume ? "Attached" : "None"}</dd>
            </dl>
            {form.skills.length > 0 && (
              <div className="chip-row" style={{ marginTop: 12 }}>
                {form.skills.slice(0, 8).map((s) => <span className="badge gray" key={s}>{s}</span>)}
                {form.skills.length > 8 && <span className="hint">+{form.skills.length - 8} more</span>}
              </div>
            )}
          </div>
        </aside>
      </div>

      <div className="req-footbar">
        <span className="muted">{valid ? "Ready to save" : `${checklist.length - doneCount} required field(s) still need attention`}</span>
        <div className="spacer" />
        <button type="button" className="btn" onClick={leave}>Cancel</button>
        <SubmitButton loading={saving}>{editing ? "Save changes" : "Add candidate"}</SubmitButton>
      </div>
    </form>
  );
}
