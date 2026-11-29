import { useEffect, useMemo, useRef, useState } from "react";
import {
  Sparkles,
  UploadCloud,
  FileText,
  CheckCircle,
  CheckCircle2,
  XCircle,
  TrendingUp,
  Plus,
  Search,
  Award,
  HelpCircle,
  AlertTriangle,
  Loader2,
  RefreshCw,
  Bot,
  User,
  Users,
  Mail,
  Phone,
  Briefcase,
  Calendar,
  ExternalLink,
  Eye,
  Edit3,
  Check,
  X,
  Filter,
  SlidersHorizontal,
  ArrowUpDown,
  LayoutGrid,
  List,
  Building2,
  DollarSign,
  Layers,
  ChevronDown,
  ChevronUp,
} from "lucide-react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { fileToBase64 } from "../lib/download.js";
import { fmtMoney, parseMoney } from "../lib/format.js";
import { parseQAJson } from "../lib/qa.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { SelectInput, SearchInput } from "../components/ui/Input.jsx";
import { ErrorBox, EmptyBox } from "../components/ui/primitives.jsx";
import CandidateDetailModal from "../modals/CandidateDetailModal.jsx";
import StatusModal from "../modals/StatusModal.jsx";
import InterviewModal from "../modals/InterviewModal.jsx";

function getInitials(name) {
  if (!name) return "??";
  const parts = name.trim().split(/\s+/);
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase();
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase();
}

function formatExp(min, max) {
  const hasMin = min != null && min !== "" && min !== "?";
  const hasMax = max != null && max !== "" && max !== "?";
  const minVal = hasMin ? Number(min) : null;
  const maxVal = hasMax ? Number(max) : null;

  if (minVal === 0 && (maxVal === null || maxVal === 0)) return "Fresher / Any";
  if (minVal === 0 && maxVal != null && maxVal <= 2) return `Fresher (0–${maxVal} yrs)`;
  if (hasMin && hasMax) {
    if (minVal === maxVal) return `${minVal} yrs`;
    return `${minVal}–${maxVal} yrs`;
  }
  if (hasMin) return `${minVal}+ yrs`;
  if (hasMax) return `Up to ${maxVal} yrs`;
  return "Any Experience";
}

function ScoreRing({ pct }) {
  const col = pct >= 75 ? "var(--success)" : pct >= 50 ? "var(--warning)" : "var(--danger)";
  return (
    <div
      className="w-24 h-24 rounded-full shrink-0 grid place-items-center relative shadow-sm"
      style={{ background: `conic-gradient(${col} ${pct * 3.6}deg, var(--surface-2) 0)` }}
    >
      <div className="w-18 h-18 rounded-full bg-surface grid place-items-center">
        <strong className="text-xl font-black text-text">{pct}%</strong>
      </div>
    </div>
  );
}

function Bar({ label, v }) {
  const col = v >= 75 ? "from-emerald-500 to-teal-500" : v >= 50 ? "from-indigo-500 to-violet-500" : "from-rose-500 to-pink-500";
  return (
    <div className="mb-3">
      <div className="flex justify-between text-xs font-semibold mb-1">
        <span className="text-text-muted">{label}</span>
        <strong className="text-text">{v}%</strong>
      </div>
      <div className="h-2 rounded-full bg-surface-2 overflow-hidden border border-border/40">
        <div
          className={`h-full rounded-full bg-gradient-to-r ${col} transition-all duration-300`}
          style={{ width: `${v}%` }}
        />
      </div>
    </div>
  );
}

function QA({ topics }) {
  return (
    <div className="p-5 rounded-2xl border border-border bg-surface shadow-sm space-y-4">
      <h3 className="text-sm font-bold text-text flex items-center gap-2">
        <HelpCircle className="w-4 h-4 text-indigo-500" />
        Interview Questions &amp; Model Answers
      </h3>
      {topics.map((t, ti) => (
        <div key={ti} className="space-y-3">
          <StatusBadge text={t.topic || `Topic ${ti + 1}`} color="violet" />
          {(t.qa || t.questions || []).map((qa, i) => (
            <div
              key={i}
              className="p-3.5 rounded-xl border border-border bg-surface-2/60 space-y-1.5"
            >
              <div className="text-xs font-bold text-text">
                Q{i + 1}. {qa.q || qa.question || ""}
              </div>
              <div className="text-xs text-text-muted leading-relaxed">
                <strong className="text-emerald-600 dark:text-emerald-400">Answer:</strong>{" "}
                {qa.a || qa.answer || ""}
              </div>
            </div>
          ))}
        </div>
      ))}
    </div>
  );
}

function Questions({ sections }) {
  if (!sections || !sections.length) return <p className="text-xs text-text-muted">No questions were generated.</p>;
  return sections.map((s, i) => (
    <div key={i} className="mb-4 space-y-2">
      <h4 className="text-xs font-bold text-text">{s.heading}</h4>
      {Object.entries(s.questions || {}).map(([sub, qs]) => (
        <div key={sub} className="space-y-1">
          <div className="text-xs font-semibold text-text-muted">{sub}</div>
          <ul className="text-xs text-text-muted list-disc list-inside space-y-1 pl-2">
            {(qs || []).map((q, j) => (
              <li key={j}>{q}</li>
            ))}
          </ul>
        </div>
      ))}
    </div>
  ));
}

const BATCH_MAX = 25;

const CLOSED_JOB_STATUSES = new Set([
  "hold", "on_hold", "closed", "draft", "pending_approval", "archived",
]);

function AiScreeningLoader({ mode, count }) {
  return (
    <div className="py-16 px-6 flex flex-col items-center justify-center text-center space-y-6 animate-fadeIn bg-surface rounded-2xl border border-border shadow-xs">
      {/* Animated glowing AI orb */}
      <div className="relative">
        <div className="w-20 h-20 rounded-3xl bg-gradient-to-tr from-indigo-500/20 via-purple-500/20 to-pink-500/20 flex items-center justify-center border border-indigo-500/30 shadow-xl shadow-indigo-500/10">
          <Bot className="w-10 h-10 text-indigo-500 animate-pulse" />
        </div>
        <div className="absolute -top-1.5 -right-1.5 w-7 h-7 rounded-full bg-indigo-600 flex items-center justify-center text-white shadow-md">
          <Loader2 className="w-4 h-4 animate-spin" />
        </div>
        <div className="absolute -bottom-1 -left-1 w-6 h-6 rounded-full bg-amber-500 flex items-center justify-center text-white shadow-md">
          <Sparkles className="w-3.5 h-3.5" />
        </div>
      </div>

      {/* Main headings */}
      <div className="space-y-2 max-w-lg">
        <h3 className="text-lg font-bold text-text">
          {mode === "screen"
            ? `AI Screening ${count ? `${count} Candidate${count > 1 ? "s" : ""}` : "Candidates"}...`
            : "Analyzing Candidate Résumé..."}
        </h3>
        <p className="text-xs text-text-muted leading-relaxed">
          Gemini AI is parsing résumés, evaluating tech skills against requirement criteria, calculating domain match percentages, and generating seniority rankings.
        </p>
      </div>

      {/* Progress steps */}
      <div className="w-full max-w-md rounded-2xl border border-border bg-surface-2/50 p-4 text-left space-y-3">
        <div className="flex items-center gap-3 text-xs text-text font-medium">
          <span className="w-2.5 h-2.5 rounded-full bg-indigo-500 animate-ping shrink-0" />
          <span>Retrieving candidate document &amp; profile details from ATS</span>
        </div>
        <div className="flex items-center gap-3 text-xs text-text-muted font-medium">
          <Loader2 className="w-3.5 h-3.5 text-indigo-400 animate-spin shrink-0" />
          <span>Extracting tech stack, experience duration &amp; seniority levels</span>
        </div>
        <div className="flex items-center gap-3 text-xs text-text-muted font-medium">
          <Sparkles className="w-3.5 h-3.5 text-amber-500 shrink-0" />
          <span>Benchmarking candidate skills against target requirement</span>
        </div>
      </div>

      {/* Footer hint */}
      <div className="text-xs text-text-faint flex items-center gap-2 bg-surface-2/80 px-4 py-2 rounded-full border border-border">
        <Sparkles className="w-3.5 h-3.5 text-indigo-500 shrink-0" />
        <span>Powered by Gemini AI · Usually takes 5–15 seconds</span>
      </div>
    </div>
  );
}

