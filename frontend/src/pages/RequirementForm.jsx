// Post / edit a requisition as a full page (route: /requirements/new and
// /requirements/:id/edit) instead of the old cramped JobModal. It lives inside
// the Shell, so the sidebar and topbar stay put while the form is open.
//
// Everything validates as you type: each keystroke re-runs the rule set, the
// completion meter and the live preview follow the form state, and the sticky
// checklist links straight to whatever is still missing. Errors only *show*
// once a field is touched (or once Post is pressed) so a blank form is not a
// wall of red.
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { Link, useLocation, useNavigate, useParams } from "react-router-dom";
import { api, toUserOptions, unwrap } from "../lib/api.js";
import { fileToBase64 } from "../lib/download.js";
import { emit, EVT } from "../lib/events.js";
import {
  PERM, FRESHER_MAX_YEARS, isFresherReq, jobStatusLabel, jobStatusColor,
} from "../lib/constants.js";
import {
  TEMPORARY_ONBOARDING_WARNING, defaultEmploymentType, employmentTypeLabel, employmentTypeLabels, isFixedTerm,
  isFreelancer, isMonthlyPay,
  isTemporary, toEmploymentType,
} from "../lib/employmentTypes.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { Badge, CenterLoad, ErrorBox } from "../components/ui/primitives.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import ReviewModal from "../components/ui/ReviewModal.jsx";
import FreelancerEngagementSections, {
  FreelancerStepper,
  FREELANCER_STEPS,
  FreelancerStepFooter,
  FreelancerRoleBasicsStep,
  FreelancerPricingStep,
  FreelancerScopeStep,
  FreelancerMilestonesStep,
  FreelancerTimelineStep,
  FreelancerReviewStep,
} from "../components/requirements/FreelancerEngagementSections.jsx";
import { useJobOptions } from "../lib/jobOptionsApi.js";
import { findWorkMode, findWorkModeByLabel, useReference, workModeList } from "../lib/referenceData.js";
import {
  BLANK_ENGAGEMENT, budgetUnitLabel, budgetUnitOf, fromEngagement, milestonesApply, toEngagementPayload,
  validateEngagement,
} from "../lib/freelancerEngagement.js";

const statusLabel = jobStatusLabel;
const statusColor = jobStatusColor;
// The form holds labels; Job Service takes the enum values. Employment types and
// work modes (labels AND rules) come from Job Service's read-only reference data
// (V20, decision D5) — nothing about them is listed here.
const defaultJobType = () => employmentTypeLabel(defaultEmploymentType());
const jobTypeValue = (label) => toEmploymentType(label) || defaultEmploymentType();
const jobTypeLabel = (value) => employmentTypeLabel(value) || defaultJobType();
const defaultWorkMode = () => workModeList()[0]?.label || "";
const toWorkMode = (label) => findWorkModeByLabel(label)?.code || label;
const fromWorkMode = (code) => findWorkMode(code)?.label || code || defaultWorkMode();
/** Whether the selected work mode needs a location (Job Service rule; unknown → required). */
const locationRequired = (label) => findWorkModeByLabel(label)?.locationRequired !== false;
const isInternship = (label) => toEmploymentType(label) === "INTERNSHIP";
// Currencies, notice periods and shift timings are the tenant's configured
// options (V20, decisions D1 and D3); notice and shift stay free text with the
// options as suggestions. The first configured option is a new form's default.
const FORM_OPTION_CATEGORIES = ["CURRENCY", "NOTICE_PERIOD", "SHIFT_TIMING"];
const MAX_JD_MB = 5;
const DRAFT_KEY = "han_ats_requirement_draft";

// Hiring a fresher and hiring a senior are different requisitions that happen to
// share a table. The level drives which experience inputs make sense, and the
// employment type drives what the money means — so both are asked up front and
// the rest of the form follows.
//
// Nothing new is stored for this: a fresher requisition *is* experience_min = 0
// with a low ceiling, which is exactly what the existing columns already say.
// Deriving it back on edit beats adding a flag that could contradict the band.
const EXPERIENCE_LEVELS = ["Experienced", "Fresher"];

// What the budget figure means per employment type. The column stores one
// string ("INR 25000") and job_type is stored beside it, so the period is
// derivable — but only if the form is honest about it while it is being typed.
// Wording per pay period, which Job Service's reference data gives per type
// (YEAR, MONTH, or PRICING_MODEL for freelancers, whose unit comes from the model).
const payBasisFor = (jobType) => {
  if (isFreelancer(jobType)) return { label: "Indicative budget", per: "", short: "" };
  if (isMonthlyPay(jobType)) {
    return isInternship(jobType)
      ? { label: "Monthly stipend", per: "per month", short: "/mo" }
      : { label: "Monthly rate", per: "per month", short: "/mo" };
  }
  return { label: "Annual CTC", per: "per year", short: "/yr" };
};
const FREELANCER_OPTION_CATEGORIES = ["PRICING_MODEL", "PAYMENT_BASIS", "ENGAGEMENT_TYPE", "AVAILABILITY"];
const FIELD_TO_STEP = {
  client: 1, role: 1, department: 1, location: 1, mode: 1, no_of_positions: 1,
  eng_pricing: 2, eng_basis: 2, eng_type: 2, eng_hours: 2, budget_min: 2, budget_max: 2,
  eng_overview: 3, eng_deliverables: 3, eng_acceptance: 3,
  eng_milestones: 4,
  eng_start: 5, eng_end: 5, eng_availability: 5,
  experience_min: 6, skills: 6, detailed_jd: 6,
};
const termLabel = (t) => (isInternship(t) ? "Internship duration (months)" : "Contract duration (months)");

// A fixed list, not free text: JobPost.department has no DB-level taxonomy,
// but a hiring manager's own department (Users & Roles) is exactly one of
// these three, and any spelling that doesn't match one exactly falls back to
// showing every hiring manager instead of the right one — a free-text field
// with only a datalist *suggestion* let that happen silently. Add a
// department here only once a hiring manager actually covers it.
const DEPARTMENTS = ["Engineering", "Annotation", "Corporate"];

// A blank form. Defaults that are business choices (employment type, work mode,
// currency, notice period, shift) come from the reference data / configured
// options, so this is a function evaluated after they have loaded.
const blankForm = () => ({
  client: "", role: "", department: "", hiring_manager: "", location: "", job_type: defaultJobType(),
  contract_months: "", mode: defaultWorkMode(), job_status: "ACTIVE", experience_level: "Experienced",
  experience_min: "", experience_max: "",
  currency: "", budget_min: "", budget_max: "", no_of_positions: "1",
  notice_period: "", shift_timings: "", skills: [], preferred_skills: [],
  recruiters: [], detailed_jd: "",
  eng: BLANK_ENGAGEMENT,
});

// Budgets are stored as one string ("INR 1200000"), so split the prefix back off.
const stripCur = (v) => String(v || "").replace(/^[A-Za-z]+\s*/, "").trim();
const curOf = (v) => (String(v || "").match(/^([A-Za-z]{3})\b/) || [])[1] || "";
const splitList = (v) => String(v || "").split(",").map((s) => s.trim()).filter(Boolean);
const num = (v) => (String(v ?? "").trim() === "" || isNaN(Number(v)) ? null : Number(v));
// Form fields are strings (inputs + validate() use .trim()); Job Service sends numbers.
const str = (v, fallback = "") => (v === null || v === undefined ? fallback : String(v));

// Formatting only: Indian digit grouping for rupees, otherwise international.
function formatMoney(amount, currency, symbol) {
  const n = num(amount);
  if (n === null) return "—";
  const locale = currency === "INR" ? "en-IN" : "en-US";
  return `${symbol || ""}${new Intl.NumberFormat(locale).format(n)}`;
}


function fromJob(j) {
  return {
    ...blankForm(),
    client: j.client || "", role: j.title || "", department: j.department || "",
    hiring_manager: j.hiringManagerUserId != null ? String(j.hiringManagerUserId) : "",
    location: j.location || "",
    job_type: jobTypeLabel(j.employmentType),
    contract_months: str(j.contractDurationMonths),
    mode: fromWorkMode(j.workMode),
    job_status: j.status,
    experience_level: isFresherReq(j.minExperienceYears, j.maxExperienceYears) ? "Fresher" : "Experienced",
    experience_min: str(j.minExperienceYears), experience_max: str(j.maxExperienceYears),
    currency: j.currency || "",
    budget_min: str(j.minSalary), budget_max: str(j.maxSalary),
    no_of_positions: str(j.numberOfPositions, "1"),
    notice_period: j.noticePeriod || "", shift_timings: j.shiftTimings || "",
    skills: Array.isArray(j.requiredSkills) ? j.requiredSkills : splitList(j.requiredSkills),
    // Sent back unchanged on save: the form used to send [] and wipe them.
    preferred_skills: Array.isArray(j.preferredSkills) ? j.preferredSkills : splitList(j.preferredSkills),
    eng: fromEngagement(j.engagement),
    recruiters: Array.isArray(j.recruiters) ? j.recruiters.map((r) => String(r.recruiterUserId ?? r.id ?? r)) : [],
    detailed_jd: j.description || "",
  };
}

