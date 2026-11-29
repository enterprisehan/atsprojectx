import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Download, Plus, ArrowRightCircle, Edit3, DollarSign, FileText, X, Trash2, UserPlus, ChevronLeft, ChevronRight } from "lucide-react";
import { api, unwrap, toUserOptions } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { useRefresh, EVT } from "../lib/events.js";
import {
  PERM,
  APPLICATION_STATUSES,
  BULK_APPLICATION_STATUSES,
  EXPERIENCE_BANDS,
  applicationStatusLabel,
} from "../lib/constants.js";
import {
  normalizeStatus,
  boardColumnOf,
  BOARD_COLUMNS,
  CANDIDATE_STATUS_TABS,
} from "../lib/statusCatalog.js";
import { fmtDate } from "../lib/format.js";

// Visual styling per kanban board column (the columns themselves come from the
// shared catalog so classification stays consistent across pages).
const BOARD_COLUMN_STYLE = {
  "Screening": "border-violet-500/20 bg-violet-500/10 text-violet-600 dark:text-violet-400",
  "Interview": "border-amber-500/20 bg-amber-500/10 text-amber-600 dark:text-amber-400",
  "Offer / Hired": "border-emerald-500/20 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400",
  "Closed": "border-rose-500/20 bg-rose-500/10 text-rose-600 dark:text-rose-400",
};
import { downloadCsv, downloadResume } from "../lib/download.js";
import { Badge, ErrorBox } from "../components/ui/primitives.jsx";
import { Button } from "../components/ui/Button.jsx";
import { SearchInput, SelectInput, Input } from "../components/ui/Input.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { ConfirmModal } from "../components/ui/Modal.jsx";
import ExportConfirmModal from "../components/ui/ExportConfirmModal.jsx";
import CandidateDetailModal from "../modals/CandidateDetailModal.jsx";
import RateCardModal from "../modals/RateCardModal.jsx";
import { isFreelancerJob } from "../lib/rateCardApi.js";
import StatusModal from "../modals/StatusModal.jsx";
import SalaryModal from "../modals/SalaryModal.jsx";
import BulkAssignModal from "../modals/BulkAssignModal.jsx";
import CandidateCard from "../components/candidates/CandidateCard.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { useIsMobile } from "../lib/useIsMobile.js";

const PAGE_SIZE = 25;
const CUSTOM = "__custom";

// The status filter is resolved to candidate ids by Application Service and
// handed to Candidate Service as `ids`, which travels in the query string.
// Past this many ids the URL risks the server's request-line limit, so the
// page says so instead of sending a request that may be cut off.
const MAX_STATUS_CANDIDATE_IDS = 800;

/*
 * Read model for this page.
 *
 * Candidate Service owns the candidate row, its filters and its pagination.
 * Application Service owns job/status: one candidate can hold several
 * applications (one per job), so each row carries ALL of them rather than
 * picking one. The status filter is authoritative in Application Service:
 * it yields the candidate ids that have an application in that status, and
 * Candidate Service ANDs those ids with its own filters before paginating,
 * so totals and page counts stay correct.
 *
 * Requests per page load: at most three, never one per row.
 *   1. GET /applications/by-status/{status}    (only when filtering by status)
 *   2. GET /candidates/search                  (paginated)
 *   3. GET /applications/by-candidates?ids=…   (this page's candidates, batched)
 */

function byNewest(a, b) {
  const timeA = new Date(a.updatedAt || a.createdAt || 0).getTime();
  const timeB = new Date(b.updatedAt || b.createdAt || 0).getTime();
  return timeB - timeA;
}

// Display-only summary for components that show one status line per
// candidate (rate-card subtitle, export preview). Not candidate-owned data.
function statusSummary(applications) {
  return [...new Set(applications.map((a) => applicationStatusLabel(a.status)))].join(" · ");
}

function shortId(id) {
  return id ? String(id).slice(0, 8) : "—";
}