function parseAiError(err) {
  const status = err?.response?.status || err?.status || null;
  const data = err?.response?.data || {};
  const rawMsg = data.message || err?.message || "An unexpected error occurred during AI processing.";
  const errType = data.error || (status ? `HTTP ${status}` : "Error");
  const path = data.path || "";
  const correlationId = err?.response?.headers?.["x-correlation-id"] || "";

  let tipTitle = "Troubleshooting Tip";
  let helpfulTip = "Verify your network connection and ensure all backend microservices are up and running.";

  const lowMsg = String(rawMsg).toLowerCase();
  if (lowMsg.includes("503") || lowMsg.includes("resume") || lowMsg.includes("document")) {
    tipTitle = "Candidate Résumé File Issue";
    helpfulTip = "The candidate résumé document could not be retrieved from Document Service storage. Ensure the candidate has an uploaded résumé file and the storage volume is properly mounted.";
  } else if (status === 502 || status === 504 || lowMsg.includes("bad gateway") || lowMsg.includes("service_unavailable") || lowMsg.includes("timeout")) {
    tipTitle = "Service Gateway Timeout";
    helpfulTip = "The upstream AI service took too long to respond. The system may be under high load or processing large PDF attachments. Try screening a smaller batch or retry.";
  } else if (lowMsg.includes("api key") || lowMsg.includes("gemini") || lowMsg.includes("unauthorized")) {
    tipTitle = "AI Engine Credentials";
    helpfulTip = "The Gemini AI engine could not authenticate. Verify that GEMINI_API_KEY is configured in your environment variables.";
  } else if (status === 404) {
    tipTitle = "Resource Not Found";
    helpfulTip = "The selected job requirement or candidate record no longer exists. Refresh the page to reload active records.";
  }

  return { status, errType, rawMsg, path, correlationId, tipTitle, helpfulTip };
}

function AiErrorCard({ err, mode, onRetry, onDismiss }) {
  const { status, errType, rawMsg, path, correlationId, tipTitle, helpfulTip } = parseAiError(err);

  return (
    <div className="p-6 rounded-2xl border border-red-500/20 bg-red-500/5 space-y-5 animate-fadeIn">
      {/* Header */}
      <div className="flex items-start justify-between gap-3 flex-wrap">
        <div className="flex items-center gap-3.5">
          <div className="w-11 h-11 rounded-2xl bg-red-500/10 border border-red-500/20 flex items-center justify-center text-red-500 shrink-0">
            <AlertTriangle className="w-6 h-6" />
          </div>
          <div>
            <h3 className="text-base font-bold text-text">
              {mode === "screen" ? "AI Screening Failed" : "Profile Analysis Failed"}
            </h3>
            <p className="text-xs text-text-muted mt-0.5">
              We encountered an issue while communicating with the AI service.
            </p>
          </div>
        </div>
        {status && (
          <span className="px-3 py-1 rounded-lg text-xs font-bold bg-red-500/15 text-red-600 dark:text-red-400 border border-red-500/20 font-mono">
            {status} {errType !== `HTTP ${status}` ? `· ${errType}` : ""}
          </span>
        )}
      </div>

      {/* Main Error Box */}
      <div className="p-4 rounded-xl border border-red-500/20 bg-surface/90 space-y-1.5 shadow-xs">
        <div className="text-xs font-bold text-text">Server Error Message</div>
        <div className="text-xs font-mono text-red-600 dark:text-red-400 break-words leading-relaxed">
          {rawMsg}
        </div>
        {path && (
          <div className="text-[11px] text-text-faint font-mono pt-1.5 border-t border-border/50">
            Endpoint: <span className="text-text-muted">{path}</span>
            {correlationId && <span> · Request ID: {correlationId}</span>}
          </div>
        )}
      </div>

      {/* Helpful Guidance / Tip */}
      <div className="p-4 rounded-xl border border-border bg-surface-2/60 space-y-1">
        <div className="text-xs font-bold text-text flex items-center gap-2">
          <Sparkles className="w-4 h-4 text-indigo-500" />
          <span>{tipTitle}</span>
        </div>
        <p className="text-xs text-text-muted leading-relaxed">
          {helpfulTip}
        </p>
      </div>

      {/* Actions */}
      <div className="flex items-center gap-2 pt-1">
        {onRetry && (
          <Button variant="primary" size="sm" icon={RefreshCw} onClick={onRetry}>
            Retry Screening
          </Button>
        )}
        {onDismiss && (
          <Button variant="outline" size="sm" onClick={onDismiss}>
            Dismiss
          </Button>
        )}
      </div>
    </div>
  );
}