// Every rule the backend enforces (schemas/job.py: JobCreate) plus the sanity
// checks it cannot express — max >= min on both experience and budget.
function validate(f, jobOptions) {
  const e = {};
  if (f.client.trim().length < 2) e.client = "Client name is required";
  if (f.role.trim().length < 2) e.role = "Role title is required";
  // Hiring manager is optional: it can be assigned later from the
  // Requirements list ("Assign recruiters & hiring manager").
  if (locationRequired(f.mode) && !f.location.trim()) e.location = "Location is required";

  // A fresher requisition has no minimum to ask about — it is pinned to 0 and
  // only the ceiling is a decision, so only the ceiling is validated.
  // Freelancer: hiring level and the employee min–max band do not apply; only
  // an optional minimum relevant experience is asked.
  const eMin = num(f.experience_min), eMax = num(f.experience_max);
  const freelance = isFreelancer(f.job_type);
  if (freelance) {
    if (String(f.experience_min).trim() !== "" && (eMin === null || eMin < 0 || eMin > 60)) {
      e.experience_min = "0–60 years";
    }
  } else if (f.experience_level === "Fresher") {
    if (String(f.experience_max).trim() === "") e.experience_max = "Required";
    else if (eMax === null || eMax < 0 || eMax > FRESHER_MAX_YEARS) {
      e.experience_max = `0–${FRESHER_MAX_YEARS} years for a fresher role`;
    }
  } else {
    if (f.experience_min.trim() === "") e.experience_min = "Required";
    else if (eMin === null || eMin < 0 || eMin > 60) e.experience_min = "0–60 years";
    if (f.experience_max.trim() === "") e.experience_max = "Required";
    else if (eMax === null || eMax < 0 || eMax > 60) e.experience_max = "0–60 years";
    else if (eMin !== null && eMax < eMin) e.experience_max = "Must be ≥ min experience";
  }

  const bMin = num(f.budget_min), bMax = num(f.budget_max);
  if (f.budget_min.trim() === "") e.budget_min = "Required";
  else if (bMin === null || bMin <= 0) e.budget_min = "Enter a positive amount";
  if (f.budget_max.trim() === "") e.budget_max = "Required";
  else if (bMax === null || bMax <= 0) e.budget_max = "Enter a positive amount";
  else if (bMin !== null && bMax < bMin) e.budget_max = "Must be ≥ min budget";

  const pos = num(f.no_of_positions);
  if (f.no_of_positions.trim() === "") e.no_of_positions = "Required";
  else if (pos === null || pos < 1 || pos > 999 || !Number.isInteger(pos)) e.no_of_positions = "1–999 openings";

  // Notice period and shift are employee concepts; a freelancer's start and
  // working-hours overlap are asked in the engagement sections instead.
  if (!freelance && !f.notice_period.trim()) e.notice_period = "Required";
  if (!freelance && !f.shift_timings.trim()) e.shift_timings = "Required";
  if (!f.mode.trim()) e.mode = "Required";
  if (!f.skills.length) e.skills = "Add at least one skill";
  if (f.detailed_jd.trim().length < 40) e.detailed_jd = "Describe the role in at least 40 characters";

  if (isFixedTerm(f.job_type)) {
    const m = num(f.contract_months);
    const noun = isInternship(f.job_type) ? "internships" : "contract roles";
    if (String(f.contract_months).trim() === "") e.contract_months = `Required for ${noun}`;
    else if (m === null || m < 1 || m > 120) e.contract_months = "1–120 months";
  }
  if (isFreelancer(f.job_type)) Object.assign(e, validateEngagement(f.eng, jobOptions, num(f.budget_max)));
  return e;
}

// Sticky checklist — one row per required block, with the fields it covers so
// "Fix" can focus the first offender.
const CHECKLIST = [
  { label: "Client", keys: ["client"] },
  { label: "Role title", keys: ["role"] },
  { label: "Location", keys: ["location"] },
  { label: "Duration", keys: ["contract_months"], onlyFixedTerm: true },
  { label: "Experience", keys: ["experience_min", "experience_max"], notFreelancer: true },
  { label: "Budget range", freelancerLabel: "Indicative budget", keys: ["budget_min", "budget_max"] },
  { label: "Openings", keys: ["no_of_positions"] },
  { label: "Notice period", keys: ["notice_period"], notFreelancer: true },
  { label: "Shift timings", keys: ["shift_timings"], notFreelancer: true },
  { label: "Work mode", keys: ["mode"] },
  { label: "Skills", freelancerLabel: "Skills & experience", keys: ["skills"], freelancerKeys: ["skills", "experience_min"] },
  { label: "Job description", keys: ["detailed_jd"] },
  { label: "Engagement & pricing", keys: ["eng_pricing", "eng_basis", "eng_type", "eng_hours"], onlyFreelancer: true },
  { label: "Project scope", keys: ["eng_overview", "eng_deliverables"], onlyFreelancer: true },
  { label: "Milestones", keys: ["eng_milestones"], onlyFreelancer: true, onlyWithMilestones: true },
  { label: "Timeline & availability", keys: ["eng_start", "eng_end", "eng_availability"], onlyFreelancer: true },
];