export default function Candidates() {
  const auth = useAuth();
  const { openModal } = useModal();
  const toast = useToast();
  const navigate = useNavigate();
  const isMobile = useIsMobile();
  const [query, setQuery] = useState("");
  const [status, setStatus] = useState("");
  const [band, setBand] = useState("");
  const [range, setRange] = useState({ min: "", max: "" });
  const [resetKey, setResetKey] = useState(0);
  const [page, setPage] = useState(1);
  const [sel, setSel] = useState(() => new Set());
  const [viewMode, setViewMode] = useState("table");
  const [state, setState] = useState({ loading: true, data: null, error: null });
  const debounce = useRef(null);
  const loadSeq = useRef(0);
  const [tabCounts, setTabCounts] = useState({ all: null, active: null, shortlisted: null, hired: null }); // keyed by CANDIDATE_STATUS_TABS.key

  const loadCounts = useCallback(() => {
    Promise.all([
      api.get("/candidates/search?size=1&page=1").catch(() => null),
      api.get("/applications").catch(() => null),
    ]).then(([candRes, appRes]) => {
      const totalCands = candRes?.data?.total ?? null;
      const apps = appRes?.data || (Array.isArray(appRes) ? appRes : []);
      if (Array.isArray(apps)) {
        // Each tab resolves (via /applications/by-status/{status}) to the
        // DISTINCT candidates holding that one status, so its count is exactly
        // that — not a broad substring set that disagrees with the filter.
        // normalizeStatus makes it null/whitespace/case-safe.
        const counts = { all: totalCands };
        for (const tab of CANDIDATE_STATUS_TABS) {
          if (tab.status === null) continue;
          const ids = new Set(
            apps
              .filter((a) => normalizeStatus(a.status) === tab.status)
              .map((a) => a.candidateId)
              .filter((id) => id != null)
          );
          counts[tab.key] = ids.size;
        }
        setTabCounts(counts);
      }
    });
  }, []);

  useEffect(() => {
    loadCounts();
  }, [loadCounts]);

  const rangeError = (() => {
    if (band !== CUSTOM) return "";
    const lo = range.min.trim() === "" ? null : Number(range.min);
    const hi = range.max.trim() === "" ? null : Number(range.max);
    if ([lo, hi].some((v) => v !== null && (Number.isNaN(v) || v < 0))) return "Years must be 0 or more.";
    if (lo !== null && hi !== null && lo > hi) return "The minimum is above the maximum.";
    return "";
  })();

  // Candidate-owned filters, named as Candidate Service binds them.
  const candidateParams = useCallback(() => {
    const p = new URLSearchParams();
    if (query) p.set("q", query);
    if (band === CUSTOM) {
      if (range.min.trim() !== "") p.set("experienceMin", range.min.trim());
      if (range.max.trim() !== "") p.set("experienceMax", range.max.trim());
    } else if (band) {
      p.set("experienceBand", band);
    }
    return p;
  }, [query, band, range.min, range.max]);

  // Resolves the application-owned status filter into candidate ids.
  // Returns null when no status filter is active.
  const statusCandidateIds = useCallback(async () => {
    if (!status) return null;
    const r = await api.get(`/applications/by-status/${encodeURIComponent(status)}`);
    const ids = [...new Set((r.data || []).map((a) => a.candidateId).filter((id) => id != null))];
    if (ids.length > MAX_STATUS_CANDIDATE_IDS) {
      throw new Error(
        `${ids.length} candidates have an application in ${applicationStatusLabel(status)} — ` +
          `too many to filter in one request (limit ${MAX_STATUS_CANDIDATE_IDS}).`
      );
    }
    return ids;
  }, [status]);

  // For Hiring Managers, scope candidates to those with applications to their assigned jobs.
  const hmCandidateIds = useCallback(async () => {
    if (auth.role !== "HIRING_MANAGER" || auth.user?.id == null) return null;
    try {
      const jobsRes = await api.get(`/jobs?hiringManagerUserId=${auth.user.id}&size=100`);
      const jobs = jobsRes?.data?.items || (Array.isArray(jobsRes?.data) ? jobsRes?.data : []) || jobsRes?.items || [];
      if (!jobs.length) return [];
      const appPromises = jobs.filter((j) => j?.id).map((j) =>
        api.get(`/applications/by-job/${j.id}`).then((r) => r.data || []).catch(() => [])
      );
      const allApps = (await Promise.all(appPromises)).flat();
      return [...new Set(allApps.map((a) => a.candidateId).filter((id) => id != null))];
    } catch {
      return [];
    }
  }, [auth.role, auth.user?.id]);

  // For Recruiters, scope candidates to those with applications assigned to them,
  // assigned directly on the candidate record, or attached to jobs assigned to this recruiter.
  const recruiterCandidateIds = useCallback(async () => {
    if (auth.role !== "RECRUITER" || auth.user?.id == null) return null;
    try {
      const recruiterName = auth.user?.name || auth.user?.username;
      const promises = [
        api.get(`/applications/by-recruiter-user/${auth.user.id}`).then((r) => r.data || []).catch(() => []),
      ];
      if (recruiterName) {
        promises.push(
          api.get(`/applications/by-recruiter/${encodeURIComponent(recruiterName)}`).then((r) => r.data || []).catch(() => [])
        );
        promises.push(
          api.get(`/candidates/search?recruiter=${encodeURIComponent(recruiterName)}&size=500`)
            .then((r) => (r?.data?.items || []).map((c) => ({ candidateId: c.id })))
            .catch(() => [])
        );
      }
      // Also query jobs assigned to this recruiter and retrieve candidates attached to those jobs
      const jobsRes = await api.get(`/jobs?recruiterUserId=${auth.user.id}&size=100`).catch(() => null);
      const jobs = jobsRes?.data?.items || (Array.isArray(jobsRes?.data) ? jobsRes?.data : []) || jobsRes?.items || [];
      if (jobs.length > 0) {
        jobs.forEach((j) => {
          if (j?.id) {
            promises.push(
              api.get(`/applications/by-job/${j.id}`).then((r) => r.data || []).catch(() => [])
            );
          }
        });
      }
      const results = (await Promise.all(promises)).flat();
      return [...new Set(results.map((a) => a.candidateId).filter((id) => id != null))];
    } catch {
      return [];
    }
  }, [auth.role, auth.user?.id, auth.user?.name, auth.user?.username]);

  // Candidate Service `search`/`export` query: candidate filters, plus the
  // status-derived and role-scoped (hiring manager / recruiter) ids.
  const filterQuery = useCallback(async () => {
    const p = candidateParams().toString();
    const statusIds = await statusCandidateIds();
    const hmIds = await hmCandidateIds();
    const recruiterIds = await recruiterCandidateIds();

    let ids = null;
    const scopeIds =
      hmIds !== null && recruiterIds !== null
        ? [...new Set([...hmIds, ...recruiterIds])]
        : hmIds !== null
        ? hmIds
        : recruiterIds;

    if (statusIds !== null && scopeIds !== null) {
      const scopeSet = new Set(scopeIds);
      ids = statusIds.filter((id) => scopeSet.has(id));
    } else if (statusIds !== null) {
      ids = statusIds;
    } else if (scopeIds !== null) {
      ids = scopeIds;
    }

    if (ids === null) return p;
    if (ids.length === 0) return null;
    // Commas kept literal: URLSearchParams would triple each separator.
    return (p ? p + "&" : "") + "ids=" + ids.join(",");
  }, [candidateParams, statusCandidateIds, hmCandidateIds, recruiterCandidateIds]);

  const load = useCallback(async () => {
    const seq = ++loadSeq.current;
    setState((s) => ({ ...s, loading: true }));
    try {
      const filters = await filterQuery();
      let pageData;
      if (filters === null) {
        pageData = { items: [], total: 0, page: 1, size: PAGE_SIZE, pages: 0 };
      } else {
        const paging = `size=${PAGE_SIZE}&page=${page}`;
        const r = await api.get("/candidates/search?" + (filters ? filters + "&" : "") + paging);
        pageData = r.data;
      }

      const candidateIds = (pageData.items || []).map((c) => c.id);
      const byCandidate = new Map();
      const allApps = [];
      if (candidateIds.length) {
        const r = await api.get("/applications/by-candidates?ids=" + candidateIds.join(","));
        for (const a of r.data || []) {
          allApps.push(a);
          if (!byCandidate.has(a.candidateId)) byCandidate.set(a.candidateId, []);
          byCandidate.get(a.candidateId).push(a);
        }
      }

      const jobIds = [...new Set(allApps.map((a) => a.jobId).filter(Boolean))];
      const jobMap = new Map();
      const userMap = {};
      if (jobIds.length) {
        const [jobResults, hmOptions] = await Promise.all([
          Promise.all(
            jobIds.map(async (jid) => {
              try {
                const res = await api.get(`/jobs/${jid}`);
                const job = (typeof unwrap === "function" ? unwrap(res) : (res?.data ?? res)) || {};
                return { jid, job };
              } catch {
                return null;
              }
            })
          ),
          api.get("/users/hiring-manager-options")
            .then(toUserOptions)
            .catch(() => ({ options: [] })),
        ]);

        for (const item of jobResults) {
          if (item?.job) {
            const { jid, job } = item;
            jobMap.set(String(job.id || jid), job);
            jobMap.set(String(jid), job);
          }
        }
        for (const u of hmOptions?.options || []) {
          if (u.id != null) {
            userMap[u.id] = u.name || u.username;
          }
        }
      }

      const items = (pageData.items || []).flatMap((c) => {
        let applications = (byCandidate.get(c.id) || []).sort(byNewest);
        if (status) {
          applications = applications.filter((a) => a.status === status);
        }
        if (applications.length === 0) {
          if (status) return [];
          return [
            {
              ...c,
              id: `cand-${c.id}`,
              candidateId: c.id,
              applicationId: null,
              application: null,
              jobId: null,
              role: c.position || "—",
              position: c.position || "—",
              client: c.client || "—",
              department: c.department || "—",
              hiringManager: c.hiringManager || "—",
              status: null,
              dateCreated: c.dateCreated,
              dataUpdatedDate: c.dataUpdatedDate,
              candidate: c,
              applications: [],
            },
          ];
        }
        return applications.map((a) => {
          const job = a.jobId ? jobMap.get(String(a.jobId)) : null;
          const roleTitle = job?.title || job?.role || c.position || "";
          const clientName = job?.client || c.client || "";
          const dept = job?.department || c.department || "";
          const hm = job?.hiring_manager || job?.hiringManager || (job?.hiringManagerUserId ? (userMap[job.hiringManagerUserId] || `User #${job.hiringManagerUserId}`) : "") || c.hiringManager || "";
          return {
            ...c,
            id: a.id,
            candidateId: c.id,
            applicationId: a.id,
            application: a,
            jobId: a.jobId,
            job,
            role: roleTitle,
            position: roleTitle || c.position,
            client: clientName,
            department: dept,
            hiringManager: hm,
            status: a.status,
            dateCreated: a.createdAt || c.dateCreated,
            dataUpdatedDate: a.updatedAt || c.dataUpdatedDate || c.dateCreated,
            candidate: c,
            applications: [a],
          };
        });
      });

      items.sort((a, b) => {
        const timeA = new Date(a.dataUpdatedDate || a.dateCreated || 0).getTime();
        const timeB = new Date(b.dataUpdatedDate || b.dateCreated || 0).getTime();
        return timeB - timeA;
      });

      if (seq === loadSeq.current) {
        setState({ loading: false, data: { ...pageData, items }, error: null });
      }
    } catch (error) {
      if (seq === loadSeq.current) setState({ loading: false, data: null, error });
    }
  }, [filterQuery, page, status]);

  function filterSummary() {
    const out = [];
    if (query) out.push(`Search “${query}”`);
    if (status) out.push(`Application status ${applicationStatusLabel(status)}`);
    if (band === CUSTOM) {
      const lo = range.min.trim(), hi = range.max.trim();
      if (lo || hi) out.push(`Experience ${lo || "0"}–${hi || "any"} yrs`);
    } else if (band) {
      out.push(EXPERIENCE_BANDS.find((b) => b.value === band)?.label || band);
    }
    return out;
  }

  function exportCsv() {
    if (sel.size === 0 && rangeError) {
      toast("Fix the experience range before exporting", "err");
      return;
    }
    const items = state.data?.items || [];
    const picked = sel.size ? items.filter((r) => sel.has(r.id)) : null;
    openModal((close) => (
      <ExportConfirmModal
        rows={picked}
        total={sel.size ? picked.length : (state.data?.total ?? 0)}
        filterSummary={sel.size ? [] : filterSummary()}
        onClose={close}
        onConfirm={(rowIds) => {
          close();
          const candidateIds = rowIds
            ? [...new Set(rowIds.map((id) => {
                const found = items.find((it) => it.id === id);
                return found?.candidateId || id;
              }))]
            : null;
          runExport(candidateIds);
        }}
      />
    ));
  }

  async function runExport(ids) {
    try {
      let qs, suffix, scope;
      if (ids) {
        qs = "ids=" + ids.map(String).join(",");
        suffix = "-selected";
        scope = "selected";
      } else {
        qs = await filterQuery();
        if (qs === null) {
          toast("No candidates match the current filters", "err");
          return;
        }
        suffix = hasFilters ? "-filtered" : "";
        scope = hasFilters ? "filtered" : "all";
      }

      const { rows, missing } = await downloadCsv(
        "/candidates/export" + (qs ? "?" + qs : ""),
        `candidates${suffix}.csv`
      );

      if (ids) setSel(new Set(ids));
      if (rows === null) {
        toast("Export downloaded");
        return;
      }
      if (missing.length) {
        toast(`Exported ${rows} of ${ids.length} selected — ${missing.length} no longer exist`, "err");
        return;
      }
      toast(
        scope === "selected"
          ? `Exported ${rows} selected candidate(s)`
          : scope === "filtered"
          ? `Exported ${rows} candidate(s) matching the current filters`
          : `Exported ${rows} candidate(s)`
      );
    } catch (e) {
      toast(e.message, "err");
    }
  }

  useEffect(() => {
    if (!rangeError) load();
  }, [load, rangeError]);
  useRefresh(EVT.CANDIDATES, load);

  useEffect(() => {
    setPage(1);
  }, [query, status, band, range.min, range.max]);

  useEffect(() => {
    setSel(new Set());
  }, [page, query, status, band, range.min, range.max]);

  function onSearch(v) {
    clearTimeout(debounce.current);
    debounce.current = setTimeout(() => setQuery(v.trim()), 300);
  }

  function reportBulk(r, extraSkipped = 0) {
    // The services send "N candidate(s) / application(s) updated"; the count is
    // the fallback, so the toast never reads "null" or "undefined".
    const message = r?.message || `${r?.data?.affected ?? 0} updated`;
    const skipped = r?.data?.skipped || [];
    const total = skipped.length + extraSkipped;
    if (total) {
      const first = skipped[0]?.reason || "no application to move";
      toast(`${message}. ${total} skipped: ${first}`, "err");
    } else {
      toast(message);
    }
  }

  // Recruiter assignment and deletion are candidate-owned.
  async function doBulk(action, value) {
    const selected = items.filter((row) => sel.has(row.id));
    const ids = [...new Set(selected.map((r) => r.candidateId))];
    try {
      const r = await api.post("/candidates/bulk", { action, ids, value: value || null });
      reportBulk(r);
      setSel(new Set());
      load();
    } catch (err) {
      toast(err.message, "err");
    }
  }

  // Pipeline status is application-owned, so a bulk move targets the selected rows' applications.
  function doBulkStatus(target) {
    const selected = items.filter((row) => sel.has(row.id));
    const applicationIds = selected.map((r) => r.applicationId).filter(Boolean);
    const withoutApplication = selected.filter((r) => !r.applicationId).length;

    if (applicationIds.length === 0) {
      toast("None of the selected rows has an application to move", "err");
      return;
    }

    async function run() {
      try {
        const r = await api.post("/applications/bulk-status", { applicationIds, status: target });
        reportBulk(r, withoutApplication);
        setSel(new Set());
        load();
      } catch (err) {
        toast(err.message, "err");
      }
    }

    if (withoutApplication === 0) {
      run();
      return;
    }
    const notes = [];
    if (withoutApplication) {
      notes.push(`${withoutApplication} selected row(s) have no application to move.`);
    }
    openModal((c) => (
      <ConfirmModal
        title={`Move ${applicationIds.length} application(s) to ${applicationStatusLabel(target)}?`}
        message={notes.join(" ")}
        onClose={c}
        onConfirm={() => {
          c();
          run();
        }}
      />
    ));
  }

  function toggleRow(id, on) {
    setSel((prev) => {
      const n = new Set(prev);
      on ? n.add(id) : n.delete(id);
      return n;
    });
  }

  function openStatusModal(c, a) {
    openModal((close) => (
      <StatusModal
        candidate={{
          ...c,
          id: c.id,
          candidate_id: c.id,
          candidateId: c.id,
          application_id: a?.id,
          applicationId: a?.id,
          job_id: a?.jobId,
          jobId: a?.jobId,
          status: applicationStatusLabel(a?.status),
        }}
        onClose={close}
      />
    ));
  }

  const canBulk = auth.has(PERM.BULK);
  const canMove = auth.has(PERM.C_MOVE);

  const isStatusActionable = (st) => {
    if (!st) return false;
    const s = String(st).toUpperCase();
    if (["SCREENING", "SCREENING_SELECTED", "JD_CONFIRMED"].includes(s)) {
      return auth.has(PERM.C_SCREEN) || auth.has(PERM.C_MOVE);
    }
    if (["HIRING_MANAGER_REVIEW", "INTERVIEW_READY"].includes(s)) {
      return auth.has(PERM.C_HM_REVIEW) || auth.has(PERM.C_SCREEN) || auth.has(PERM.IV_SCHED) || auth.has(PERM.C_MOVE);
    }
    if (s.startsWith("L1_") || s.startsWith("L2_") || ["HR_ROUND", "MANAGERIAL_ROUND", "CANDIDATE_RESCHEDULE", "PANEL_RESCHEDULE"].includes(s)) {
      return auth.has(PERM.IV_FB) || auth.has(PERM.IV_SCHED) || auth.has(PERM.C_MOVE);
    }
    if (["NEGOTIATION", "SELECTED"].includes(s)) {
      return auth.has(PERM.C_NEGOTIATE) || auth.has(PERM.OFFER) || auth.has(PERM.C_MOVE);
    }
    return auth.has(PERM.C_MOVE);
  };

  const { loading, data, error } = state;
  const items = data?.items || [];
  const hasFilters = Boolean(query || status || band);

  // TanStack Table Column Definitions
  const columns = useMemo(() => {
    const cols = [];

    if (canBulk) {
      cols.push({
        id: "select",
        header: () => (
          <input
            type="checkbox"
            className="rounded border-border-strong text-indigo-600 focus:ring-indigo-500/20"
            checked={items.length > 0 && items.every((r) => sel.has(r.id))}
            onChange={(e) =>
              setSel(e.target.checked ? new Set(items.map((r) => r.id)) : new Set())
            }
          />
        ),
        cell: ({ row }) => (
          <input
            type="checkbox"
            className="rounded border-border-strong text-indigo-600 focus:ring-indigo-500/20"
            checked={sel.has(row.original.id)}
            onChange={(e) => toggleRow(row.original.id, e.target.checked)}
          />
        ),
        size: 40,
      });
    }

    cols.push(
      {
        accessorKey: "dateCreated",
        header: "Date",
        cell: ({ row }) => <span className="text-xs text-text-muted">{fmtDate(row.original.dateCreated)}</span>,
      },
      {
        accessorKey: "dataUpdatedDate",
        header: "Last Updated",
        cell: ({ row }) => <span className="text-xs text-text-muted">{fmtDate(row.original.dataUpdatedDate)}</span>,
      },
      {
        id: "applicationId",
        header: "Application Id",
        cell: ({ row }) => {
          const applicationId = row.original.applicationId || row.original.application?.id;
          if (!applicationId) return <span className="text-xs text-text-faint">—</span>;
          return (
            <a
              href="#"
              onClick={(e) => {
                e.preventDefault();
                openModal((close) => (
                  <CandidateDetailModal
                    id={row.original.candidateId}
                    applicationId={applicationId}
                    onClose={close}
                  />
                ));
              }}
              className="font-bold text-primary hover:text-indigo-600 transition-colors cursor-pointer"
              title={String(applicationId)}
            >
              #{shortId(applicationId)}
            </a>
          );
        },
      },
      {
        id: "jobs",
        header: "Job Id",
        cell: ({ row }) => {
          const jobId = row.original.jobId;
          if (!jobId) return <span className="text-xs text-text-faint">—</span>;
          return (
            <span className="font-semibold text-xs text-text-muted leading-5" title={String(jobId)}>
              #{shortId(jobId)}
            </span>
          );
        },
      },
      {
        accessorKey: "position",
        header: "Role",
        cell: ({ row }) => (
          <span className="text-xs text-text-muted font-medium">
            {row.original.position || row.original.role || row.original.jobTitle || "—"}
          </span>
        ),
      },
      {
        accessorKey: "client",
        header: "Client",
        cell: ({ row }) => (
          <span className="text-xs text-text-muted font-medium">
            {row.original.client || "—"}
          </span>
        ),
      },
      {
        accessorKey: "name",
        header: "Candidate",
        cell: ({ row }) => {
          const initials = (row.original.name || "C").trim().split(/\s+/).map((p) => p[0]).slice(0, 2).join("").toUpperCase();
          return (
            <div className="flex items-center gap-2.5">
              <div className="w-8 h-8 rounded-full bg-gradient-to-tr from-primary/20 to-violet/20 border border-primary/30 text-primary font-bold text-xs flex items-center justify-center shrink-0">
                {initials}
              </div>
              <div className="min-w-0">
                <a
                  href="#"
                  onClick={(e) => {
                    e.preventDefault();
                    const appId = row.original.applicationId || row.original.application?.id;
                    openModal((close) => (
                      <CandidateDetailModal
                        id={row.original.candidateId}
                        applicationId={appId}
                      onClose={close}
                    />
                  ));
                }}
                className="font-bold text-text hover:text-indigo-600 transition-colors block truncate"
              >
                {row.original.name}
              </a>
              {row.original.currentCompany && (
                <div className="text-[11.5px] text-text-faint truncate">{row.original.currentCompany}</div>
              )}
            </div>
          </div>
        );
      },
    },
      {
        accessorKey: "experience",
        header: "Exp.",
        cell: ({ row }) => (
          <span className="text-xs text-text-muted font-medium">
            {row.original.experience
              ? `${row.original.experience} yr${Number(row.original.experience) === 1 ? "" : "s"}`
              : "—"}
          </span>
        ),
      },
      {
        accessorKey: "email",
        header: "Email",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.email || "—"}</span>,
      },
      {
        accessorKey: "mobile",
        header: "Mobile",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.mobile || "—"}</span>,
      },
      {
        id: "applicationStatus",
        header: "Status",
        cell: ({ row }) => {
          const { application, candidate, status } = row.original;
          if (!application || !status) return <span className="text-xs text-text-faint">No application</span>;
          const actionable = isStatusActionable(status);
          return actionable ? (
            <button
              type="button"
              className="text-left leading-5 cursor-pointer"
              title={`Move this application (job #${shortId(row.original.jobId)})`}
              onClick={() => openStatusModal(candidate, application)}
            >
              <Badge text={applicationStatusLabel(status)} />
            </button>
          ) : (
            <span className="leading-5">
              <Badge text={applicationStatusLabel(status)} />
            </span>
          );
        },
      },
      {
        accessorKey: "department",
        header: "Department",
        cell: ({ row }) => (
          <span className="text-xs text-text-muted">{row.original.department || "—"}</span>
        ),
      },
      {
        accessorKey: "hiringManager",
        header: "Hiring Manager",
        cell: ({ row }) => (
          <span className="text-xs text-text-muted">{row.original.hiringManager || "—"}</span>
        ),
      },
      {
        id: "actions",
        header: "Actions",
        cell: ({ row }) => {
          const { candidate, application, candidateId, resumePresent } = row.original;
          const moveTitle = application
            ? "Update Status / Move Pipeline"
            : "No application to move";
          return (
            <div className="flex items-center gap-1">
              {(canMove || isStatusActionable(row.original.status)) && (
                <button
                  className={`w-7 h-7 rounded-lg border flex items-center justify-center transition-colors ${
                    application
                      ? "border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950"
                      : "border-border bg-surface text-text-faint opacity-40 cursor-not-allowed"
                  }`}
                  title={moveTitle}
                  aria-label={moveTitle}
                  disabled={!application}
                  onClick={() => application && openStatusModal(candidate, application)}
                >
                  <ArrowRightCircle className="w-3.5 h-3.5" />
                </button>
              )}
              {auth.has(PERM.C_EDIT) && (
                <button
                  className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                  title="Edit candidate"
                  onClick={() => navigate(`/candidates/${candidateId}/edit`)}
                >
                  <Edit3 className="w-3.5 h-3.5" />
                </button>
              )}
              <button
                className={`w-7 h-7 rounded-lg border flex items-center justify-center transition-colors ${
                  resumePresent
                    ? "border-emerald-500/30 bg-emerald-50 text-emerald-600 dark:bg-emerald-950 dark:text-emerald-400 hover:bg-emerald-100"
                    : "border-border bg-surface text-text-faint opacity-40 cursor-not-allowed"
                }`}
                title="Download résumé"
                disabled={!resumePresent}
                onClick={() => downloadResume(candidateId).catch((e) => toast(e.message, "err"))}
              >
                <Download className="w-3.5 h-3.5" />
              </button>
              <button
                className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                title="Salary insight (market)"
                onClick={() => openModal((close) => <SalaryModal id={candidateId} jobId={row.original.jobId} job={row.original.job} onClose={close} />)}
              >
                <DollarSign className="w-3.5 h-3.5" />
              </button>
              {/* Rate cards are the freelancer hiring flow (Spec v1.0): only a FREELANCER job's
                  application shows the action; every other job type is hired through an offer. */}
              {auth.has(PERM.RATECARD) && isFreelancerJob(row.original.job) && (
                <button
                  className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                  title="Rate card"
                  onClick={() => openModal((close) => (
                    <RateCardModal candidate={candidate} applicationId={row.original.applicationId} onClose={close} />
                  ))}
                >
                  <FileText className="w-3.5 h-3.5" />
                </button>
              )}
            </div>
          );
        },
      }
    );

    return cols;
  }, [canBulk, canMove, items, sel, auth, navigate, openModal, toast]);

  return (
    <div className="space-y-4">
      {/* Page Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text">All Candidate Details</h1>
          <p className="text-xs text-text-muted mt-0.5">Manage, screen, and update applicant profiles.</p>
        </div>
        <div className="flex items-center gap-2">
          <div className="flex items-center gap-1 bg-surface-2 p-1 rounded-xl border border-border">
            <button
              type="button"
              onClick={() => setViewMode("table")}
              className={`px-2.5 py-1 rounded-lg text-xs font-bold transition-all cursor-pointer ${
                viewMode === "table" ? "bg-surface text-primary shadow-xs" : "text-text-muted hover:text-text"
              }`}
            >
              Table
            </button>
            <button
              type="button"
              onClick={() => setViewMode("pipeline")}
              className={`px-2.5 py-1 rounded-lg text-xs font-bold transition-all cursor-pointer ${
                viewMode === "pipeline" ? "bg-surface text-primary shadow-xs" : "text-text-muted hover:text-text"
              }`}
            >
              Pipeline
            </button>
          </div>

          <Button variant="outline" icon={Download} onClick={exportCsv}>
            Export CSV
            {sel.size
              ? ` (${sel.size} selected)`
              : hasFilters
              ? ` (${data?.total ?? "…"} filtered)`
              : ""}
          </Button>
          {auth.has(PERM.C_CREATE) && (
            <Button variant="primary" icon={Plus} onClick={() => navigate("/candidates/new")}>
              Add Candidate
            </Button>
          )}
        </div>
      </div>

      {/* Quick Status Tabs Strip — each tab filters by one ApplicationStatus,
          and its count is the distinct candidates in exactly that status. */}
      <div className="flex items-center gap-2 border-b border-border pb-2 overflow-x-auto text-xs">
        {CANDIDATE_STATUS_TABS.map((tab) => {
          const isActive = (tab.status ?? "") === (status ?? "");
          const count = tab.key === "all"
            ? (tabCounts.all !== null ? tabCounts.all : (data?.total !== undefined ? data.total : null))
            : tabCounts[tab.key];
          return (
            <button
              key={tab.key}
              type="button"
              onClick={() => setStatus(tab.status ?? "")}
              className={`pill-tab ${isActive ? "active" : ""}`}
            >
              {tab.label}{count !== null && count !== undefined ? ` (${count})` : ""}
            </button>
          );
        })}
      </div>

      {/* Toolbar / Filters */}
      <div className="flex flex-wrap items-center gap-3 p-3 rounded-2xl bg-surface border border-border shadow-xs">
        <SearchInput
          key={resetKey}
          placeholder="Search name, email, skills, client…"
          defaultValue={query}
          onChange={(e) => onSearch(e.target.value)}
        />
        <div className="w-44">
          <SelectInput
            value={status}
            onChange={(e) => setStatus(e.target.value)}
            title="Candidates with at least one application in this status"
            options={[["", "All statuses"], ...APPLICATION_STATUSES.map((s) => [s.value, s.label])]}
          />
        </div>
        <div className="w-44">
          <SelectInput
            value={band}
            onChange={(e) => setBand(e.target.value)}
            title="Filter by total years of experience"
            options={[
              ["", "All experience"],
              ...EXPERIENCE_BANDS.map((b) => [b.value, b.label]),
              [CUSTOM, "Custom range…"],
            ]}
          />
        </div>
        {band === CUSTOM && (
          <div className="flex items-center gap-2">
            <Input
              type="number"
              min="0"
              step="0.5"
              placeholder="From (yrs)"
              className={`w-28 ${rangeError ? "border-red-500" : ""}`}
              value={range.min}
              onChange={(e) => setRange((r) => ({ ...r, min: e.target.value }))}
            />
            <Input
              type="number"
              min="0"
              step="0.5"
              placeholder="To (yrs)"
              className={`w-28 ${rangeError ? "border-red-500" : ""}`}
              value={range.max}
              onChange={(e) => setRange((r) => ({ ...r, max: e.target.value }))}
            />
          </div>
        )}
        {(band || query || status) && (
          <Button
            variant="ghost"
            size="sm"
            icon={X}
            onClick={() => {
              clearTimeout(debounce.current);
              setQuery("");
              setStatus("");
              setBand("");
              setRange({ min: "", max: "" });
              setResetKey((k) => k + 1);
            }}
          >
            Clear filters
          </Button>
        )}
      </div>

      {rangeError && (
        <div className="p-3 rounded-lg border border-amber-500/30 bg-amber-500/10 text-amber-600 dark:text-amber-400 text-xs font-semibold">
          {rangeError}
        </div>
      )}

      {/* Bulk Action Strip */}
      {canBulk && sel.size > 0 && (
        <div className="p-3 rounded-xl border border-indigo-500/30 bg-indigo-500/10 flex flex-wrap items-center gap-3">
          <strong className="text-xs text-text font-bold">{sel.size} candidate(s) selected</strong>
          <div className="w-44">
            <SelectInput
              value=""
              onChange={(e) => {
                if (e.target.value) doBulkStatus(e.target.value);
              }}
              options={[["", "Change status…"], ...BULK_APPLICATION_STATUSES.map((s) => [s.value, s.label])]}
            />
          </div>
          <Button
            variant="secondary"
            size="sm"
            icon={UserPlus}
            onClick={() =>
              openModal((c) => (
                <BulkAssignModal count={sel.size} onClose={c} onAssign={(rec) => doBulk("assign", rec)} />
              ))
            }
          >
            Assign recruiter
          </Button>
          {auth.isManagement && (
            <Button
              variant="danger"
              size="sm"
              icon={Trash2}
              onClick={() =>
                openModal((c) => (
                  <ConfirmModal
                    title={`Delete ${sel.size} candidate(s)?`}
                    message="This cannot be undone."
                    onClose={c}
                    onConfirm={() => {
                      c();
                      doBulk("delete", null);
                    }}
                  />
                ))
              }
            >
              Delete
            </Button>
          )}
          <div className="ml-auto">
            <Button variant="ghost" size="sm" onClick={() => setSel(new Set())}>
              Clear selection
            </Button>
          </div>
        </div>
      )}

      {/* Kanban Pipeline View */}
      {viewMode === "pipeline" && !error && (
        <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-4 gap-4">
          {/* Columns from the shared catalog: every real ApplicationStatus
              lands in exactly one, including the freelancer lifecycle
              (NEGOTIATION / RATE_CARD_SENT / RATE_CARD_ACCEPTED under
              Interview / Offer). Rejections sit under Closed, not an active
              column. (Board reflects the loaded page of candidates.) */}
          {BOARD_COLUMNS.map((title) => ({
            title,
            color: BOARD_COLUMN_STYLE[title],
            items: items.filter((i) => boardColumnOf(i.status) === title),
          })).map((col) => (
            <div key={col.title} className="rounded-2xl border border-border bg-surface p-4 flex flex-col space-y-3 shadow-xs">
              <div className="flex items-center justify-between pb-2 border-b border-border">
                <span className="font-bold text-xs text-text uppercase tracking-wider">{col.title}</span>
                <span className={`px-2 py-0.5 rounded-full text-xs font-bold border ${col.color}`}>{col.items.length}</span>
              </div>
              <div className="space-y-2.5 flex-1 overflow-y-auto max-h-[550px]">
                {col.items.length === 0 ? (
                  <div className="p-6 text-center text-text-faint text-xs">No candidates in this stage</div>
                ) : (
                  col.items.map((cand) => (
                    <div
                      key={cand.id}
                      onClick={() =>
                        openModal((close) => (
                          <CandidateDetailModal
                            id={cand.candidateId}
                            applicationId={cand.applicationId}
                            onClose={close}
                          />
                        ))
                      }
                      className="p-3 rounded-xl border border-border bg-surface-2 hover:border-primary/50 transition-all cursor-pointer group space-y-1.5"
                    >
                      <div className="font-bold text-xs text-text group-hover:text-primary transition-colors">{cand.name}</div>
                      <div className="text-[11px] text-text-faint">{cand.role || cand.position || "Candidate"} · {cand.experience ? `${cand.experience} yrs` : "—"}</div>
                      <div className="flex items-center justify-between pt-1">
                        <Badge text={applicationStatusLabel(cand.status)} />
                        <span className="text-[10px] text-primary font-bold">View details →</span>
                      </div>
                    </div>
                  ))
                )}
              </div>
            </div>
          ))}
        </div>
      )}

      {/* Main Table (Desktop) / Cards (Mobile) */}
      {viewMode === "table" && (
      error ? (
        <ErrorBox err={error} />
      ) : isMobile ? (
        <div className="space-y-3">
          {loading ? (
            <div className="space-y-3">
              {Array.from({ length: 4 }).map((_, i) => (
                <CardSkeleton key={i} />
              ))}
            </div>
          ) : items.length === 0 ? (
            <div className="p-8 text-center text-text-muted text-sm border border-border rounded-xl bg-surface">
              {query || status || band
                ? "No candidates match these filters"
                : "No candidates found"}
            </div>
          ) : (
            <>
              {items.map((item) => (
                <CandidateCard
                  key={item.id}
                  item={item}
                  isSelected={sel.has(item.id)}
                  onToggleSelect={(checked) => toggleRow(item.id, checked)}
                  canBulk={canBulk}
                  canMove={canMove}
                  isStatusActionable={isStatusActionable}
                  onViewDetails={(candId, appId) => {
                    openModal((close) => (
                      <CandidateDetailModal
                        id={candId}
                        applicationId={appId}
                        onClose={close}
                      />
                    ));
                  }}
                  onOpenStatus={(cand, app) => openStatusModal(cand, app)}
                  onEdit={(candId) => navigate(`/candidates/${candId}/edit`)}
                  onDownloadResume={(candId) =>
                    downloadResume(candId).catch((e) => toast(e.message, "err"))
                  }
                  onSalaryInsight={(row) => {
                    openModal((close) => (
                      <SalaryModal
                        id={row.candidateId}
                        jobId={row.jobId}
                        job={row.job}
                        onClose={close}
                      />
                    ));
                  }}
                  onRateCard={(cand, appId) => {
                    openModal((close) => (
                      <RateCardModal
                        candidate={cand}
                        applicationId={appId}
                        onClose={close}
                      />
                    ));
                  }}
                  canRateCard={auth.has(PERM.RATECARD) && isFreelancerJob(item.job)}
                  canEdit={auth.has(PERM.C_EDIT)}
                />
              ))}

              {/* Mobile Pagination */}
              <div className="flex flex-col sm:flex-row items-center justify-between gap-3 p-3 bg-surface border border-border rounded-xl text-xs text-text-muted">
                <div>
                  Total records: <strong>{data?.total ?? items.length}</strong>
                </div>
                <div className="flex items-center gap-2">
                  <span>
                    Page <strong>{page}</strong> of <strong>{data?.pages || 1}</strong>
                  </span>
                  <div className="flex items-center gap-1">
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={page <= 1}
                      onClick={() => setPage((p) => Math.max(1, p - 1))}
                      icon={ChevronLeft}
                      aria-label="Previous page"
                    />
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={page >= (data?.pages || 1)}
                      onClick={() => setPage((p) => p + 1)}
                      icon={ChevronRight}
                      aria-label="Next page"
                    />
                  </div>
                </div>
              </div>
            </>
          )}
        </div>
      ) : (
        <DataTable
          data={items}
          columns={columns}
          loading={loading}
          emptyMessage={
            query || status || band
              ? "No candidates match these filters"
              : "No candidates found"
          }
          pageSize={PAGE_SIZE}
          pageIndex={data?.page}
          pageCount={data?.pages}
          onPageChange={(p) => setPage(p)}
          totalItems={data?.total}
        />
      ))}
    </div>
  );
}