export default function ProfileAnalysis() {
  const toast = useToast();
  const modalCtx = useModal();
  const openModal = modalCtx?.openModal;

  const [jobs, setJobs] = useState([]);
  const [jobId, setJobId] = useState("");
  const [mode, setMode] = useState("upload");
  const [analyzing, setAnalyzing] = useState(false);
  const [err, setErr] = useState(null);
  const ctx = useRef({ b64: null, job: null, result: null });
  const [result, setResult] = useState(null);
  const [batch, setBatch] = useState(null);
  const [lastScreenCids, setLastScreenCids] = useState([]);
  const [qState, setQState] = useState({ loading: false, node: null });
  const [saving, setSaving] = useState(false);
  const [showModifyCandidates, setShowModifyCandidates] = useState(false);

  useEffect(() => {
    api.get("/jobs?size=100")
      .then((r) => {
        const items = (r.data.items || []).filter(
          (j) => !CLOSED_JOB_STATUSES.has((j.status || "").toLowerCase())
        );
        setJobs(items);
        setJobId((cur) => cur || (items[0] ? String(items[0].id) : ""));
      })
      .catch(() => {});
  }, []);

  const selectedJob = useMemo(() => {
    return jobs.find((j) => String(j.id) === String(jobId)) || null;
  }, [jobs, jobId]);

  async function analyze(e) {
    e.preventDefault();
    setAnalyzing(true);
    setErr(null);
    setQState({ loading: false, node: null });
    const form = e.target;
    const file = form.resume.files[0];
    const id = String(jobId);
    try {
      ctx.current.b64 = await fileToBase64(file);
      ctx.current.job = jobs.find((j) => String(j.id) === id) || null;
      ctx.current.result = (await api.post("/ai/match", { resume: ctx.current.b64, job_id: id })).data;
      setResult(ctx.current.result);
    } catch (error) {
      setErr(error);
    } finally {
      setAnalyzing(false);
    }
  }

  async function screen(candidateIds) {
    setAnalyzing(true);
    setErr(null);
    setBatch(null);
    setShowModifyCandidates(false);
    setLastScreenCids(candidateIds || []);
    try {
      const d = (
        await api.post("/ai/match-batch", {
          job_id: String(jobId),
          candidate_ids: candidateIds,
        })
      ).data;
      setBatch(d);
      if (!d.results?.length) toast("Nobody could be scored — see the skipped list", "err");
    } catch (error) {
      setErr(error);
    } finally {
      setAnalyzing(false);
    }
  }

  async function genQuestions() {
    setQState({ loading: true, node: null });
    const d = ctx.current.result;
    const prompt = `Based on the candidate's résumé, generate technical interview questions WITH model answers for a ${
      d.role || "candidate"
    } position, grouped by topic.
Provide EXACTLY 5 question-answer pairs for EACH topic, mixing easy, medium and hard difficulty.
Keep each answer to ONE concise sentence (max ~30 words). Be brief.
Return ONLY valid JSON (no markdown, no code fences, no commentary) in this exact shape:
[{"topic":"Topic name","qa":[{"q":"the question","a":"one-sentence best answer"}]}]
Cover exactly 4 relevant topics. Each "qa" array must have exactly 5 items.`;
    try {
      const r = (await api.post("/ai/questions", { resume: ctx.current.b64, recruiter_prompt: prompt })).data;
      if (r.available === false) {
        setQState({
          loading: false,
          node: (
            <div className="p-4 rounded-xl border border-border bg-surface text-xs text-text-muted">
              {r.message || "AI not configured."}
            </div>
          ),
        });
      } else {
        const topics = parseQAJson(r.raw);
        setQState({
          loading: false,
          node: topics ? (
            <QA topics={topics} />
          ) : (
            <div className="p-5 rounded-2xl border border-border bg-surface shadow-sm space-y-3">
              <h3 className="text-sm font-bold text-text mb-2">Suggested Interview Questions</h3>
              <Questions sections={r.sections} />
            </div>
          ),
        });
      }
    } catch (error) {
      setQState({ loading: false, node: <ErrorBox err={error} /> });
    }
  }

  async function saveToPipeline() {
    const job = ctx.current.job,
      d = ctx.current.result;
    if (!job) {
      toast("Pick a requirement first", "err");
      return;
    }
    setSaving(true);
    const cand = d.candidate || {};
    const payload = {
      job_id: job.id,
      name: cand.name || "Candidate",
      email: cand.email && !String(cand.email).startsWith("No ") ? cand.email : "unknown@example.com",
      mobile: cand.phone && !String(cand.phone).startsWith("No ") ? cand.phone : "0000000000",
      client: job.client,
      position: job.title || job.role || job.position || "Candidate",
      skills: (d.matched_skills || []).join(", "),
      experience: String(cand.experience_years ?? ""),
      resume: ctx.current.b64,
    };
    try {
      await api.post("/candidates", payload);
      toast("Added to pipeline — review in Candidates");
    } catch (error) {
      toast(error.message, "err");
    } finally {
      setSaving(false);
    }
  }

  const handleOpenCandidate = (candidateId) => {
    if (openModal) {
      openModal((close) => <CandidateDetailModal id={candidateId} onClose={close} />);
    }
  };

  const handleUpdateStatus = (candidateResult) => {
    if (openModal) {
      openModal((close) => (
        <StatusModal
          candidate={{
            id: candidateResult.candidate_id,
            candidate_id: candidateResult.candidate_id,
            name: candidateResult.name,
            status: candidateResult.status,
            job_id: jobId,
          }}
          onClose={close}
        />
      ));
    }
  };

  const handleScheduleInterview = (candidateResult) => {
    if (openModal) {
      openModal((close) => (
        <InterviewModal
          initialCandidateId={String(candidateResult.candidate_id)}
          onClose={close}
        />
      ));
    }
  };

  return (
    <div className="space-y-6">
      {/* Page Header & Primary Navigation */}
      <div className="flex flex-col md:flex-row md:items-center justify-between gap-4 pb-2 border-b border-border/60">
        <div>
          <div className="flex items-center gap-2.5">
            <h1 className="text-2xl font-black text-text tracking-tight flex items-center gap-2.5">
              <span className="w-8 h-8 rounded-xl bg-gradient-to-tr from-indigo-500 to-purple-600 flex items-center justify-center text-white shadow-md shadow-indigo-500/20">
                <Sparkles className="w-4 h-4 text-white" />
              </span>
              AI Profile Analysis
            </h1>
            <span className="px-2.5 py-0.5 rounded-full text-xs font-bold bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border border-indigo-500/20 flex items-center gap-1.5">
              <Bot className="w-3 h-3" />
              Gemini AI Engine
            </span>
          </div>
          <p className="text-xs text-text-muted mt-1">
            Automated candidate résumé parsing, semantic skills scoring, seniority benchmarking &amp; pipeline ranking.
          </p>
        </div>

        {/* Mode Switcher Segmented Control */}
        <div className="inline-flex rounded-xl bg-surface-2 p-1.5 border border-border shrink-0 shadow-xs">
          <button
            type="button"
            className={`px-4 py-2 text-xs font-bold rounded-lg transition-all flex items-center gap-2 cursor-pointer ${
              mode === "screen"
                ? "bg-surface text-indigo-600 shadow-sm"
                : "text-text-muted hover:text-text"
            }`}
            onClick={() => {
              setMode("screen");
              setErr(null);
            }}
          >
            <Bot className="w-3.5 h-3.5" />
            <span>Screen ATS Database</span>
          </button>
          <button
            type="button"
            className={`px-4 py-2 text-xs font-bold rounded-lg transition-all flex items-center gap-2 cursor-pointer ${
              mode === "upload"
                ? "bg-surface text-indigo-600 shadow-sm"
                : "text-text-muted hover:text-text"
            }`}
            onClick={() => {
              setMode("upload");
              setErr(null);
            }}
          >
            <UploadCloud className="w-3.5 h-3.5" />
            <span>Upload Résumé</span>
          </button>
        </div>
      </div>

      {/* Target Requisition Context Card */}
      <div className="p-5 rounded-2xl border border-border bg-surface shadow-xs space-y-4">
        <div className="flex flex-col lg:flex-row lg:items-center justify-between gap-4">
          <div className="space-y-1.5 flex-1 max-w-xl">
            <label className="text-xs font-bold uppercase tracking-wider text-text-muted flex items-center gap-1.5">
              <Briefcase className="w-3.5 h-3.5 text-indigo-500" />
              <span>Target Requisition</span>
            </label>
            <SelectInput
              value={jobId}
              onChange={(e) => {
                setJobId(e.target.value);
                setBatch(null);
              }}
              options={jobs.map((j) => [j.id, `${j.title || j.role || "Requirement"} — ${j.client || "Client"}`])}
              className="text-sm font-semibold"
            />
          </div>

          {selectedJob && (
            <div className="flex items-center gap-3 flex-wrap lg:justify-end">
              <div className="px-3 py-1.5 rounded-xl bg-surface-2 border border-border text-xs flex items-center gap-2">
                <Building2 className="w-3.5 h-3.5 text-text-faint" />
                <span className="text-text-muted">Client:</span>
                <strong className="text-text">{selectedJob.client || "Client"}</strong>
              </div>
              <div className="px-3 py-1.5 rounded-xl bg-surface-2 border border-border text-xs flex items-center gap-2">
                <Briefcase className="w-3.5 h-3.5 text-text-faint" />
                <span className="text-text-muted">Experience:</span>
                <strong className="text-indigo-600 dark:text-indigo-400">
                  {formatExp(selectedJob.experience_min ?? selectedJob.minExperienceYears, selectedJob.experience_max ?? selectedJob.maxExperienceYears)}
                </strong>
              </div>
              {selectedJob.status && (
                <StatusBadge text={selectedJob.status} />
              )}
            </div>
          )}
        </div>

        {selectedJob && (selectedJob.skills || []).length > 0 && (
          <div className="pt-3 border-t border-border/60 flex items-center gap-2 flex-wrap text-xs">
            <span className="text-text-faint font-medium flex items-center gap-1">
              <Check className="w-3 h-3 text-indigo-500" /> Required Skills ({selectedJob.skills.length}):
            </span>
            {selectedJob.skills.map((s, idx) => (
              <span
                key={idx}
                className="px-2.5 py-0.5 rounded-lg bg-surface-2 border border-border text-[11.5px] font-semibold text-text"
              >
                {s}
              </span>
            ))}
          </div>
        )}
      </div>

      {/* Main Workspace Body */}
      {mode === "screen" ? (
        /* ATS Database Screening Mode */
        analyzing ? (
          <AiScreeningLoader mode={mode} count={lastScreenCids.length} />
        ) : err ? (
          <AiErrorCard
            err={err}
            mode={mode}
            onRetry={lastScreenCids.length ? () => screen(lastScreenCids) : null}
            onDismiss={() => setErr(null)}
          />
        ) : batch ? (
          /* Batch Screening Results View */
          <div className="space-y-6">
            {showModifyCandidates && (
              <div className="p-6 rounded-2xl border border-indigo-500/30 bg-surface shadow-md space-y-4 animate-fadeIn">
                <div className="flex items-center justify-between pb-3 border-b border-border/60">
                  <div className="space-y-0.5">
                    <h3 className="text-sm font-bold text-text flex items-center gap-2">
                      <SlidersHorizontal className="w-4 h-4 text-indigo-500" />
                      Adjust Candidate Selection
                    </h3>
                    <p className="text-xs text-text-muted">
                      Select or change candidate profiles to re-screen against this requirement.
                    </p>
                  </div>
                  <Button
                    variant="ghost"
                    size="sm"
                    onClick={() => setShowModifyCandidates(false)}
                  >
                    Close Selection
                  </Button>
                </div>
                <CandidatePicker jobId={jobId} analyzing={analyzing} onRun={screen} />
              </div>
            )}

            <BatchReport
              d={batch}
              jobId={jobId}
              onOpenCandidate={handleOpenCandidate}
              onUpdateStatus={handleUpdateStatus}
              onScheduleInterview={handleScheduleInterview}
              onToggleModify={() => setShowModifyCandidates(!showModifyCandidates)}
              showModify={showModifyCandidates}
            />
          </div>
        ) : (
          /* Initial Candidate Selection Workspace (When not yet screened) */
          <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
            <div className="lg:col-span-2 p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-5">
              <div className="flex items-center justify-between pb-2 border-b border-border/60">
                <div className="space-y-0.5">
                  <h2 className="text-base font-bold text-text flex items-center gap-2">
                    <Users className="w-4 h-4 text-indigo-500" />
                    Select Candidates for Screening
                  </h2>
                  <p className="text-xs text-text-muted">
                    Choose candidate profiles with uploaded résumés to run batch semantic scoring.
                  </p>
                </div>
              </div>
              <CandidatePicker jobId={jobId} analyzing={analyzing} onRun={screen} />
            </div>

            {/* Right Guide Panel */}
            <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-5">
              <div className="w-12 h-12 rounded-2xl bg-gradient-to-tr from-indigo-500/20 to-purple-500/20 text-indigo-600 dark:text-indigo-400 flex items-center justify-center border border-indigo-500/20">
                <Sparkles className="w-6 h-6 animate-pulse" />
              </div>

              <div className="space-y-1.5">
                <h3 className="text-sm font-bold text-text">How AI Screening Works</h3>
                <p className="text-xs text-text-muted leading-relaxed">
                  Select candidate profiles and run a screening to rank them.
                </p>
              </div>

              <div className="space-y-3 pt-2 text-xs">
                <div className="flex items-start gap-2.5">
                  <span className="w-5 h-5 rounded-full bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-bold flex items-center justify-center shrink-0 border border-indigo-500/20 text-[11px]">
                    1
                  </span>
                  <div>
                    <strong className="text-text font-semibold">Semantic Skill Benchmarking</strong>
                    <p className="text-text-muted mt-0.5">
                      Evaluates domain skills against requisition requirements and highlights missing competencies.
                    </p>
                  </div>
                </div>

                <div className="flex items-start gap-2.5">
                  <span className="w-5 h-5 rounded-full bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-bold flex items-center justify-center shrink-0 border border-indigo-500/20 text-[11px]">
                    2
                  </span>
                  <div>
                    <strong className="text-text font-semibold">Tenure &amp; Seniority Match</strong>
                    <p className="text-text-muted mt-0.5">
                      Analyzes candidate career duration against the targeted experience range.
                    </p>
                  </div>
                </div>

                <div className="flex items-start gap-2.5">
                  <span className="w-5 h-5 rounded-full bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-bold flex items-center justify-center shrink-0 border border-indigo-500/20 text-[11px]">
                    3
                  </span>
                  <div>
                    <strong className="text-text font-semibold">Immediate Pipeline Actions</strong>
                    <p className="text-text-muted mt-0.5">
                      One-click profile inspection, interview scheduling, and status advancement right from the ranked cards.
                    </p>
                  </div>
                </div>
              </div>
            </div>
          </div>
        )
      ) : (
        /* Upload Résumé Mode */
        <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
          {/* Upload Form */}
          <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-5">
            <div>
              <h2 className="text-base font-bold text-text flex items-center gap-2">
                <UploadCloud className="w-4 h-4 text-indigo-500" />
                Upload Candidate Résumé
              </h2>
              <p className="text-xs text-text-muted mt-0.5">
                Upload a document to evaluate fit, generate questions &amp; add to pipeline.
              </p>
            </div>

            <form onSubmit={analyze} className="space-y-4">
              <div className="p-6 rounded-2xl border-2 border-dashed border-border-strong hover:border-indigo-500/50 bg-surface-2/40 text-center space-y-3 transition-colors cursor-pointer">
                <div className="w-10 h-10 rounded-xl bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 flex items-center justify-center mx-auto">
                  <FileText className="w-5 h-5" />
                </div>
                <div className="space-y-1">
                  <div className="text-xs font-bold text-text">Choose Résumé File</div>
                  <div className="text-[11px] text-text-faint">Supports PDF and DOCX formats</div>
                </div>
                <input
                  type="file"
                  name="resume"
                  accept=".pdf,.docx"
                  required
                  className="w-full text-xs text-text border border-border-strong rounded-lg p-2 bg-surface cursor-pointer"
                />
              </div>

              <Button
                type="submit"
                variant="primary"
                className="w-full py-2.5"
                loading={analyzing}
                disabled={!jobId}
                icon={Sparkles}
              >
                Analyze Match
              </Button>
            </form>

            <div className="p-4 rounded-xl border border-border bg-surface-2/60 text-xs text-text-muted space-y-1 leading-relaxed">
              <strong className="text-text font-semibold flex items-center gap-1.5">
                <Bot className="w-3.5 h-3.5 text-indigo-500" />
                Deep Evaluation Engine
              </strong>
              <p>
                Extracts candidate skills, verified years of experience, and calculates match scoring against requirement criteria.
              </p>
            </div>
          </div>

          {/* Upload Results Container */}
          <div className="lg:col-span-2 p-6 rounded-2xl border border-border bg-surface shadow-xs min-h-[300px]">
            {analyzing ? (
              <AiScreeningLoader mode={mode} count={1} />
            ) : err ? (
              <AiErrorCard err={err} mode={mode} onDismiss={() => setErr(null)} />
            ) : !result ? (
              <EmptyBox ico="✨" msg="Run an analysis to view the match report." />
            ) : (
              <MatchReport
                d={result}
                job={ctx.current.job}
                qState={qState}
                onGenQ={genQuestions}
                onSave={saveToPipeline}
                saving={saving}
              />
            )}
          </div>
        </div>
      )}
    </div>
  );
}