export default function RequirementForm() {
  const { id } = useParams();
  const editing = !!id;
  const navigate = useNavigate();
  const location = useLocation();
  const toast = useToast();
  const auth = useAuth();
  const { openModal } = useModal();

  useReference(); // re-render if the reference data (re)loads
  const [form, setForm] = useState(blankForm);
  const [touched, setTouched] = useState({});
  const [submitAttempted, setSubmitAttempted] = useState(false);
  const [saving, setSaving] = useState(false);
  const [dirty, setDirty] = useState(false);
  const [loadState, setLoadState] = useState({ loading: editing, error: null });
  const [jobMeta, setJobMeta] = useState(null);   // jd_pdf_present etc. on edit

  const [skillDraft, setSkillDraft] = useState("");
  const [preferredDraft, setPreferredDraft] = useState("");
  // Shown under the budget when it was cleared because its meaning changed.
  const [budgetNote, setBudgetNote] = useState("");
  const [file, setFile] = useState(null);
  const [fileError, setFileError] = useState("");
  const [dragOver, setDragOver] = useState(false);
  const [recruiterOptions, setRecruiterOptions] = useState({ options: [], matched_department: true });
  const [recruiterQuery, setRecruiterQuery] = useState("");
  const [hmOptions, setHmOptions] = useState({ options: [], matched_department: true });
  const [suggestions, setSuggestions] = useState({ clients: [], locations: [] });
  const [draftFound, setDraftFound] = useState(false);
  const [freelancerStep, setFreelancerStep] = useState(1);
  const [freelancerViewMode, setFreelancerViewMode] = useState("all");

  const fileRef = useRef(null);

  const canManage = auth.has(PERM.JOB);

  // --- bootstrap ---------------------------------------------------------
  useEffect(() => {
    if (!canManage) {
      toast("You do not have permission to manage requirements", "err");
      navigate("/requirements", { replace: true });
    }
  }, [canManage, navigate, toast]);

  useEffect(() => {
    let alive = true;
    if (!editing) {
      // A half-typed requisition survives an accidental navigation away.
      try {
        const raw = localStorage.getItem(DRAFT_KEY);
        if (raw) { setForm({ ...blankForm(), ...JSON.parse(raw) }); setDraftFound(true); }
      } catch { /* corrupt draft — ignore */ }
      return () => { alive = false; };
    }
    const preloaded = location.state?.job;
    if (preloaded) {
      setForm(fromJob(preloaded));
      setJobMeta(preloaded);
      setLoadState({ loading: false, error: null });
      return () => { alive = false; };
    }
    api.get(`/jobs/${id}`)
      .then((r) => { if (!alive) return; const j = unwrap(r); setForm(fromJob(j)); setJobMeta(j); setLoadState({ loading: false, error: null }); })
      .catch((error) => { if (alive) setLoadState({ loading: false, error }); });
    return () => { alive = false; };
  }, [editing, id, location.state]);

  useEffect(() => {
    // Client / location autocomplete comes from what has already been posted,
    // so the same client is not spelled three different ways across requisitions.
    api.get("/jobs?size=200&page=1").then((r) => {
      const items = r.data?.items || [];
      setSuggestions({
        clients: [...new Set(items.map((j) => j.client).filter(Boolean))].sort(),
        locations: [...new Set(items.map((j) => j.location).filter(Boolean))].sort(),
      });
    }).catch(() => { });
  }, []);

  // Re-fetched on every department change so picking a department narrows
  // both the recruiter and hiring-manager choices live, same filter+fallback
  // the "Assign recruiters & hiring manager" modal on the Requirements list
  // uses (an under-tagged department falls back to showing everyone rather
  // than going empty).
  useEffect(() => {
    const q = form.department ? `?department=${encodeURIComponent(form.department)}` : "";
    api.get(`/users/recruiter-options${q}`)
      .then((r) => setRecruiterOptions(toUserOptions(r)))
      .catch(() => setRecruiterOptions({ options: [], matched_department: true }));
    api.get(`/users/hiring-manager-options${q}`)
      .then((r) => setHmOptions(toUserOptions(r)))
      .catch(() => setHmOptions({ options: [], matched_department: true }));
  }, [form.department]);

  // Persist the draft (create only) as the user types.
  useEffect(() => {
    if (editing || !dirty) return;
    try { localStorage.setItem(DRAFT_KEY, JSON.stringify(form)); } catch { /* quota */ }
  }, [form, dirty, editing]);

  // Native guard for tab close / reload; in-app navigation is guarded by the
  // Cancel button's confirm.
  useEffect(() => {
    if (!dirty) return undefined;
    const handler = (e) => { e.preventDefault(); e.returnValue = ""; };
    window.addEventListener("beforeunload", handler);
    return () => window.removeEventListener("beforeunload", handler);
  }, [dirty]);

  // --- derived state -----------------------------------------------------
  const freelancer = isFreelancer(form.job_type);
  // Freelancer choices are the tenant's configured options, loaded only when needed.
  const jobOptions = useJobOptions(FREELANCER_OPTION_CATEGORIES, { enabled: freelancer });
  const formOptions = useJobOptions(FORM_OPTION_CATEGORIES);
  const currencyChoices = formOptions.options.CURRENCY || [];
  const noticeOptions = formOptions.options.NOTICE_PERIOD || [];
  const noticeSuggestions = noticeOptions.map((o) => o.label);
  // Configured defaults (V20): the notice period a new requirement starts with
  // (defaultForExperienced, seeded "30 Days"; else the first option) and the one
  // that replaces it for a fresher or internship role (defaultForFreshers,
  // seeded "Immediate"). Only that untouched default is swapped; anything the
  // user chose or typed is kept.
  const experiencedNotice = (noticeOptions.find((o) => o.attributes?.defaultForExperienced)
    || noticeOptions[0])?.label || "";
  const fresherNotice = noticeOptions.find((o) => o.attributes?.defaultForFreshers)?.label || "";
  const fresherNoticeFor = (current) =>
    (fresherNotice && experiencedNotice && current === experiencedNotice ? fresherNotice : current);
  const shiftSuggestions = (formOptions.options.SHIFT_TIMING || []).map((o) => o.label);
  const symbolOf = (code) => formOptions.byCode("CURRENCY", code)?.attributes?.symbol || "";
  const money = (amount, currency) => formatMoney(amount, currency, symbolOf(currency));

  // A new requirement starts with the first configured currency and shift (Admin
  // controls the order) and the configured experienced-hire notice period.
  // Editing never changes saved values.
  useEffect(() => {
    if (editing || formOptions.loading) return;
    setForm((f) => {
      const next = { ...f };
      if (!f.currency && currencyChoices[0]) next.currency = currencyChoices[0].code;
      if (!f.notice_period && experiencedNotice) {
        next.notice_period = f.experience_level === "Fresher" ? fresherNoticeFor(experiencedNotice) : experiencedNotice;
      }
      if (!f.shift_timings && shiftSuggestions[0]) next.shift_timings = shiftSuggestions[0];
      return next;
    });
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [editing, formOptions.loading]);
  const errors = useMemo(() => validate(form, jobOptions), [form, jobOptions]);
  const showErr = useCallback(
    (key) => (submitAttempted || touched[key]) && !!errors[key],
    [submitAttempted, touched, errors]
  );
  const checklist = useMemo(
    () => CHECKLIST.filter((c) => !c.onlyFixedTerm || isFixedTerm(form.job_type))
      .filter((c) => (freelancer ? !c.notFreelancer : !c.onlyFreelancer))
      .filter((c) => !c.onlyWithMilestones || milestonesApply(jobOptions, form.eng.pricingModel))
      .map((c) => {
        const keys = (freelancer && c.freelancerKeys) || c.keys;
        return { ...c, keys, label: (freelancer && c.freelancerLabel) || c.label, done: keys.every((k) => !errors[k]) };
      }),
    [errors, form.job_type, freelancer, jobOptions, form.eng.pricingModel]
  );
  const doneCount = checklist.filter((c) => c.done).length;
  const completion = Math.round((doneCount / checklist.length) * 100);
  const valid = Object.keys(errors).length === 0 && !fileError;

  const optionLabel = (cat, code) => (code ? jobOptions.byCode(cat, code)?.label || code : "");
  const hoursAsked = !!jobOptions.byCode("PRICING_MODEL", form.eng.pricingModel)?.attributes?.requiresHoursPerWeek;
  const basePayBasis = payBasisFor(form.job_type);
  const freelanceUnit = freelancer ? budgetUnitLabel(jobOptions, form.eng.pricingModel) : null;
  const payBasis = freelancer
    ? { ...basePayBasis, per: freelanceUnit || "(per the pricing model)", short: "" }
    : basePayBasis;
  const isFresher = form.experience_level === "Fresher";
  // Placeholders sized to the basis: a monthly stipend shown as "1200000" reads
  // as an instruction to type a yearly figure into a monthly field.
  const payPlaceholder = freelancer ? ["Minimum", "Maximum"] : payBasis.short === "/mo"
    ? (isInternship(form.job_type) ? ["15000", "25000"] : ["80000", "120000"])
    : ["1200000", "1900000"];

  const stepStatus = useMemo(() => {
    if (!freelancer) return {};
    const s1Keys = ["client", "role", "location", "mode", "no_of_positions"];
    const s2Keys = ["eng_pricing", "eng_basis", "budget_min", "budget_max", ...(hoursAsked ? ["eng_hours"] : [])];
    const s3Keys = ["eng_overview", "eng_deliverables"];
    const s4Keys = milestonesApply(jobOptions, form.eng.pricingModel) ? ["eng_milestones"] : [];
    const s5Keys = ["eng_start", "eng_end", "eng_availability"];
    const s6Keys = ["skills", "detailed_jd", "experience_min"];

    const check = (keys) => ({
      isComplete: keys.every((k) => !errors[k]),
      hasError: keys.some((k) => showErr(k)),
    });

    return {
      1: check(s1Keys),
      2: check(s2Keys),
      3: check(s3Keys),
      4: check(s4Keys),
      5: check(s5Keys),
      6: check(s6Keys),
    };
  }, [freelancer, errors, showErr, hoursAsked, jobOptions, form.eng.pricingModel]);

  // Freelancer adds its scope and timeline sections (and milestones, when the
  // pricing model uses them) after Engagement & pricing.
  const sec = (n) => (freelancer ? n + (milestonesApply(jobOptions, form.eng.pricingModel) ? 3 : 2) : n);

  // Currency + budget range: in the employee compensation section, or inside a
  // freelancer's Engagement & pricing section (quoted in the pricing model's unit).
  const renderBudgetFields = () => (
    <div className="grid-3">
      <div className="field">
        <label>Currency</label>
        <select value={form.currency} onChange={(e) => set("currency", e.target.value)}>
          {!form.currency && <option value="">— Select —</option>}
          {form.currency && !currencyChoices.some((c) => c.code === form.currency) && (
            <option value={form.currency}>{form.currency}</option>
          )}
          {currencyChoices.map((c) => (
            <option key={c.code} value={c.code}>{c.code}{c.attributes?.symbol ? ` (${c.attributes.symbol})` : ""}</option>
          ))}
        </select>
      </div>
      <div className="field">
        <label>{payBasis.label} min *</label>
        <div className="prefixed">
          <span>{symbolOf(form.currency)}</span>
          <input data-fk="budget_min" className={cls("budget_min")} inputMode="numeric" placeholder={payPlaceholder[0]}
            value={form.budget_min} onChange={(e) => set("budget_min", e.target.value.replace(/[^\d.]/g, ""))} onBlur={() => blur("budget_min")} />
        </div>
        {err("budget_min") || <div className="hint">{money(form.budget_min, form.currency)} {payBasis.per}</div>}
      </div>
      <div className="field">
        <label>{payBasis.label} max *</label>
        <div className="prefixed">
          <span>{symbolOf(form.currency)}</span>
          <input data-fk="budget_max" className={cls("budget_max")} inputMode="numeric" placeholder={payPlaceholder[1]}
            value={form.budget_max} onChange={(e) => set("budget_max", e.target.value.replace(/[^\d.]/g, ""))} onBlur={() => blur("budget_max")} />
        </div>
        {err("budget_max") || <div className="hint">{money(form.budget_max, form.currency)} {payBasis.per}</div>}
      </div>
      {budgetNote && <div className="hint warn" role="status" style={{ gridColumn: "1 / -1" }}>{budgetNote}</div>}
    </div>
  );

  const filteredRecruiters = useMemo(() => {
    const q = recruiterQuery.trim().toLowerCase();
    return recruiterOptions.options.filter((o) => !q || `${o.name} @${o.username}`.toLowerCase().includes(q));
  }, [recruiterOptions, recruiterQuery]);

  // --- field helpers -----------------------------------------------------
  const set = useCallback((key, value) => {
    setForm((f) => ({ ...f, [key]: value }));
    setDirty(true);
  }, []);
  const blur = useCallback((key) => setTouched((t) => ({ ...t, [key]: true })), []);

  // Level and type carry defaults for each other. Picking "Fresher" pins the
  // floor to 0 and, if the ceiling is still an experienced-band number, resets
  // it — leaving "0–8 years" behind a Fresher pill would be a lie on the req.
  function setLevel(level) {
    setForm((f) => {
      if (level === "Experienced") {
        return { ...f, experience_level: level, experience_min: f.experience_min === "0" ? "" : f.experience_min };
      }
      const keepMax = num(f.experience_max) !== null && num(f.experience_max) <= FRESHER_MAX_YEARS;
      return {
        ...f, experience_level: level, experience_min: "0",
        experience_max: keepMax ? f.experience_max : "1",
        // Freshers are not serving notice anywhere.
        notice_period: fresherNoticeFor(f.notice_period),
      };
    });
    setDirty(true);
  }

  function setJobType(type) {
    // A salary band and a freelance rate are different numbers: crossing between
    // Freelancer and any employee type clears the budget rather than silently
    // reinterpreting it. Everything else is kept in the form (so switching back
    // restores it); only the current type's fields are ever submitted.
    const crossing = isFreelancer(type) !== isFreelancer(form.job_type);
    if (crossing && (form.budget_min || form.budget_max)) {
      setBudgetNote("Budget cleared: it means something different for this employment type.");
    } else if (crossing) {
      setBudgetNote("");
    }
    setForm((f) => {
      const next = { ...f, job_type: type };
      if (isFreelancer(type) !== isFreelancer(f.job_type)) { next.budget_min = ""; next.budget_max = ""; }
      if (!isFixedTerm(type)) next.contract_months = "";
      // An internship is a fresher role unless someone says otherwise; flip the
      // default rather than forcing it, since conversion interns exist.
      if (isInternship(type) && f.experience_level === "Experienced" && !isFreelancer(f.job_type)) {
        next.experience_level = "Fresher";
        next.experience_min = "0";
        if (!(num(f.experience_max) !== null && num(f.experience_max) <= FRESHER_MAX_YEARS)) next.experience_max = "1";
        next.notice_period = fresherNoticeFor(f.notice_period);
      }
      return next;
    });
    setDirty(true);
  }

  const addSkill = (raw) => {
    // One paste of "React, Node, AWS" becomes three chips.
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
    blur("skills");
  };
  const removeSkill = (s) => { set("skills", form.skills.filter((x) => x !== s)); blur("skills"); };

  const addPreferred = (raw) => {
    const parts = splitList(raw);
    if (!parts.length) return;
    setForm((f) => {
      const lower = new Set([...f.preferred_skills, ...f.skills].map((s) => s.toLowerCase()));
      const next = [...f.preferred_skills];
      parts.forEach((p) => { if (!lower.has(p.toLowerCase())) { next.push(p); lower.add(p.toLowerCase()); } });
      return { ...f, preferred_skills: next };
    });
    setDirty(true);
    setPreferredDraft("");
  };
  const removePreferred = (s) => set("preferred_skills", form.preferred_skills.filter((x) => x !== s));
  // Changing to a pricing model with a different budget unit (per hour → whole
  // project, …) clears the budget, which would otherwise change meaning.
  const setEng = (eng) => {
    const before = budgetUnitOf(jobOptions, form.eng.pricingModel);
    const after = budgetUnitOf(jobOptions, eng.pricingModel);
    if (before && after && before !== after && (form.budget_min || form.budget_max)) {
      setForm((f) => ({ ...f, eng, budget_min: "", budget_max: "" }));
      setBudgetNote("Budget cleared: the new pricing model quotes it " + (budgetUnitLabel(jobOptions, eng.pricingModel) || "differently") + ".");
      setDirty(true);
      return;
    }
    set("eng", eng);
  };

  const toggleRecruiter = (idVal) => {
    const sId = String(idVal);
    setForm((f) => ({
      ...f,
      recruiters: f.recruiters.includes(sId) ? f.recruiters.filter((r) => r !== sId) : [...f.recruiters, sId],
    }));
    setDirty(true);
  };

  // Acts on the currently filtered/visible list, not every recruiter account —
  // matching the "select all" on the quick-assign modal, so a department- or
  // search-narrowed view doesn't silently pull in names the user can't see.
  const selectAllRecruiters = (on) => {
    setForm((f) => {
      const visibleActive = filteredRecruiters
        .filter((o) => o.active !== false && o.is_active !== false)
        .map((o) => String(o.id));
      const next = new Set(f.recruiters);
      visibleActive.forEach((sId) => (on ? next.add(sId) : next.delete(sId)));
      return { ...f, recruiters: [...next] };
    });
    setDirty(true);
  };

  function acceptFile(f) {
    if (!f) return;
    const ok = /\.(pdf|docx)$/i.test(f.name);
    if (!ok) { setFileError("Only PDF or DOCX files are accepted"); setFile(null); return; }
    if (f.size > MAX_JD_MB * 1024 * 1024) { setFileError(`File must be under ${MAX_JD_MB} MB`); setFile(null); return; }
    setFileError(""); setFile(f); setDirty(true);
  }

  const goToFreelancerStep = useCallback((step) => {
    setFreelancerStep(step);
    window.scrollTo?.({ top: 120, behavior: "smooth" });
  }, []);

  const nextFreelancerStep = useCallback(() => {
    setFreelancerStep((s) => Math.min(6, s + 1));
    window.scrollTo?.({ top: 120, behavior: "smooth" });
  }, []);

  const prevFreelancerStep = useCallback(() => {
    setFreelancerStep((s) => Math.max(1, s - 1));
    window.scrollTo?.({ top: 120, behavior: "smooth" });
  }, []);

  const handleSaveDraft = useCallback(() => {
    try {
      localStorage.setItem(DRAFT_KEY, JSON.stringify(form));
      toast("Draft saved locally");
    } catch {
      toast("Failed to save draft", "err");
    }
  }, [form, toast]);

  function focusFirstError() {
    setSubmitAttempted(true);
    const first = Object.keys(errors)[0];
    if (!first) return;
    if (freelancer && FIELD_TO_STEP[first]) {
      setFreelancerStep(FIELD_TO_STEP[first]);
    }
    setTimeout(() => {
      const el = document.querySelector(`[data-fk="${first}"]`);
      if (el) { el.scrollIntoView?.({ behavior: "smooth", block: "center" }); el.focus?.({ preventScroll: true }); }
  
    }, 40);
    return;

  }

  function jumpTo(key) {
    if (freelancer && FIELD_TO_STEP[key]) {
      setFreelancerStep(FIELD_TO_STEP[key]);
    }
    setTimeout(() => {
      const el = document.querySelector(`[data-fk="${key}"]`);
      if (el) { el.scrollIntoView?.({ behavior: "smooth", block: "center" }); el.focus?.({ preventScroll: true }); }
    }, 40);

  }

  function leave() {
    if (dirty && !window.confirm("Discard your changes and leave this page?")) return;
    navigate("/requirements");
  }

  function discardDraft() {
    try { localStorage.removeItem(DRAFT_KEY); } catch { /* ignore */ }
    setForm(blankForm()); setTouched({}); setSubmitAttempted(false);
    setFile(null); setFileError(""); setDirty(false); setDraftFound(false);
  }

  // --- submit ------------------------------------------------------------
  // The values as they will be STORED, read back for confirmation. Derived from
  // the same `form` the payload is built from, and labelled with the period the
  // money is quoted in — the column keeps only the figure, so "25,000" alone
  // cannot be checked.
  function hiringManagerName() {
    const match = hmOptions.options.find((o) => String(o.id) === String(form.hiring_manager));
    return match ? match.name : form.hiring_manager;
  }

  function freelancerReviewRows() {
    const label = (cat, code) => jobOptions.byCode(cat, code)?.label || code;
    const e = form.eng;
    const msValue = (m) => (m.kind === "amount" ? money(m.value, form.currency) : m.value + "%");
    return [
      { label: "Pricing model", value: label("PRICING_MODEL", e.pricingModel) },
      { label: "Payment basis", value: e.paymentBasis ? label("PAYMENT_BASIS", e.paymentBasis) : "" },
      { label: "Engagement type", value: e.engagementType ? label("ENGAGEMENT_TYPE", e.engagementType) : "" },
      { label: "Hours per week", value: e.hours },
      { label: "Project overview", value: e.overview.trim() },
      { label: "Deliverables", value: e.deliverables.filter((d) => d.trim()).join("; ") },
      { label: "Milestones", value: e.milestones.map((m) => m.description + " (" + msValue(m) + ")").join("; ") },
      { label: "Timeline", value: e.start + " → " + (e.ongoing ? "ongoing" : e.end) },
      { label: "Availability", value: e.availability.map((c) => label("AVAILABILITY", c)).join(", ") },
    ];
  }

  function reviewRows() {
    const term = isFixedTerm(form.job_type) ? `${form.contract_months} months` : "";
    return [
      { label: "Client", value: form.client.trim() },
      { label: "Role", value: form.role.trim() },
      { label: "Employment type", value: [form.job_type, term].filter(Boolean).join(" · ") },
      ...(freelancer
        ? [{ label: "Minimum relevant experience", value: form.experience_min ? `${form.experience_min} yrs` : "" }]
        : [
          { label: "Hiring level", value: isFresher ? `Fresher (0–${form.experience_max} yrs)` : "Experienced" },
          { label: "Experience", value: `${isFresher ? 0 : form.experience_min}–${form.experience_max} yrs` },
        ]),
      { label: payBasis.label, value: `${money(form.budget_min, form.currency)} – ${money(form.budget_max, form.currency)} ${payBasis.per}` },
      { label: "Location / mode", value: [form.location.trim(), form.mode].filter(Boolean).join(" · ") },
      { label: "Openings", value: String(form.no_of_positions).trim() },
      ...(freelancer ? [] : [
        { label: "Notice period", value: form.notice_period },
        { label: "Shift", value: form.shift_timings },
      ]),
      { label: "Skills", value: form.skills.join(", ") },
      { label: "Preferred skills", value: form.preferred_skills.join(", ") },
      ...(freelancer ? freelancerReviewRows() : []),
      { label: "Recruiters", value: form.recruiters.join(", ") },
      { label: "Hiring manager", value: hiringManagerName() || "Unassigned" },
      { label: "JD file", value: file ? file.name : "" },
      { label: "Description", value: form.detailed_jd.trim() },
    ];
  }

  // A new job is ACTIVE as soon as Job Service persists it — there is no
  // approval step. Status is never sent from this form: Hold / Resume / Close /
  // Reopen are separate lifecycle actions (runWorkflow below). ACTIVE is
  // internal only; publishing to LinkedIn or the careers page is separate.
  function onSubmit(e, { again = false } = {}) {
    e?.preventDefault();
    setSubmitAttempted(true);
    if (!valid) { focusFirstError(); toast("Please fix the highlighted fields", "err"); return; }
    if (editing) return save({ again });

    openModal((close) => (
      <ReviewModal
        title="Post this requirement?"
        intro={`${form.role.trim()} · ${form.client.trim()}`}
        rows={reviewRows()}
        warnings={[
          ...(isFreelancer(form.job_type)
            ? ["Freelance hires are engaged through a rate card raised on their application (no offer) and handed to the Freelancer Portal, not to HRMS payroll."]
            : []),
          ...(isTemporary(form.job_type) ? [TEMPORARY_ONBOARDING_WARNING] : []),
        ]}
        confirmLabel="Post Requirement"
        onClose={close}
        onConfirm={() => { close(); save({ again }); }}
      />
    ));
  }

  async function save({ again = false } = {}) {
    setSaving(true);

    const hiringManagerId = Number(form.hiring_manager);
    const payload = {
      client: form.client.trim(),
      title: form.role.trim(),
      description: form.detailed_jd.trim(),
      department: form.department.trim() || null,
      hiringManagerUserId: Number.isInteger(hiringManagerId) && hiringManagerId > 0 ? hiringManagerId : null,
      location: locationRequired(form.mode) ? form.location.trim() : (form.location.trim() || null),
      employmentType: jobTypeValue(form.job_type),
      workMode: toWorkMode(form.mode),
      // Freelancer: only an optional minimum; the employee band is not sent.
      minExperienceYears: freelancer ? num(form.experience_min) : Number(form.experience_min),
      maxExperienceYears: freelancer ? null : Number(form.experience_max),
      minSalary: Number(form.budget_min),
      maxSalary: Number(form.budget_max),
      currency: form.currency,
      shiftTimings: freelancer ? null : form.shift_timings.trim(),
      noticePeriod: freelancer ? null : form.notice_period.trim(),
      contractDurationMonths: isFixedTerm(form.job_type) ? Number(form.contract_months) : null,
      numberOfPositions: Number(form.no_of_positions),
      recruiterUserIds: (form.recruiters || []).map(Number).filter((n) => Number.isInteger(n) && n > 0),
      requiredSkills: form.skills,
      preferredSkills: form.preferred_skills,
      interviewRounds: [],
      engagement: freelancer ? toEngagementPayload(form.eng, jobOptions) : null,
    };

    try {
      if (file) payload.jdDocument = await fileToBase64(file);

      let saved;
      if (editing) {
        saved = await api.put(`/jobs/${id}`, payload);
      } else {
        saved = await api.post("/jobs", payload);
      }

      try { localStorage.removeItem(DRAFT_KEY); } catch { /* ignore */ }
      emit(EVT.JOBS);
      toast(editing ? "Requirement updated" : "Requirement posted successfully");
      setDirty(false);

      if (again && !editing) {
        setForm((f) => ({
          ...blankForm(), client: f.client, location: f.location, currency: f.currency,
          shift_timings: f.shift_timings, notice_period: f.notice_period, mode: f.mode
        }));
        setTouched({}); setSubmitAttempted(false); setFile(null); setSaving(false);
        window.scrollTo({ top: 0, behavior: "smooth" });
        return;
      }
      navigate("/requirements");
    } catch (err) {
      toast(err.message, "err");
      setSaving(false);
    }
  }

  // HOLD / ACTIVE (resume) / CLOSED go through PATCH /status; a CLOSED job is
  // only made ACTIVE again by the explicit reopen action.
  async function runWorkflow(action) {
    if (!id || saving) return;
    setSaving(true);
    try {
      const response = action === "reopen"
        ? await api.post(`/jobs/${id}/reopen`)
        : await api.patch(`/jobs/${id}/status`, { status: action });

      const next = response?.status || (action === "reopen" ? "ACTIVE" : action);
      setForm((f) => ({ ...f, job_status: next }));
      setJobMeta((m) => ({ ...(m || {}), status: next }));
      emit(EVT.JOBS);
      toast(`Requirement moved to ${statusLabel(next)}`);
    } catch (err) {
      toast(err.message, "err");
    } finally {
      setSaving(false);
    }
  }

  // --- render ------------------------------------------------------------
  if (loadState.loading) return <CenterLoad />;
  if (loadState.error) return <ErrorBox err={loadState.error} />;

  const err = (key) => (showErr(key) ? <div className="field-err">{errors[key]}</div> : null);
  const cls = (key) => (showErr(key) ? "invalid" : "");

  return (
    <form className="req-page" onSubmit={onSubmit} noValidate>
      <div className="page-head req-head">
        <div>
          <div className="crumbs">
            <Link to="/requirements">Requirements</Link>
            <span>/</span>
            <span>{editing ? `Edit #${id}` : "New requirement"}</span>
          </div>
          <h1>{editing ? "Edit Requirement" : "Post a Requirement"}</h1>
          <p className="muted req-sub">
            {editing
              ? "Changes go live for every assigned recruiter as soon as you save."
              : "Fill in the requisition below. Everything validates as you type."}
          </p>
        </div>
        <div className="spacer" />
        <div className="chip-row">
          {editing && form.job_status !== "ARCHIVED" && (
            <>
              {form.job_status === "HOLD" ? (
                <button
                  type="button"
                  className="btn btn-warning"
                  disabled={saving}
                  onClick={() => runWorkflow("ACTIVE")}
                  title="Resume requirement to allow adding candidates"
                >
                  ▶️ Resume Job
                </button>
              ) : form.job_status !== "CLOSED" ? (
                <button
                  type="button"
                  className="btn"
                  style={{ borderColor: "var(--warning)", color: "var(--warning)" }}
                  disabled={saving}
                  onClick={() => runWorkflow("HOLD")}
                  title="Put requirement on hold — candidates cannot be added while on hold"
                >
                  ⏸️ Hold Job
                </button>
              ) : null}

              {form.job_status === "CLOSED" ? (
                <button
                  type="button"
                  className="btn"
                  disabled={saving}
                  onClick={() => runWorkflow("reopen")}
                  title="Reopen requirement to allow adding candidates"
                >
                  🔓 Reopen Job
                </button>
              ) : (
                <button
                  type="button"
                  className="btn btn-danger"
                  disabled={saving}
                  onClick={() => runWorkflow("CLOSED")}
                  title="Close requirement — hiring completed, candidates cannot be added"
                >
                  🔒 Close Job
                </button>
              )}
            </>
          )}
          <button type="button" className="btn" onClick={leave}>Cancel</button>
          {!editing && (
            <button type="button" className="btn" disabled={saving} onClick={(e) => onSubmit(e, { again: true })}>
              Post &amp; add another
            </button>
          )}
          <SubmitButton loading={saving}>{editing ? "Save changes" : "Post Requirement"}</SubmitButton>
        </div>
      </div>

      {editing && form.job_status === "HOLD" && (
        <div className="notice-bar" style={{ background: "var(--warning-soft)", borderColor: "var(--warning)", color: "var(--warning)", marginBottom: 16 }}>
          <span style={{ fontSize: 16 }}>⏸️</span>
          <div><strong>Requirement is On Hold:</strong> Recruitment is paused. No new candidates can be added to this job.</div>
          <div className="spacer" />
          <button type="button" className="btn btn-sm btn-warning" onClick={() => runWorkflow("ACTIVE")}>Resume Job</button>
        </div>
      )}

      {editing && form.job_status === "CLOSED" && (
        <div className="notice-bar" style={{ background: "var(--danger-soft)", borderColor: "var(--danger)", color: "var(--danger)", marginBottom: 16 }}>
          <span style={{ fontSize: 16 }}>🔒</span>
          <div><strong>Requirement is Closed:</strong> Hiring for this role is completed. No new candidates can be added to this job.</div>
          <div className="spacer" />
          <button type="button" className="btn btn-sm" onClick={() => runWorkflow("reopen")}>Reopen Job</button>
        </div>
      )}

      {draftFound && (
        <div className="notice-bar">
          <span>◆</span>
          <div>An unsaved draft was restored from your last visit.</div>
          <div className="spacer" />
          <button type="button" className="btn btn-sm" onClick={discardDraft}>Start fresh</button>
        </div>
      )}

      <div className="req-layout">
        {/* ---------------- main column ---------------- */}
                <div className="req-main">
          {freelancer ? (
            <div className="freelancer-wizard-container">
              <FreelancerStepper
                currentStep={freelancerStep}
                onSelectStep={goToFreelancerStep}
                stepStatus={stepStatus}
                viewMode={freelancerViewMode}
                onToggleViewMode={setFreelancerViewMode}
                showMilestones={milestonesApply(jobOptions, form.eng.pricingModel)}
                milestonesRequired={!!jobOptions.byCode("PRICING_MODEL", form.eng.pricingModel)?.attributes?.requiresMilestones}
              />

              {freelancerViewMode === "wizard" ? (
                <>
                  {freelancerStep === 1 && (
                    <FreelancerRoleBasicsStep
                      form={form}
                      set={set}
                      blur={blur}
                      showErr={showErr}
                      errors={errors}
                      cls={cls}
                      err={err}
                      suggestions={suggestions}
                      setJobType={setJobType}
                      editing={editing}
                      stepNumber={1}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={1}
                          nextStepTitle="Engagement & Pricing"
                          onNext={nextFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                        />
                      }
                    />
                  )}
                  {freelancerStep === 2 && (
                    <FreelancerPricingStep
                      eng={form.eng}
                      setEng={setEng}
                      opts={jobOptions}
                      showErr={showErr}
                      errors={errors}
                      blur={blur}
                      budgetSlot={renderBudgetFields()}
                      stepNumber={2}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={2}
                          prevStepTitle="Role & Client"
                          nextStepTitle="Project Scope"
                          onPrev={prevFreelancerStep}
                          onNext={nextFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                        />
                      }
                    />
                  )}
                  {freelancerStep === 3 && (
                    <FreelancerScopeStep
                      eng={form.eng}
                      setEng={setEng}
                      showErr={showErr}
                      errors={errors}
                      blur={blur}
                      stepNumber={3}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={3}
                          prevStepTitle="Engagement & Pricing"
                          nextStepTitle="Milestones & Payment"
                          onPrev={prevFreelancerStep}
                          onNext={nextFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                        />
                      }
                    />
                  )}
                  {freelancerStep === 4 && (
                    <FreelancerMilestonesStep
                      eng={form.eng}
                      setEng={setEng}
                      opts={jobOptions}
                      showErr={showErr}
                      errors={errors}
                      blur={blur}
                      currency={form.currency}
                      symbol={symbolOf(form.currency)}
                      stepNumber={4}
                      onContinue={nextFreelancerStep}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={4}
                          prevStepTitle="Project Scope"
                          nextStepTitle="Timeline & Availability"
                          onPrev={prevFreelancerStep}
                          onNext={nextFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                        />
                      }
                    />
                  )}
                  {freelancerStep === 5 && (
                    <FreelancerTimelineStep
                      eng={form.eng}
                      setEng={setEng}
                      opts={jobOptions}
                      showErr={showErr}
                      errors={errors}
                      blur={blur}
                      stepNumber={5}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={5}
                          prevStepTitle="Milestones & Payment"
                          nextStepTitle="Skills, JD & Review"
                          onPrev={prevFreelancerStep}
                          onNext={nextFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                        />
                      }
                    />
                  )}
                  {freelancerStep === 6 && (
                    <FreelancerReviewStep
                      form={form}
                      set={set}
                      blur={blur}
                      showErr={showErr}
                      errors={errors}
                      cls={cls}
                      err={err}
                      skillDraft={skillDraft}
                      setSkillDraft={setSkillDraft}
                      addSkill={addSkill}
                      removeSkill={removeSkill}
                      preferredDraft={preferredDraft}
                      setPreferredDraft={setPreferredDraft}
                      addPreferred={addPreferred}
                      removePreferred={removePreferred}
                      file={file}
                      fileRef={fileRef}
                      fileError={fileError}
                      dragOver={dragOver}
                      setDragOver={setDragOver}
                      acceptFile={acceptFile}
                      jobMeta={jobMeta}
                      setFile={setFile}
                      hmOptions={hmOptions}
                      recruiterOptions={recruiterOptions}
                      filteredRecruiters={filteredRecruiters}
                      recruiterQuery={recruiterQuery}
                      setRecruiterQuery={setRecruiterQuery}
                      toggleRecruiter={toggleRecruiter}
                      selectAllRecruiters={selectAllRecruiters}
                      hiringManagerName={hiringManagerName}
                      money={money}
                      jobOptions={jobOptions}
                      stepNumber={6}
                      footerSlot={
                        <FreelancerStepFooter
                          currentStep={6}
                          prevStepTitle="Timeline & Availability"
                          onPrev={prevFreelancerStep}
                          onSaveDraft={handleSaveDraft}
                          onSubmit={onSubmit}
                          saving={saving}
                          editing={editing}
                          valid={valid}
                        />
                      }
                    />
                  )}
                </>
              ) : (
                <>
                  <FreelancerRoleBasicsStep
                    form={form}
                    set={set}
                    blur={blur}
                    showErr={showErr}
                    errors={errors}
                    cls={cls}
                    err={err}
                    suggestions={suggestions}
                    setJobType={setJobType}
                    editing={editing}
                    stepNumber={1}
                  />
                  <FreelancerPricingStep
                    eng={form.eng}
                    setEng={setEng}
                    opts={jobOptions}
                    showErr={showErr}
                    errors={errors}
                    blur={blur}
                    budgetSlot={renderBudgetFields()}
                    stepNumber={2}
                  />
                  <FreelancerScopeStep
                    eng={form.eng}
                    setEng={setEng}
                    showErr={showErr}
                    errors={errors}
                    blur={blur}
                    stepNumber={3}
                  />
                  <FreelancerMilestonesStep
                    eng={form.eng}
                    setEng={setEng}
                    opts={jobOptions}
                    showErr={showErr}
                    errors={errors}
                    blur={blur}
                    currency={form.currency}
                    symbol={symbolOf(form.currency)}
                    stepNumber={4}
                  />
                  <FreelancerTimelineStep
                    eng={form.eng}
                    setEng={setEng}
                    opts={jobOptions}
                    showErr={showErr}
                    errors={errors}
                    blur={blur}
                    stepNumber={5}
                  />
                  <FreelancerReviewStep
                    form={form}
                    set={set}
                    blur={blur}
                    showErr={showErr}
                    errors={errors}
                    cls={cls}
                    err={err}
                    skillDraft={skillDraft}
                    setSkillDraft={setSkillDraft}
                    addSkill={addSkill}
                    removeSkill={removeSkill}
                    preferredDraft={preferredDraft}
                    setPreferredDraft={setPreferredDraft}
                    addPreferred={addPreferred}
                    removePreferred={removePreferred}
                    file={file}
                    fileRef={fileRef}
                    fileError={fileError}
                    dragOver={dragOver}
                    setDragOver={setDragOver}
                    acceptFile={acceptFile}
                    jobMeta={jobMeta}
                    setFile={setFile}
                    hmOptions={hmOptions}
                    recruiterOptions={recruiterOptions}
                    filteredRecruiters={filteredRecruiters}
                    recruiterQuery={recruiterQuery}
                    setRecruiterQuery={setRecruiterQuery}
                    toggleRecruiter={toggleRecruiter}
                    selectAllRecruiters={selectAllRecruiters}
                    hiringManagerName={hiringManagerName}
                    money={money}
                    jobOptions={jobOptions}
                    stepNumber={6}
                    footerSlot={
                      <FreelancerStepFooter
                        currentStep={6}
                        prevStepTitle="Timeline & Availability"
                        onPrev={prevFreelancerStep}
                        onSaveDraft={handleSaveDraft}
                        onSubmit={onSubmit}
                        saving={saving}
                        editing={editing}
                        valid={valid}
                      />
                    }
                  />
                </>
              )}
            </div>
          ) : (
            <>

          <section className="card form-section">
            <header><span className="sec-no">1</span><div><h3>Role &amp; client</h3><p className="muted">Who the hire is for and what they will be called.</p></div></header>
            <div className="sec-body">
              <div className="grid-2">
                <div className="field">
                  <label>Client *</label>
                  <input data-fk="client" className={cls("client")} list="client-options" placeholder="e.g. HAN Digital"
                    value={form.client} onChange={(e) => set("client", e.target.value)} onBlur={() => blur("client")} />
                  <datalist id="client-options">{suggestions.clients.map((c) => <option key={c} value={c} />)}</datalist>
                  {err("client")}
                </div>
                <div className="field">
                  <label>Role title *</label>
                  <input data-fk="role" className={cls("role")} placeholder="e.g. Senior Java Backend Engineer"
                    value={form.role} onChange={(e) => set("role", e.target.value)} onBlur={() => blur("role")} />
                  {err("role")}
                </div>
                <div className="field">
                  <label>Department</label>
                  <select data-fk="department" className={cls("department")}
                    value={form.department} onChange={(e) => set("department", e.target.value)} onBlur={() => blur("department")}>
                    <option value="">— Unassigned —</option>
                    {DEPARTMENTS.map((d) => <option key={d} value={d}>{d}</option>)}
                  </select>
                </div>
                <div className="field">
                  <label>Location *</label>
                  <input data-fk="location" className={cls("location")} list="location-options" placeholder="e.g. Bengaluru, Karnataka"
                    value={form.location} onChange={(e) => set("location", e.target.value)} onBlur={() => blur("location")} />
                  <datalist id="location-options">{suggestions.locations.map((l) => <option key={l} value={l} />)}</datalist>
                  {err("location")}
                </div>
                <div className="field">
                  <label>Work mode *</label>
                  <div className="pillset" data-fk="mode" tabIndex={-1}>
                    {workModeList().map(({ label: m }) => (
                      <button type="button" key={m} className={`pill${form.mode === m ? " on" : ""}`} onClick={() => set("mode", m)}>{m}</button>
                    ))}
                  </div>
                </div>
                <div className="field">
                  <label>Employment type *</label>
                  <div className="pillset">
                    {employmentTypeLabels().map((t) => (
                      <button type="button" key={t} className={`pill${form.job_type === t ? " on" : ""}`} onClick={() => setJobType(t)}>{t}</button>
                    ))}
                  </div>
                  <div className="hint">
                    {freelancer
                      ? "Freelance work is priced by an engagement model, not a salary — the sections below change to match."
                      : "Sets whether the budget is annual or monthly, and whether a term applies."}
                  </div>
                  {isTemporary(form.job_type) && (
                    <div className="hint warn" role="note">{TEMPORARY_ONBOARDING_WARNING}</div>
                  )}
                </div>
                {!freelancer && (
                <div className="field">
                  <label>Hiring level *</label>
                  <div className="pillset" data-fk="experience_level" tabIndex={-1}>
                    {EXPERIENCE_LEVELS.map((l) => (
                      <button type="button" key={l} className={`pill${form.experience_level === l ? " on" : ""}`} onClick={() => setLevel(l)}>{l}</button>
                    ))}
                  </div>
                  <div className="hint">
                    {form.experience_level === "Fresher"
                      ? "No minimum experience — you only set the ceiling you will still consider."
                      : "Screened against a min–max years band."}
                  </div>
                </div>
                )}
                {editing && (
                  <div className="field">
                    <label>Status</label>
                    <div className="chip-row">
                      <Badge text={statusLabel(form.job_status)} color={statusColor(form.job_status)} />
                    </div>
                  </div>
                )}
              </div>
              {isFixedTerm(form.job_type) && (
                <div className="field reveal" style={{ maxWidth: 320 }}>
                  <label>{termLabel(form.job_type)} *</label>
                  <input data-fk="contract_months" className={cls("contract_months")} inputMode="numeric"
                    placeholder={isInternship(form.job_type) ? "e.g. 6" : "e.g. 12"}
                    value={form.contract_months} onChange={(e) => set("contract_months", e.target.value)} onBlur={() => blur("contract_months")} />
                  {err("contract_months")}
                </div>
              )}
            </div>
          </section>

          {freelancer ? (
            <FreelancerEngagementSections eng={form.eng} setEng={setEng} opts={jobOptions} showErr={showErr}
              errors={errors} blur={blur} currency={form.currency} symbol={symbolOf(form.currency)} startNumber={2}
              budgetSlot={renderBudgetFields()} />
          ) : (
          <section className="card form-section">
            <header><span className="sec-no">2</span><div>
              <h3>Experience &amp; {payBasis.label.toLowerCase()}</h3>
              <p className="muted">
                {form.experience_level === "Fresher"
                  ? `Fresher ${form.job_type.toLowerCase()} — ${payBasis.label.toLowerCase()} quoted ${payBasis.per}.`
                  : `The band recruiters will screen against — ${payBasis.label.toLowerCase()} quoted ${payBasis.per}.`}
              </p>
            </div></header>
            <div className="sec-body">
              <div className="grid-2">
                {form.experience_level === "Fresher" ? (
                  <>
                    <div className="field">
                      <label>Min experience (yrs)</label>
                      <div className="static-value">0 — fresher requisition</div>
                      <div className="hint">Switch the hiring level to “Experienced” to set a floor.</div>
                    </div>
                    <div className="field">
                      <label>Max experience accepted (yrs) *</label>
                      <input data-fk="experience_max" className={cls("experience_max")} inputMode="decimal" placeholder="e.g. 1"
                        value={form.experience_max} onChange={(e) => set("experience_max", e.target.value)} onBlur={() => blur("experience_max")} />
                      {err("experience_max") || <div className="hint">Up to {FRESHER_MAX_YEARS} years — internships and trainee stints still count as fresher.</div>}
                    </div>
                  </>
                ) : (
                  <>
                    <div className="field">
                      <label>Min experience (yrs) *</label>
                      <input data-fk="experience_min" className={cls("experience_min")} inputMode="decimal" placeholder="e.g. 4"
                        value={form.experience_min} onChange={(e) => set("experience_min", e.target.value)} onBlur={() => blur("experience_min")} />
                      {err("experience_min")}
                    </div>
                    <div className="field">
                      <label>Max experience (yrs) *</label>
                      <input data-fk="experience_max" className={cls("experience_max")} inputMode="decimal" placeholder="e.g. 8"
                        value={form.experience_max} onChange={(e) => set("experience_max", e.target.value)} onBlur={() => blur("experience_max")} />
                      {err("experience_max")}
                    </div>
                  </>
                )}
              </div>
              {renderBudgetFields()}
            </div>
          </section>
          )}

          <section className="card form-section">
            <header><span className="sec-no">{sec(3)}</span><div>
              <h3>{freelancer ? "Openings" : "Hiring logistics"}</h3>
              <p className="muted">{freelancer
                ? "How many freelancers this requirement is for."
                : "Headcount, joining window and working hours."}</p>
            </div></header>
            <div className="sec-body">
              <div className="grid-3">
                <div className="field">
                  <label>No. of positions *</label>
                  <div className="stepper">
                    <button type="button" className="icon-btn" onClick={() => set("no_of_positions", String(Math.max(1, (num(form.no_of_positions) || 1) - 1)))}>−</button>
                    <input data-fk="no_of_positions" className={cls("no_of_positions")} inputMode="numeric"
                      value={form.no_of_positions} onChange={(e) => set("no_of_positions", e.target.value.replace(/\D/g, ""))} onBlur={() => blur("no_of_positions")} />
                    <button type="button" className="icon-btn" onClick={() => set("no_of_positions", String(Math.min(999, (num(form.no_of_positions) || 0) + 1)))}>＋</button>
                  </div>
                  {err("no_of_positions")}
                </div>
                {!freelancer && (<>
                <div className="field">
                  <label>Notice period *</label>
                  <input data-fk="notice_period" className={cls("notice_period")} list="notice-options" placeholder="e.g. 30 Days"
                    value={form.notice_period} onChange={(e) => set("notice_period", e.target.value)} onBlur={() => blur("notice_period")} />
                  <datalist id="notice-options">{noticeSuggestions.map((n) => <option key={n} value={n} />)}</datalist>
                  {err("notice_period")}
                </div>
                <div className="field">
                  <label>Shift timings *</label>
                  <input data-fk="shift_timings" className={cls("shift_timings")} list="shift-options" placeholder="e.g. General Shift (10:00 AM - 7:00 PM IST)"
                    value={form.shift_timings} onChange={(e) => set("shift_timings", e.target.value)} onBlur={() => blur("shift_timings")} />
                  <datalist id="shift-options">{shiftSuggestions.map((s) => <option key={s} value={s} />)}</datalist>
                  {err("shift_timings")}
                </div>
                </>)}
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">{sec(4)}</span><div>
              <h3>{freelancer ? "Skills & experience" : "Skills"}</h3>
              <p className="muted">Press Enter or comma to add. These drive profile matching.</p>
            </div></header>
            <div className="sec-body">
              {freelancer && (
                <div className="field" style={{ maxWidth: 320 }}>
                  <label htmlFor="freelance-min-exp">Minimum relevant experience (yrs)</label>
                  <input id="freelance-min-exp" data-fk="experience_min" className={cls("experience_min")} inputMode="decimal"
                    placeholder="Optional, e.g. 3" value={form.experience_min}
                    onChange={(e) => set("experience_min", e.target.value)} onBlur={() => blur("experience_min")} />
                  {err("experience_min") || <div className="hint">Freelancers are not banded by hiring level.</div>}
                </div>
              )}
              <div className="field">
                <label>Required skills *</label>
                <div className={`chip-input${showErr("skills") ? " invalid" : ""}`} onClick={() => document.querySelector('[data-fk="skills"]')?.focus()}>
                  {form.skills.map((s) => (
                    <span className="chip" key={s}>{s}
                      <button type="button" onClick={(e) => { e.stopPropagation(); removeSkill(s); }} aria-label={`Remove ${s}`}>✕</button>
                    </span>
                  ))}
                  <input data-fk="skills" placeholder={form.skills.length ? "Add another…" : "e.g. Java, Spring Boot, Kafka"}
                    value={skillDraft}
                    onChange={(e) => {
                      const v = e.target.value;
                      if (v.includes(",")) addSkill(v); else setSkillDraft(v);
                    }}
                    onKeyDown={(e) => {
                      if (e.key === "Enter") { e.preventDefault(); addSkill(skillDraft); }
                      else if (e.key === "Backspace" && !skillDraft && form.skills.length) removeSkill(form.skills[form.skills.length - 1]);
                    }}
                    onBlur={() => { if (skillDraft.trim()) addSkill(skillDraft); blur("skills"); }}
                  />
                </div>
                {err("skills") || <div className="hint">{form.skills.length} skill{form.skills.length === 1 ? "" : "s"} added</div>}
              </div>
              <div className="field">
                <label htmlFor="preferred-skills">Preferred skills</label>
                <div className="chip-input" onClick={() => document.getElementById("preferred-skills")?.focus()}>
                  {form.preferred_skills.map((s) => (
                    <span className="chip" key={s}>{s}
                      <button type="button" onClick={(e) => { e.stopPropagation(); removePreferred(s); }} aria-label={"Remove " + s}>✕</button>
                    </span>
                  ))}
                  <input id="preferred-skills" placeholder={form.preferred_skills.length ? "Add another…" : "Nice to have, e.g. Python"}
                    value={preferredDraft}
                    onChange={(e) => {
                      const v = e.target.value;
                      if (v.includes(",")) addPreferred(v); else setPreferredDraft(v);
                    }}
                    onKeyDown={(e) => {
                      if (e.key === "Enter") { e.preventDefault(); addPreferred(preferredDraft); }
                      else if (e.key === "Backspace" && !preferredDraft && form.preferred_skills.length) {
                        removePreferred(form.preferred_skills[form.preferred_skills.length - 1]);
                      }
                    }}
                    onBlur={() => { if (preferredDraft.trim()) addPreferred(preferredDraft); }}
                  />
                </div>
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">{sec(5)}</span><div><h3>Job description</h3><p className="muted">What recruiters and candidates will read.</p></div></header>
            <div className="sec-body">
              <div className="field">
                <label>Detailed JD *</label>
                <textarea data-fk="detailed_jd" className={cls("detailed_jd")} rows={9}
                  placeholder="Responsibilities, must-have background, team context, interview process…"
                  value={form.detailed_jd} onChange={(e) => set("detailed_jd", e.target.value)} onBlur={() => blur("detailed_jd")} />
                <div className="counter-row">
                  {err("detailed_jd") || <span className="hint">Aim for a few short paragraphs.</span>}
                  <span className="spacer" />
                  <span className={`hint${form.detailed_jd.trim().length < 40 ? " warn" : ""}`}>{form.detailed_jd.trim().length} characters</span>
                </div>
              </div>

              <div className="field">
                <label>JD document (optional — PDF or DOCX, max {MAX_JD_MB} MB)</label>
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
                      <button type="button" className="btn btn-sm" onClick={(e) => { e.stopPropagation(); setFile(null); if (fileRef.current) fileRef.current.value = ""; }}>Remove</button>
                    </>
                  ) : (
                    <>
                      <div className="dz-ico">⭱</div>
                      <div>
                        <strong>Drop a file here or click to browse</strong>
                        <div className="cell-sub">
                          {jobMeta?.jd_pdf_present ? "A JD is already on file — uploading replaces it." : "PDF or DOCX"}
                        </div>
                      </div>
                    </>
                  )}
                </div>
                {fileError && <div className="field-err">{fileError}</div>}
              </div>
            </div>
          </section>

          <section className="card form-section">
            <header><span className="sec-no">{sec(6)}</span><div><h3>Assign recruiters &amp; hiring manager</h3><p className="muted">Each person picked is notified the moment this is saved.</p></div></header>
            <div className="sec-body">
              <div className="field" style={{ marginBottom: 18 }}>
                <label>Hiring manager (optional){form.department ? ` — ${form.department}` : ""}</label>
                <select value={form.hiring_manager} onChange={(e) => set("hiring_manager", e.target.value)}>
                  <option value="">— Unassigned (assign later) —</option>
                  {hmOptions.options.map((o) => (
                    <option key={o.id} value={o.id} disabled={o.is_active === false}>
                      {o.name} (@{o.username}){o.is_active === false ? " · inactive" : ""}
                    </option>
                  ))}
                </select>
                {hmOptions.options.length > 0 && form.department && !hmOptions.matched_department && (
                  <div className="hint">No hiring managers are tagged as {form.department} yet — showing everyone.</div>
                )}
                {!hmOptions.options.length && (
                  <div className="hint">No hiring manager accounts yet — create them on the Users page.</div>
                )}
                {err("hiring_manager")}
              </div>

              <label>Recruiters{form.department ? ` — ${form.department}` : ""}</label>
              {recruiterOptions.options.length > 0 && form.department && !recruiterOptions.matched_department && (
                <div className="hint" style={{ marginBottom: 8 }}>
                  No recruiters are tagged as {form.department} yet — showing everyone.
                </div>
              )}
              {!recruiterOptions.options.length ? (
                <div className="muted">No recruiter accounts yet — create them on the Users page, or assign later.</div>
              ) : (
                <>
                  <div className="search" style={{ maxWidth: "none", marginBottom: 10 }}>
                    <span className="ico">⌕</span>
                    <input placeholder="Search recruiters by name or @username…" autoComplete="off"
                      value={recruiterQuery} onChange={(e) => setRecruiterQuery(e.target.value)} />
                  </div>
                  {form.recruiters.length > 0 && (
                    <div className="chip-row" style={{ marginBottom: 10 }}>
                      {form.recruiters.map((rId) => {
                        const match = (recruiterOptions.options || []).find((o) => String(o.id) === String(rId));
                        const label = match ? `${match.name} (@${match.username})` : `User #${rId}`;
                        return (
                          <span className="chip" key={rId}>
                            {label}
                            <button type="button" onClick={() => toggleRecruiter(rId)} aria-label={`Unassign ${label}`}>✕</button>
                          </span>
                        );
                      })}
                    </div>
                  )}
                  <div className="toolbar" style={{ margin: "0 0 8px" }}>
                    <button type="button" className="btn btn-sm" onClick={() => selectAllRecruiters(true)}>Select all</button>
                    <button type="button" className="btn btn-sm" onClick={() => selectAllRecruiters(false)}>Clear</button>
                  </div>
                  <div className="picker">
                    {filteredRecruiters.length ? filteredRecruiters.map((o) => {
                      const on = form.recruiters.includes(String(o.id));
                      const off = o.active === false || o.is_active === false;
                      return (
                        <label key={o.id || o.username} className={`picker-row${on ? " on" : ""}${off ? " off" : ""}`}>
                          <input type="checkbox" checked={on} disabled={off} onChange={() => toggleRecruiter(o.id)} />
                          <div>
                            <div className="cell-strong">{o.name}</div>
                            <div className="cell-sub">@{o.username}{off ? " · inactive" : ""}</div>
                          </div>
                        </label>
                      );
                    }) : <div className="muted" style={{ padding: "14px 4px" }}>No recruiters match “{recruiterQuery}”.</div>}
                  </div>
                  <div className="hint">{form.recruiters.length} assigned · optional, you can assign later from the list</div>
                </>
              )}
            </div>
          </section>

            </>
          )}
        </div>

        {/* ---------------- sticky side rail ---------------- */}
        <aside className="req-side">
          <div className="card card-pad">
            <div className="side-title">
              <span>Completion</span>
              <strong className={completion === 100 ? "ok" : ""}>{completion}%</strong>
            </div>
            <div className="meter" style={{ marginTop: 8 }}><span style={{ width: `${completion}%` }} /></div>
            <div className="hint" style={{ marginTop: 6 }}>{doneCount} of {checklist.length} required blocks complete</div>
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

          <div className="card card-pad preview">
            <div className="side-title"><span>Live preview</span></div>
            <h3 className="pv-role">{form.role.trim() || "Role title"}</h3>
            <div className="pv-client">{form.client.trim() || "Client"} · {form.location.trim() || "Location"}</div>
            <div className="chip-row" style={{ margin: "12px 0" }}>
              <Badge text={form.job_type} color="gray" />
              <Badge text={form.mode} color="gray" />
              {isFresher && !freelancer && <Badge text="Fresher" color="violet" />}
              {isFixedTerm(form.job_type) && form.contract_months && <Badge text={`${form.contract_months} mo`} color="blue" />}
            </div>
            {freelancer ? (
            <dl className="kv pv-kv" aria-label="Freelance preview">
              <dt>Pricing model</dt><dd>{optionLabel("PRICING_MODEL", form.eng.pricingModel) || "—"}</dd>
              <dt>Payment basis</dt><dd>{optionLabel("PAYMENT_BASIS", form.eng.paymentBasis) || "—"}</dd>
              <dt>{payBasis.label}</dt>
              <dd>{money(form.budget_min, form.currency)} – {money(form.budget_max, form.currency)} <span className="hint">{freelanceUnit || ""}</span></dd>
              {hoursAsked && <><dt>Hours / week</dt><dd>{form.eng.hours || "—"}</dd></>}
              <dt>Timeline</dt>
              <dd>{form.eng.start || "?"} → {form.eng.ongoing ? "ongoing" : (form.eng.end || "?")}</dd>
              <dt>Deliverables</dt><dd>{form.eng.deliverables.filter((d) => d.trim()).length || "—"}</dd>
              <dt>Milestones</dt><dd>{form.eng.milestones.length || "—"}</dd>
              <dt>Availability</dt>
              <dd>{form.eng.availability.map((c) => optionLabel("AVAILABILITY", c)).join(", ") || "—"}</dd>
              <dt>Openings</dt><dd>{form.no_of_positions || "—"}</dd>
              <dt>Recruiters</dt><dd>{form.recruiters.join(", ") || "Unassigned"}</dd>
              <dt>Hiring manager</dt><dd>{hiringManagerName() || "Unassigned"}</dd>
            </dl>
            ) : (
            <dl className="kv pv-kv">
              <dt>Experience</dt>
              <dd>{isFresher
                ? `0–${form.experience_max || "?"} yrs · fresher`
                : `${form.experience_min || "?"}–${form.experience_max || "?"} yrs`}</dd>
              <dt>{payBasis.label}</dt>
              <dd>{money(form.budget_min, form.currency)} – {money(form.budget_max, form.currency)} <span className="hint">{payBasis.short}</span></dd>
              <dt>Openings</dt><dd>{form.no_of_positions || "—"}</dd>
              <dt>Notice</dt><dd>{form.notice_period || "—"}</dd>
              <dt>Shift</dt><dd>{form.shift_timings || "—"}</dd>
              <dt>Recruiters</dt><dd>{form.recruiters.join(", ") || "Unassigned"}</dd>
              <dt>Hiring manager</dt><dd>{hiringManagerName() || "Unassigned"}</dd>
            </dl>
            )}
            {form.skills.length > 0 && (
              <div className="chip-row" style={{ marginTop: 12 }}>
                {form.skills.slice(0, 8).map((s) => <span className="badge gray" key={s}>{s}</span>)}
                {form.skills.length > 8 && <span className="hint">+{form.skills.length - 8} more</span>}
              </div>
            )}
          </div>
        </aside>
      </div>

      {/* Mobile / narrow: the header actions scroll away, so repeat them here. */}
      <div className="req-footbar">
        <span className="muted">{valid ? "Ready to post" : `${checklist.length - doneCount} block(s) still need attention`}</span>
        <div className="spacer" />
        {editing && form.job_status !== "ARCHIVED" && (
          <>
            {form.job_status === "HOLD" ? (
              <button
                type="button"
                className="btn btn-warning"
                disabled={saving}
                onClick={() => runWorkflow("ACTIVE")}
              >
                ▶️ Resume
              </button>
            ) : form.job_status !== "CLOSED" ? (
              <button
                type="button"
                className="btn"
                style={{ borderColor: "var(--warning)", color: "var(--warning)" }}
                disabled={saving}
                onClick={() => runWorkflow("HOLD")}
              >
                ⏸️ Hold
              </button>
            ) : null}

            {form.job_status === "CLOSED" ? (
              <button
                type="button"
                className="btn"
                disabled={saving}
                onClick={() => runWorkflow("reopen")}
              >
                🔓 Reopen
              </button>
            ) : (
              <button
                type="button"
                className="btn btn-danger"
                disabled={saving}
                onClick={() => runWorkflow("CLOSED")}
              >
                🔒 Close
              </button>
            )}
          </>
        )}
        <button type="button" className="btn" onClick={leave}>Cancel</button>
        <SubmitButton loading={saving}>{editing ? "Save changes" : "Post Requirement"}</SubmitButton>
      </div>
    </form>
  );
}