function CandidatePicker({ jobId, analyzing, onRun }) {
  const [scope, setScope] = useState("job");
  const [query, setQuery] = useState("");
  const [rows, setRows] = useState(null);
  const [sel, setSel] = useState(() => new Set());
  const debounce = useRef(null);

  useEffect(() => {
    setSel(new Set());
    if (scope === "job" && !jobId) {
      setRows([]);
      return undefined;
    }
    setRows(null);
    clearTimeout(debounce.current);
    debounce.current = setTimeout(
      () => {
        if (scope === "job") {
          api
            .get(`/applications/by-job/${jobId}`)
            .then((appRes) => {
              const apps = appRes?.data || [];
              const ids = [...new Set(apps.map((a) => a.candidateId).filter((id) => id != null))];
              if (!ids.length) {
                setRows([]);
                return;
              }
              api
                .get(`/candidates/search?ids=${ids.join(",")}&size=50`)
                .then((r) => setRows(r.data?.items || []))
                .catch(() => setRows([]));
            })
            .catch(() => {
              api
                .get(`/candidates/search?size=50&page=1`)
                .then((r) => setRows(r.data?.items || []))
                .catch(() => setRows([]));
            });
        } else {
          const params = new URLSearchParams({ size: "50", page: "1" });
          if (query.trim()) params.set("q", query.trim());
          api
            .get(`/candidates/search?${params}`)
            .then((r) => setRows(r.data?.items || []))
            .catch(() => setRows([]));
        }
      },
      scope === "all" && query ? 300 : 0
    );
    return () => clearTimeout(debounce.current);
  }, [scope, query, jobId]);

  const toggle = (id) =>
    setSel((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else if (next.size < BATCH_MAX) next.add(id);
      return next;
    });

  const hasResume = (c) => Boolean(c.resumePresent ?? c.resume_present);
  const eligible = (rows || []).filter(hasResume);
  const selectAll = () =>
    setSel((prev) => {
      const next = new Set(prev);
      for (const c of eligible) {
        if (next.size >= BATCH_MAX) break;
        next.add(c.id);
      }
      return next;
    });

  const atCap = sel.size >= BATCH_MAX;

  return (
    <div className="space-y-4">
      {/* Control Bar */}
      <div className="space-y-3">
        <div className="flex items-center justify-between gap-3 flex-wrap">
          <div className="flex rounded-xl bg-surface-2 p-1 border border-border shrink-0">
            <button
              type="button"
              className={`px-3 py-1.5 text-xs font-bold rounded-lg transition-all cursor-pointer ${
                scope === "job" ? "bg-surface text-indigo-600 shadow-xs" : "text-text-muted hover:text-text"
              }`}
              onClick={() => setScope("job")}
            >
              On Requirement
            </button>
            <button
              type="button"
              className={`px-3 py-1.5 text-xs font-bold rounded-lg transition-all cursor-pointer ${
                scope === "all" ? "bg-surface text-indigo-600 shadow-xs" : "text-text-muted hover:text-text"
              }`}
              onClick={() => setScope("all")}
            >
              Search Everyone
            </button>
          </div>

          <div className="flex items-center gap-2">
            <Button variant="outline" size="sm" onClick={selectAll} disabled={!eligible.length || atCap}>
              Select All
            </Button>
            <Button variant="ghost" size="sm" onClick={() => setSel(new Set())} disabled={!sel.size}>
              Clear
            </Button>
            <span className={`px-2.5 py-1 rounded-lg text-xs font-bold border ${
              atCap ? "bg-amber-500/10 text-amber-600 border-amber-500/20" : "bg-surface-2 text-text-muted border-border"
            }`}>
              {sel.size}/{BATCH_MAX}
            </span>
          </div>
        </div>

        {scope === "all" && (
          <div className="w-full">
            <SearchInput
              placeholder="Search name, email, skills..."
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              className="max-w-none text-xs"
            />
          </div>
        )}
      </div>

      {/* Candidates List Container */}
      <div className="max-h-[380px] overflow-y-auto border border-border rounded-xl divide-y divide-border bg-surface">
        {rows === null ? (
          <div className="p-8 text-center text-xs text-text-faint flex items-center justify-center gap-2">
            <Loader2 className="w-4 h-4 animate-spin text-indigo-500" />
            <span>Loading candidates...</span>
          </div>
        ) : !rows.length ? (
          <div className="p-8 text-center text-xs text-text-faint">
            {scope === "job" ? "No candidates on this requirement." : "No matching candidates found."}
          </div>
        ) : (
          rows.map((c) => {
            const on = sel.has(c.id);
            const off = !hasResume(c);
            return (
              <label
                key={c.id}
                className={`flex items-center gap-3.5 p-3.5 hover:bg-surface-2 transition-colors cursor-pointer text-xs ${
                  on ? "bg-indigo-500/5" : ""
                } ${off ? "opacity-50 cursor-not-allowed" : ""}`}
              >
                <input
                  type="checkbox"
                  checked={on}
                  disabled={off || (!on && atCap)}
                  onChange={() => toggle(c.id)}
                  className="rounded border-border-strong text-indigo-600 focus:ring-indigo-500/20 w-4 h-4"
                />

                {/* Avatar */}
                <div className="w-8 h-8 rounded-lg bg-surface-2 text-text-muted font-bold text-xs flex items-center justify-center shrink-0 border border-border">
                  {getInitials(c.name)}
                </div>

                <div className="min-w-0 flex-1">
                  <div className="flex items-center gap-2">
                    <span className="font-bold text-text truncate">{c.name}</span>
                    {c.status && <StatusBadge text={c.status} className="text-[10.5px] py-0" />}
                  </div>
                  <div className="text-[11.5px] text-text-muted truncate mt-0.5">
                    {c.position || c.profile || c.currentCompany || "Candidate"}
                    {c.experienceYears != null ? ` · ${c.experienceYears} yrs` : ""}
                    {off && <span className="text-amber-500 font-semibold"> · no résumé</span>}
                  </div>
                </div>
              </label>
            );
          })
        )}
      </div>

      {/* Screen Action Button */}
      <Button
        variant="primary"
        className="w-full py-2.5 text-sm font-bold shadow-md shadow-indigo-500/20"
        loading={analyzing}
        disabled={!sel.size || !jobId}
        icon={Sparkles}
        onClick={() => onRun([...sel])}
      >
        Screen {sel.size || ""} Candidate(s)
      </Button>
    </div>
  );
}

function BatchReport({ d, jobId, onOpenCandidate, onUpdateStatus, onScheduleInterview, onToggleModify, showModify }) {
  const { job, results = [], skipped = [] } = d;
  const top = results[0]?.overall_match_percentage ?? 0;
  const topCandidate = results[0] || null;

  const [filterTab, setFilterTab] = useState("all");
  const [query, setQuery] = useState("");
  const [sortBy, setSortBy] = useState("rank");
  const [viewMode, setViewMode] = useState("cards"); // "cards" | "table"

  const strongResults = useMemo(() => results.filter((r) => r.overall_match_percentage >= 75), [results]);
  const moderateResults = useMemo(() => results.filter((r) => r.overall_match_percentage >= 50 && r.overall_match_percentage < 75), [results]);
  const weakResults = useMemo(() => results.filter((r) => r.overall_match_percentage < 50), [results]);

  const filtered = useMemo(() => {
    let list = results;
    if (filterTab === "strong") list = strongResults;
    else if (filterTab === "moderate") list = moderateResults;
    else if (filterTab === "weak") list = weakResults;

    if (query.trim()) {
      const q = query.trim().toLowerCase();
      list = list.filter((r) => {
        const name = (r.name || "").toLowerCase();
        const email = (r.email || r.candidate?.email || "").toLowerCase();
        const recruiter = (r.recruiter || "").toLowerCase();
        const matched = (r.matched_skills || []).some((s) => s.toLowerCase().includes(q));
        const missing = (r.missing_skills || []).some((s) => s.toLowerCase().includes(q));
        return name.includes(q) || email.includes(q) || recruiter.includes(q) || matched || missing;
      });
    }

    const sorted = [...list];
    if (sortBy === "rank" || sortBy === "score-desc") {
      sorted.sort((a, b) => (b.overall_match_percentage || 0) - (a.overall_match_percentage || 0));
    } else if (sortBy === "score-asc") {
      sorted.sort((a, b) => (a.overall_match_percentage || 0) - (b.overall_match_percentage || 0));
    } else if (sortBy === "skill-desc") {
      sorted.sort((a, b) => (b.skill_match_percentage || 0) - (a.skill_match_percentage || 0));
    } else if (sortBy === "exp-desc") {
      sorted.sort((a, b) => (b.experience_match_percentage || 0) - (a.experience_match_percentage || 0));
    } else if (sortBy === "name-asc") {
      sorted.sort((a, b) => (a.name || "").localeCompare(b.name || ""));
    }
    return sorted;
  }, [results, strongResults, moderateResults, weakResults, filterTab, query, sortBy]);

  return (
    <div className="space-y-6">
      {/* Target Requirement & AI Header Bar */}
      <div className="p-5 rounded-2xl border border-border bg-surface shadow-xs flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div className="space-y-1">
          <h3 className="text-base font-bold text-text">
            {results.length} Ranked Candidates for {job.role || job.title || "Requirement"}
          </h3>
          <div className="text-xs text-text-muted flex items-center gap-2 flex-wrap">
            <span>{job.client}</span>
            <span>·</span>
            <span>{(job.skills || []).length} required skill(s)</span>
            <span>·</span>
            <span className="font-semibold text-text">
              {formatExp(job.experience_min ?? job.minExperienceYears, job.experience_max ?? job.maxExperienceYears)}
            </span>
            <span>·</span>
            <span className="inline-flex items-center gap-1 font-medium text-indigo-600 dark:text-indigo-400">
              {d.ai_used ? "🤖 Gemini AI" : "keyword match"}
            </span>
          </div>
        </div>

        {onToggleModify && (
          <Button
            variant="outline"
            size="sm"
            icon={SlidersHorizontal}
            onClick={onToggleModify}
          >
            {showModify ? "Hide Candidate Picker" : "Modify Screening Selection"}
          </Button>
        )}
      </div>

      {/* 5 Executive Summary Cards */}
      <div className="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-5 gap-3.5">
        {/* Card 1: Evaluated */}
        <div className="p-4 rounded-2xl border border-border bg-surface shadow-xs space-y-1.5">
          <div className="flex items-center justify-between text-xs font-semibold text-text-muted">
            <span>Evaluated</span>
            <User className="w-4 h-4 text-indigo-500" />
          </div>
          <div className="text-2xl font-black text-text">{results.length + skipped.length}</div>
          <div className="text-[11px] text-text-faint">
            {results.length} Scored · {skipped.length} Skipped
          </div>
        </div>

        {/* Card 2: Strong Fit */}
        <button
          type="button"
          onClick={() => setFilterTab(filterTab === "strong" ? "all" : "strong")}
          className={`p-4 rounded-2xl border text-left transition-all space-y-1.5 cursor-pointer shadow-xs ${
            filterTab === "strong"
              ? "border-emerald-500 bg-emerald-500/10 ring-1 ring-emerald-500/30"
              : "border-border bg-surface hover:bg-surface-2"
          }`}
        >
          <div className="flex items-center justify-between text-xs font-semibold text-emerald-600 dark:text-emerald-400">
            <span>Strong Fit</span>
            <CheckCircle2 className="w-4 h-4 text-emerald-500" />
          </div>
          <div className="text-2xl font-black text-text">{strongResults.length}</div>
          <div className="text-[11px] text-text-faint">
            {results.length ? Math.round((strongResults.length / results.length) * 100) : 0}% of scored
          </div>
        </button>

        {/* Card 3: Moderate Fit */}
        <button
          type="button"
          onClick={() => setFilterTab(filterTab === "moderate" ? "all" : "moderate")}
          className={`p-4 rounded-2xl border text-left transition-all space-y-1.5 cursor-pointer shadow-xs ${
            filterTab === "moderate"
              ? "border-amber-500 bg-amber-500/10 ring-1 ring-amber-500/30"
              : "border-border bg-surface hover:bg-surface-2"
          }`}
        >
          <div className="flex items-center justify-between text-xs font-semibold text-amber-600 dark:text-amber-400">
            <span>Moderate Fit</span>
            <TrendingUp className="w-4 h-4 text-amber-500" />
          </div>
          <div className="text-2xl font-black text-text">{moderateResults.length}</div>
          <div className="text-[11px] text-text-faint">
            {results.length ? Math.round((moderateResults.length / results.length) * 100) : 0}% of scored
          </div>
        </button>

        {/* Card 4: Weak Fit */}
        <button
          type="button"
          onClick={() => setFilterTab(filterTab === "weak" ? "all" : "weak")}
          className={`p-4 rounded-2xl border text-left transition-all space-y-1.5 cursor-pointer shadow-xs ${
            filterTab === "weak"
              ? "border-rose-500 bg-rose-500/10 ring-1 ring-rose-500/30"
              : "border-border bg-surface hover:bg-surface-2"
          }`}
        >
          <div className="flex items-center justify-between text-xs font-semibold text-rose-600 dark:text-rose-400">
            <span>Weak Fit</span>
            <AlertTriangle className="w-4 h-4 text-rose-500" />
          </div>
          <div className="text-2xl font-black text-text">{weakResults.length}</div>
          <div className="text-[11px] text-text-faint">
            {results.length ? Math.round((weakResults.length / results.length) * 100) : 0}% of scored
          </div>
        </button>

        {/* Card 5: Top Match */}
        <div className="p-4 rounded-2xl border border-border bg-surface shadow-xs space-y-1.5">
          <div className="flex items-center justify-between text-xs font-semibold text-indigo-600 dark:text-indigo-400">
            <span>Top Match</span>
            <Award className="w-4 h-4 text-indigo-500" />
          </div>
          <div className="text-2xl font-black text-text">{top > 0 ? `${top}% Score` : "—"}</div>
          <div className="text-[11px] text-text-faint truncate" title={topCandidate?.name || "—"}>
            {topCandidate?.name || "—"}
          </div>
        </div>
      </div>

      {/* Filter Tabs, Search, Sort & View Mode Switcher */}
      <div className="flex flex-col lg:flex-row items-stretch lg:items-center justify-between gap-3 pt-1">
        {/* Filter Pills */}
        <div className="flex items-center gap-1.5 overflow-x-auto pb-1 lg:pb-0">
          <button
            type="button"
            onClick={() => setFilterTab("all")}
            className={`px-3 py-1.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
              filterTab === "all"
                ? "bg-indigo-600 text-white shadow-xs"
                : "bg-surface text-text-muted hover:text-text border border-border"
            }`}
          >
            All ({results.length})
          </button>
          <button
            type="button"
            onClick={() => setFilterTab("strong")}
            className={`px-3 py-1.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
              filterTab === "strong"
                ? "bg-emerald-600 text-white shadow-xs"
                : "bg-surface text-text-muted hover:text-text border border-border"
            }`}
          >
            Strong Fit ({strongResults.length})
          </button>
          <button
            type="button"
            onClick={() => setFilterTab("moderate")}
            className={`px-3 py-1.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
              filterTab === "moderate"
                ? "bg-amber-600 text-white shadow-xs"
                : "bg-surface text-text-muted hover:text-text border border-border"
            }`}
          >
            Moderate ({moderateResults.length})
          </button>
          <button
            type="button"
            onClick={() => setFilterTab("weak")}
            className={`px-3 py-1.5 text-xs font-bold rounded-xl transition-all cursor-pointer ${
              filterTab === "weak"
                ? "bg-rose-600 text-white shadow-xs"
                : "bg-surface text-text-muted hover:text-text border border-border"
            }`}
          >
            Weak ({weakResults.length})
          </button>
        </div>

        {/* Search, Sort & View Switcher */}
        <div className="flex items-center gap-2.5 flex-wrap">
          <div className="relative flex-1 sm:w-64">
            <Search className="w-3.5 h-3.5 text-text-faint absolute left-3 top-1/2 -translate-y-1/2 pointer-events-none" />
            <input
              type="text"
              placeholder="Search candidate, skill, email..."
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              className="w-full text-xs pl-8.5 pr-8 py-2 rounded-xl border border-border bg-surface text-text placeholder:text-text-faint focus:outline-none focus:ring-1 focus:ring-indigo-500 shadow-xs"
            />
            {query && (
              <button
                type="button"
                onClick={() => setQuery("")}
                className="absolute right-2.5 top-1/2 -translate-y-1/2 text-text-faint hover:text-text text-xs p-0.5"
                title="Clear search"
              >
                ✕
              </button>
            )}
          </div>

          <select
            value={sortBy}
            onChange={(e) => setSortBy(e.target.value)}
            className="text-xs px-3 py-2 rounded-xl border border-border bg-surface text-text focus:outline-none focus:ring-1 focus:ring-indigo-500 cursor-pointer shadow-xs"
          >
            <option value="rank">Highest Score</option>
            <option value="score-asc">Lowest Score</option>
            <option value="skill-desc">Skill Match %</option>
            <option value="exp-desc">Experience Match %</option>
            <option value="name-asc">Name (A–Z)</option>
          </select>

          {/* View Toggle */}
          <div className="flex rounded-xl bg-surface-2 p-1 border border-border">
            <button
              type="button"
              onClick={() => setViewMode("cards")}
              className={`p-1.5 rounded-lg transition-all cursor-pointer ${
                viewMode === "cards" ? "bg-surface text-indigo-600 shadow-xs" : "text-text-muted"
              }`}
              title="Cards View"
            >
              <LayoutGrid className="w-3.5 h-3.5" />
            </button>
            <button
              type="button"
              onClick={() => setViewMode("table")}
              className={`p-1.5 rounded-lg transition-all cursor-pointer ${
                viewMode === "table" ? "bg-surface text-indigo-600 shadow-xs" : "text-text-muted"
              }`}
              title="Table View"
            >
              <List className="w-3.5 h-3.5" />
            </button>
          </div>
        </div>
      </div>

      {/* Search Feedback Banner */}
      {query.trim() && (
        <div className="flex items-center justify-between px-4 py-2.5 rounded-xl bg-indigo-500/5 border border-indigo-500/20 text-xs animate-fadeIn">
          <div className="flex items-center gap-2 text-text">
            <Search className="w-3.5 h-3.5 text-indigo-500 shrink-0" />
            <span>Found <strong>{filtered.length}</strong> candidate{filtered.length === 1 ? "" : "s"} matching "<strong>{query}</strong>"</span>
          </div>
          <button
            type="button"
            onClick={() => setQuery("")}
            className="text-[11.5px] font-bold text-indigo-600 hover:text-indigo-500 cursor-pointer"
          >
            Clear Search
          </button>
        </div>
      )}

      {/* Main Results Presentation */}
      {!filtered.length ? (
        <div className="p-12 text-center rounded-2xl border border-border bg-surface shadow-xs space-y-3">
          <p className="text-sm font-semibold text-text-muted">No candidates match the active filter or search.</p>
          <Button
            variant="outline"
            size="sm"
            onClick={() => {
              setFilterTab("all");
              setQuery("");
            }}
          >
            Reset Filters
          </Button>
        </div>
      ) : viewMode === "table" ? (
        /* Table View */
        <div className="rounded-2xl border border-border overflow-hidden bg-surface shadow-xs">
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead className="bg-surface-2/70 border-b border-border text-text-muted font-bold text-[11px] uppercase tracking-wider">
                <tr>
                  <th className="py-3 px-4 w-12">#</th>
                  <th className="py-3 px-4">Candidate</th>
                  <th className="py-3 px-4 text-center">Match Score</th>
                  <th className="py-3 px-4 text-center">Skills</th>
                  <th className="py-3 px-4 text-center">Experience</th>
                  <th className="py-3 px-4">Skill Matrix</th>
                  <th className="py-3 px-4">Status</th>
                  <th className="py-3 px-4 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border">
                {filtered.map((r) => {
                  const originalRank = results.findIndex((item) => item.candidate_id === r.candidate_id) + 1;
                  const isTopChoice = originalRank === 1 && results.length > 1 && top > 0;
                  const pct = r.overall_match_percentage;
                  const verdict = pct >= 75 ? ["Strong Fit", "green"] : pct >= 50 ? ["Moderate", "amber"] : ["Weak", "red"];

                  return (
                    <tr
                      key={r.candidate_id}
                      className={`hover:bg-surface-2/50 transition-colors ${
                        isTopChoice ? "bg-indigo-500/[0.02]" : ""
                      }`}
                    >
                      <td className="py-3.5 px-4 font-bold text-text-faint">
                        {isTopChoice ? (
                          <Award className="w-4 h-4 text-amber-500" title="Top Choice" />
                        ) : (
                          `#${originalRank}`
                        )}
                      </td>
                      <td className="py-3.5 px-4">
                        <div className="flex items-center gap-3">
                          <div className="w-8 h-8 rounded-lg bg-gradient-to-tr from-indigo-500/20 to-purple-500/20 text-indigo-600 dark:text-indigo-400 font-bold text-xs flex items-center justify-center shrink-0 border border-indigo-500/20">
                            {getInitials(r.name)}
                          </div>
                          <div>
                            <button
                              type="button"
                              onClick={() => onOpenCandidate && onOpenCandidate(r.candidate_id)}
                              className="font-bold text-text hover:text-indigo-500 transition-colors flex items-center gap-1 group text-left cursor-pointer"
                            >
                              <span>{r.name}</span>
                              <ExternalLink className="w-2.5 h-2.5 opacity-50 group-hover:opacity-100" />
                            </button>
                            <div className="text-[11px] text-text-faint truncate max-w-[200px]">
                              {r.email || r.candidate?.email || "No email"}
                            </div>
                          </div>
                        </div>
                      </td>
                      <td className="py-3.5 px-4 text-center">
                        <div className="font-black text-sm text-text">{pct}%</div>
                        <StatusBadge text={verdict[0]} color={verdict[1]} className="text-[10px] py-0 mt-0.5" />
                      </td>
                      <td className="py-3.5 px-4 text-center">
                        <span className="font-bold text-emerald-600 dark:text-emerald-400">{r.skill_match_percentage}%</span>
                      </td>
                      <td className="py-3.5 px-4 text-center">
                        <span className="font-bold text-indigo-600 dark:text-indigo-400">{r.experience_match_percentage}%</span>
                      </td>
                      <td className="py-3.5 px-4">
                        <div className="flex items-center gap-1.5 flex-wrap">
                          <span className="px-2 py-0.5 rounded-md bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border border-emerald-500/20 font-bold text-[10.5px]">
                            ✓ {(r.matched_skills || []).length}
                          </span>
                          {(r.missing_skills || []).length > 0 && (
                            <span className="px-2 py-0.5 rounded-md bg-rose-500/10 text-rose-600 dark:text-rose-400 border border-rose-500/20 font-bold text-[10.5px]">
                              ✕ {(r.missing_skills || []).length}
                            </span>
                          )}
                        </div>
                      </td>
                      <td className="py-3.5 px-4">
                        {r.status ? <StatusBadge text={r.status} color="gray" /> : <span className="text-text-faint">—</span>}
                      </td>
                      <td className="py-3.5 px-4 text-right">
                        <div className="flex items-center justify-end gap-1.5">
                          <Button
                            variant="ghost"
                            size="sm"
                            className="h-7 px-2 text-xs"
                            icon={Eye}
                            onClick={() => onOpenCandidate && onOpenCandidate(r.candidate_id)}
                            title="View Profile"
                          />
                          <Button
                            variant="ghost"
                            size="sm"
                            className="h-7 px-2 text-xs"
                            icon={Edit3}
                            onClick={() => onUpdateStatus && onUpdateStatus(r)}
                            title="Update Status"
                          />
                          <Button
                            variant="outline"
                            size="sm"
                            className="h-7 px-2.5 text-xs font-semibold text-indigo-600 border-indigo-500/30"
                            icon={Calendar}
                            onClick={() => onScheduleInterview && onScheduleInterview(r)}
                          >
                            Schedule
                          </Button>
                        </div>
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        </div>
      ) : (
        /* Cards View */
        <div className="space-y-4">
          {filtered.map((r) => {
            const originalRank = results.findIndex((item) => item.candidate_id === r.candidate_id) + 1;
            const isTopChoice = originalRank === 1 && results.length > 1 && top > 0;
            const pct = r.overall_match_percentage;
            const verdict = pct >= 75 ? ["Strong Fit", "green"] : pct >= 50 ? ["Moderate", "amber"] : ["Weak", "red"];
            const expText = r.candidate?.experience_years != null
              ? `${r.candidate.experience_years} yrs exp`
              : r.stored_experience || "Exp not specified";

            return (
              <div
                key={r.candidate_id}
                className={`p-5 rounded-2xl border transition-all duration-200 space-y-4.5 shadow-xs ${
                  isTopChoice
                    ? "border-indigo-500/40 bg-gradient-to-r from-indigo-500/[0.04] via-purple-500/[0.02] to-transparent ring-1 ring-indigo-500/20"
                    : "border-border bg-surface hover:border-border-strong hover:shadow-sm"
                }`}
              >
                {/* Header Row */}
                <div className="flex items-start justify-between gap-3 flex-wrap">
                  {/* Left: Rank, Avatar, Details */}
                  <div className="flex items-start gap-3.5 min-w-0 flex-1">
                    {/* Rank badge */}
                    <div className="shrink-0 pt-0.5">
                      {isTopChoice ? (
                        <div className="flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-black bg-amber-500/15 text-amber-600 dark:text-amber-400 border border-amber-500/30 shadow-xs">
                          <Award className="w-3.5 h-3.5 text-amber-500" />
                          <span>#1 Top Choice</span>
                        </div>
                      ) : (
                        <span className="inline-block px-2.5 py-1 rounded-lg text-xs font-bold bg-surface-2 text-text-muted border border-border">
                          #{originalRank}
                        </span>
                      )}
                    </div>

                    {/* Initials Avatar */}
                    <div className="w-11 h-11 rounded-2xl bg-gradient-to-tr from-indigo-500/20 to-purple-500/20 text-indigo-600 dark:text-indigo-400 font-bold text-sm flex items-center justify-center shrink-0 border border-indigo-500/20 shadow-xs">
                      {getInitials(r.name)}
                    </div>

                    {/* Candidate metadata */}
                    <div className="min-w-0 space-y-1">
                      <div className="flex items-center gap-2.5 flex-wrap">
                        <button
                          type="button"
                          onClick={() => onOpenCandidate && onOpenCandidate(r.candidate_id)}
                          className="text-base font-bold text-text hover:text-indigo-500 transition-colors flex items-center gap-1.5 group text-left cursor-pointer"
                          title="View full candidate profile"
                        >
                          <span className="truncate">{r.name}</span>
                          <ExternalLink className="w-3.5 h-3.5 text-text-faint group-hover:text-indigo-500 transition-colors shrink-0" />
                        </button>
                        <StatusBadge text={verdict[0]} color={verdict[1]} />
                        {r.status && <StatusBadge text={r.status} color="gray" />}
                      </div>

                      <div className="flex items-center gap-3.5 text-xs text-text-muted flex-wrap">
                        <span className="flex items-center gap-1">
                          <Briefcase className="w-3.5 h-3.5 text-text-faint shrink-0" />
                          <span>{expText}</span>
                        </span>
                        {(r.email || r.candidate?.email) && (
                          <span className="flex items-center gap-1 truncate max-w-[220px]" title={r.email || r.candidate?.email}>
                            <Mail className="w-3.5 h-3.5 text-text-faint shrink-0" />
                            <span className="truncate">{r.email || r.candidate?.email}</span>
                          </span>
                        )}
                        {r.recruiter && (
                          <span className="flex items-center gap-1 text-text-faint">
                            <User className="w-3.5 h-3.5 shrink-0" />
                            <span>Sourced by {r.recruiter}</span>
                          </span>
                        )}
                      </div>
                    </div>
                  </div>

                  {/* Right: Score */}
                  <div className="flex items-baseline gap-2 shrink-0 self-start sm:self-center">
                    <div className="text-right">
                      <div className="text-3xl font-black text-text tracking-tight">{pct}%</div>
                      <div className="text-[10px] font-bold text-text-faint uppercase tracking-wider">Overall Match</div>
                    </div>
                  </div>
                </div>

                {/* Dual Progress Bars */}
                <div className="grid grid-cols-1 sm:grid-cols-2 gap-3.5 p-3.5 rounded-xl bg-surface-2/60 border border-border/60">
                  <div>
                    <div className="flex justify-between text-xs font-semibold mb-1.5">
                      <span className="text-text-muted">Skills Match</span>
                      <strong className="text-text">{r.skill_match_percentage}%</strong>
                    </div>
                    <div className="h-2 rounded-full bg-surface overflow-hidden border border-border/40">
                      <div
                        className="h-full rounded-full bg-emerald-500 transition-all duration-300"
                        style={{ width: `${r.skill_match_percentage}%` }}
                      />
                    </div>
                  </div>

                  <div>
                    <div className="flex justify-between text-xs font-semibold mb-1.5">
                      <span className="text-text-muted">Experience Match</span>
                      <strong className="text-text">{r.experience_match_percentage}%</strong>
                    </div>
                    <div className="h-2 rounded-full bg-surface overflow-hidden border border-border/40">
                      <div
                        className="h-full rounded-full bg-indigo-500 transition-all duration-300"
                        style={{ width: `${r.experience_match_percentage}%` }}
                      />
                    </div>
                  </div>
                </div>

                {/* Skills Breakdown */}
                <div className="space-y-2">
                  {/* Matched skills */}
                  <div className="flex items-center gap-1.5 flex-wrap">
                    <span className="text-[11px] font-bold text-emerald-600 dark:text-emerald-400 shrink-0 flex items-center gap-1">
                      <Check className="w-3 h-3" /> Matched ({(r.matched_skills || []).length}):
                    </span>
                    {(r.matched_skills || []).length > 0 ? (
                      (r.matched_skills || []).map((s) => (
                        <span
                          key={s}
                          className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-lg text-[11px] font-semibold bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border border-emerald-500/20"
                        >
                          <Check className="w-2.5 h-2.5" />
                          {s}
                        </span>
                      ))
                    ) : (
                      <span className="text-[11px] text-text-faint italic">No required skills matched</span>
                    )}
                  </div>

                  {/* Missing skills */}
                  {(r.missing_skills || []).length > 0 && (
                    <div className="flex items-center gap-1.5 flex-wrap">
                      <span className="text-[11px] font-bold text-rose-500 shrink-0 flex items-center gap-1">
                        <X className="w-3 h-3" /> Missing ({(r.missing_skills || []).length}):
                      </span>
                      {(r.missing_skills || []).map((s) => (
                        <span
                          key={s}
                          className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-lg text-[11px] font-semibold bg-rose-500/10 text-rose-600 dark:text-rose-400 border border-rose-500/20"
                        >
                          <X className="w-2.5 h-2.5" />
                          {s}
                        </span>
                      ))}
                    </div>
                  )}
                </div>

                {/* Action Buttons Row */}
                <div className="flex items-center justify-between gap-2.5 pt-3 border-t border-border/60 flex-wrap">
                  <div className="text-[11.5px] text-text-faint flex items-center gap-2">
                    <span>Rank <strong className="text-text">#{originalRank}</strong></span>
                    <span>·</span>
                    <StatusBadge text={verdict[0]} color={verdict[1]} className="text-[10.5px] py-0" />
                  </div>
                  <div className="flex items-center gap-2">
                    <Button
                      variant="outline"
                      size="sm"
                      icon={Eye}
                      onClick={() => onOpenCandidate && onOpenCandidate(r.candidate_id)}
                    >
                      View Profile
                    </Button>
                    <Button
                      variant="outline"
                      size="sm"
                      icon={Edit3}
                      onClick={() => onUpdateStatus && onUpdateStatus(r)}
                    >
                      Update Status
                    </Button>
                    <Button
                      variant="primary"
                      size="sm"
                      icon={Calendar}
                      onClick={() => onScheduleInterview && onScheduleInterview(r)}
                    >
                      Schedule Interview
                    </Button>
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}

      {/* Skipped candidates card */}
      {skipped.length > 0 && (
        <div className="p-5 rounded-2xl border border-border bg-surface shadow-xs space-y-3">
          <div className="text-xs font-bold text-text flex items-center justify-between">
            <span>Not Scored ({skipped.length})</span>
            <span className="text-[11px] text-text-faint">Profiles missing readable résumé documents</span>
          </div>
          <div className="divide-y divide-border/60">
            {skipped.map((s) => (
              <div key={s.candidate_id} className="py-2.5 flex items-center justify-between text-xs text-text-muted">
                <div className="flex items-center gap-2.5">
                  <span className="w-1.5 h-1.5 rounded-full bg-amber-500 shrink-0" />
                  <span className="font-semibold text-text">{s.name}</span>
                </div>
                <span className="text-text-faint text-[11.5px] italic">{s.reason}</span>
              </div>
            ))}
          </div>
        </div>
      )}
    </div>
  );
}

function MatchReport({ d, job, qState, onGenQ, onSave, saving }) {
  const overall = d.overall_match_percentage;
  const verdict = overall >= 75 ? ["Strong Match", "green"] : overall >= 50 ? ["Moderate Match", "amber"] : ["Weak Match", "red"];
  const matchedSkills = d.matched_skills || [];
  const implied = d.implied_skills || [];
  const matchedLower = matchedSkills.map((s) => s.toLowerCase());
  const impliedLower = implied.map((s) => s.toLowerCase());
  const missing =
    d.missing_skills ||
    (d.required_skills || []).filter(
      (s) => !matchedLower.includes(s.toLowerCase()) && !impliedLower.includes(s.toLowerCase())
    );
  const reqExp = job ? formatExp(job.experience_min ?? job.minExperienceYears, job.experience_max ?? job.maxExperienceYears) : "—";
  const bmin = parseMoney(job && (job.minSalary ?? job.budget_min)),
    bmax = parseMoney(job && (job.maxSalary ?? job.budget_max));
  const cur = bmin.cur || bmax.cur || "INR";
  const hasBudget = bmax.num > 0 && bmax.num >= bmin.num;
  const fit = Math.round(d.skill_match_percentage * 0.6 + d.experience_match_percentage * 0.4);
  const recommended = Math.round(bmin.num + (bmax.num - bmin.num) * (fit / 100));

  return (
    <div className="space-y-6">
      {/* Header Profile Summary */}
      <div className="flex items-center gap-5 flex-wrap pb-5 border-b border-border/60">
        <ScoreRing pct={overall} />
        <div className="flex-1 min-w-[200px] space-y-2">
          <div className="flex items-center gap-2.5 flex-wrap">
            <span className="text-lg font-bold text-text">{d.candidate?.name || "Candidate"}</span>
            <StatusBadge text={verdict[0]} color={verdict[1]} />
          </div>
          <div className="flex items-center gap-4 text-xs text-text-muted flex-wrap">
            {d.candidate?.email && !String(d.candidate.email).startsWith("No ") && (
              <span className="flex items-center gap-1.5">
                <Mail className="w-3.5 h-3.5 text-text-faint" />
                <span>{d.candidate.email}</span>
              </span>
            )}
            {d.candidate?.phone && !String(d.candidate.phone).startsWith("No ") && (
              <span className="flex items-center gap-1.5">
                <Phone className="w-3.5 h-3.5 text-text-faint" />
                <span>{d.candidate.phone}</span>
              </span>
            )}
            <span className="flex items-center gap-1.5">
              <Briefcase className="w-3.5 h-3.5 text-text-faint" />
              <span>{d.candidate?.experience_years ?? 0} yrs experience</span>
            </span>
          </div>
          <div className="text-xs text-text-faint">
            Targeting <strong>{d.role || job?.title || job?.role || "Requirement"}</strong> at {d.client || job?.client || "Client"}
          </div>
        </div>
      </div>

      {/* Dual Progress Bars */}
      <div className="space-y-3">
        <Bar label="Skill Match" v={d.skill_match_percentage} />
        <Bar label="Experience Match" v={d.experience_match_percentage} />
        <div className="text-xs text-text-faint flex items-center justify-between">
          <span>Required Exp: <strong>{reqExp}</strong></span>
          <span>Candidate Exp: <strong>{d.candidate?.experience_years ?? 0} yrs</strong></span>
        </div>
      </div>

      {/* AI Candidate Recommendation Banner */}
      <div className="p-5 rounded-2xl border border-indigo-500/20 bg-indigo-500/5 space-y-2">
        <h4 className="text-xs font-bold text-text flex items-center gap-2">
          <Sparkles className="w-4 h-4 text-amber-500 animate-pulse" />
          <span>AI Candidate Screening Recommendation</span>
        </h4>
        <p className="text-xs text-text-muted leading-relaxed">
          The candidate is evaluated as a <strong className="text-text font-black">{verdict[0]}</strong> for the <strong className="text-text">{d.role || job?.title || job?.role || "selected"}</strong> position.
          They possess <strong className="text-emerald-600 dark:text-emerald-400">{matchedSkills.length} matched skills</strong> ({matchedSkills.slice(0, 5).join(", ")}{matchedSkills.length > 5 ? "..." : ""})
          out of {d.required_skills?.length || 0} required criteria.
          {missing.length > 0 ? (
            <span> We identified <strong className="text-red-500">{missing.length} skill gaps</strong>: {missing.slice(0, 4).join(", ")}.</span>
          ) : (
            <span> There are no critical skill gaps compared to the requirement.</span>
          )}
          {" "}Candidate experience ({d.candidate?.experience_years ?? 0} years) matches the requirement band ({reqExp}).
        </p>
      </div>

      {/* Skills Grid */}
      <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
        <div className="p-4.5 rounded-2xl border border-emerald-500/20 bg-emerald-500/5 space-y-2.5">
          <div className="text-xs font-bold text-emerald-600 dark:text-emerald-400 flex items-center gap-1.5">
            <CheckCircle2 className="w-4 h-4" />
            <span>Matched Skills ({matchedSkills.length})</span>
          </div>
          <div className="flex flex-wrap gap-1.5 pt-1">
            {matchedSkills.length ? (
              matchedSkills.map((s, i) => (
                <span
                  key={i}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-semibold bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border border-emerald-500/20"
                >
                  <Check className="w-2.5 h-2.5" />
                  {s}
                </span>
              ))
            ) : (
              <span className="text-xs text-text-faint">None</span>
            )}
          </div>
        </div>

        <div className="p-4.5 rounded-2xl border border-rose-500/20 bg-rose-500/5 space-y-2.5">
          <div className="text-xs font-bold text-rose-500 flex items-center gap-1.5">
            <XCircle className="w-4 h-4" />
            <span>Skill Gaps ({missing.length})</span>
          </div>
          <div className="flex flex-wrap gap-1.5 pt-1">
            {missing.length ? (
              missing.map((s, i) => (
                <span
                  key={i}
                  className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg text-[11px] font-semibold bg-rose-500/10 text-rose-600 dark:text-rose-400 border border-rose-500/20"
                >
                  <X className="w-2.5 h-2.5" />
                  {s}
                </span>
              ))
            ) : (
              <span className="text-xs text-emerald-600 font-bold flex items-center gap-1">
                <CheckCircle2 className="w-4 h-4" /> All Covered 🎉
              </span>
            )}
          </div>
        </div>
      </div>

      {hasBudget && (
        <div className="p-5 rounded-2xl border border-border bg-surface-2/40 space-y-2">
          <h4 className="text-xs font-bold text-text flex items-center gap-2">
            <TrendingUp className="w-4 h-4 text-emerald-500" />
            <span>Suggested Offer Recommendation</span>
          </h4>
          <div className="text-xl font-black text-indigo-600 dark:text-indigo-400">
            {cur} {fmtMoney(recommended)}
          </div>
          <div className="text-xs text-text-faint">
            Based on {fit}% fit score against budget range ({cur} {fmtMoney(bmin.num)} – {fmtMoney(bmax.num)})
          </div>
        </div>
      )}

      {/* Action buttons */}
      <div className="flex items-center gap-3 pt-2 flex-wrap">
        <Button variant="primary" loading={qState.loading} icon={HelpCircle} onClick={onGenQ}>
          Generate Questions
        </Button>
        <Button variant="secondary" loading={saving} icon={Plus} onClick={onSave}>
          Save to Pipeline
        </Button>
      </div>

      <div>{qState.node}</div>
    </div>
  );
}
