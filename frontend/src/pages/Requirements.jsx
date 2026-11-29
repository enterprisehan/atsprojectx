import { useCallback, useEffect, useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { Search, Eye, BarChart2, Users, Edit3, Trash2, Plus, X } from "lucide-react";
import { api, toUserOptions } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { useRefresh, EVT } from "../lib/events.js";
import {
  PERM, HIRING_LEVELS, isFresherReq, JOB_STATUS_LABELS, jobStatusLabel, jobStatusColor,
} from "../lib/constants.js";
import { fmtDate } from "../lib/format.js";
import { employmentTypes, employmentTypeLabel } from "../lib/employmentTypes.js";
import { JOB_STATUS_TABS, jobHasStatus } from "../lib/statusCatalog.js";
import { Badge, ErrorBox } from "../components/ui/primitives.jsx";
import { Button } from "../components/ui/Button.jsx";
import { SelectInput, Input } from "../components/ui/Input.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { ConfirmModal } from "../components/ui/Modal.jsx";
import JobDetailModal from "../modals/JobDetailModal.jsx";
import AssignRecruitersModal from "../modals/AssignRecruitersModal.jsx";

// Job Service returns its JobStatus / EmploymentType enum names and camelCase
// fields. Status labels and colours are shared (lib/constants.js); employment
// types come from lib/employmentTypes.js, and the type filter sends the enum
// value it shows.
const shortId = (id) => String(id ?? "").slice(0, 8);
const years = (v) => (v === null || v === undefined || v === "" ? "?" : v);

export default function Requirements() {
  const auth = useAuth();
  const { openModal } = useModal();
  const toast = useToast();
  const navigate = useNavigate();
  const [status, setStatus] = useState("");
  const [jobType, setJobType] = useState("");
  const [level, setLevel] = useState("");
  const [openTo, setOpenTo] = useState("");
  const [query, setQuery] = useState("");
  const [page, setPage] = useState(1);
  const [state, setState] = useState({ loading: true, data: null, error: null });
  const [selectedJobs, setSelectedJobs] = useState(new Set());
  const [recruiterMap, setRecruiterMap] = useState({});
  const [hiringManagerMap, setHiringManagerMap] = useState({});
  const [tabCounts, setTabCounts] = useState({ all: null, active: null, hold: null, closed: null });

  const loadCounts = useCallback(() => {
    const p = new URLSearchParams({ size: "1000" });
    if (auth.role === "RECRUITER" && auth.user?.id != null) p.set("recruiterUserId", String(auth.user.id));
    if (auth.role === "HIRING_MANAGER" && auth.user?.id != null) p.set("hiringManagerUserId", String(auth.user.id));
    api.get("/jobs?" + p.toString())
      .then((res) => {
        const jobs = res?.data?.items || (Array.isArray(res?.data) ? res.data : []);
        if (Array.isArray(jobs)) {
          // Each count uses the same JobStatus predicate the matching tab
          // filters by, so the number equals exactly what the tab shows.
          const counts = { all: jobs.length };
          for (const tab of JOB_STATUS_TABS) {
            if (tab.status === null) continue;
            counts[tab.key] = jobs.filter((j) => jobHasStatus(j, tab.status)).length;
          }
          setTabCounts(counts);
        }
      })
      .catch(() => {});
  }, [auth.role, auth.user?.id]);

  useEffect(() => {
    loadCounts();
  }, [loadCounts]);

  useEffect(() => {
    Promise.all([
      api.get("/users/recruiter-options").then(toUserOptions).catch(() => ({ options: [] })),
      api.get("/users/hiring-manager-options").then(toUserOptions).catch(() => ({ options: [] })),
    ]).then(([rec, hm]) => {
      const recMap = {};
      (rec.options || []).forEach((u) => {
        if (u.id != null) {
          recMap[u.id] = u.name || u.username;
        }
      });
      setRecruiterMap(recMap);

      const hmMap = {};
      (hm.options || []).forEach((u) => {
        if (u.id != null) {
          hmMap[u.id] = u.name || u.username;
        }
      });
      setHiringManagerMap(hmMap);
    });
  }, []);

  const load = useCallback(async () => {
    setState((s) => ({ ...s, loading: true }));
    try {
      // Parameter names as Job Service binds them (GET /api/v1/jobs).
      const p = new URLSearchParams({ size: "10", page: String(page) });
      if (status) p.set("status", status);
      if (jobType) p.set("employmentType", jobType);
      if (level) p.set("hiringLevel", level);
      if (openTo.trim() !== "" && Number(openTo) >= 0) p.set("openToYears", openTo.trim());
      if (auth.role === "RECRUITER" && auth.user?.id != null) p.set("recruiterUserId", String(auth.user.id));
      if (auth.role === "HIRING_MANAGER" && auth.user?.id != null) p.set("hiringManagerUserId", String(auth.user.id));
      const r = await api.get("/jobs?" + p.toString());
      setState({ loading: false, data: r.data, error: null });
    } catch (error) {
      setState({ loading: false, data: null, error });
    }
  }, [page, status, jobType, level, openTo, auth.role, auth.user?.id]);

  useEffect(() => {
    load();
  }, [load]);
  useRefresh(EVT.JOBS, load);

  useEffect(() => {
    setPage(1);
    setSelectedJobs(new Set());
  }, [status, jobType, level, openTo]);

  const filtered = status || jobType || level || openTo.trim() !== "";

  function del(id) {
    openModal((close) => (
      <ConfirmModal
        title="Delete job?"
        message="This action cannot be undone."
        confirmLabel="Delete"
        onClose={close}
        onConfirm={async () => {
          try {
            await api.del(`/jobs/${id}`);
            toast("job deleted");
            close();
            load();
          } catch (err) {
            toast(err.message, "err");
          }
        }}
      />
    ));
  }

  const handleBulk = async (action, channel) => {
    const ids = Array.from(selectedJobs);
    try {
      for (const id of ids) {
        if (action === "publish") {
          await api.post(`/jobs/${id}/distributions/publish`, { channels: [channel] });
        } else {
          await api.post(`/jobs/${id}/distributions/withdraw`, { channels: [channel] });
        }
      }
      toast(`Successfully ${action === "publish" ? "published to" : "withdrawn from"} ${channel === "HAN_CAREERS" ? "Han Careers" : "LinkedIn"} for ${ids.length} jobs`);
      setSelectedJobs(new Set());
      load();
    } catch (err) {
      toast(err.message, "err");
    }
  };

  const canJob = auth.has(PERM.JOB);
  const { loading, data, error } = state;
  const rawItems = data?.items || [];
  const items = useMemo(() => {
    let list = rawItems;
    if (query.trim()) {
      const q = query.toLowerCase();
      list = rawItems.filter((j) => {
        const title = (j.title || "").toLowerCase();
        const client = (j.client || "").toLowerCase();
        const location = (j.location || "").toLowerCase();
        const id = String(j.id || "").toLowerCase();
        return title.includes(q) || client.includes(q) || location.includes(q) || id.includes(q);
      });
    }
    return [...list].sort((a, b) => {
      const timeA = new Date(a.updatedAt || a.createdAt || 0).getTime();
      const timeB = new Date(b.updatedAt || b.createdAt || 0).getTime();
      return timeB - timeA;
    });
  }, [rawItems, query]);

  const columns = useMemo(() => {
    return [
      {
        id: "select",
        header: () => (
          <input
            type="checkbox"
            checked={items.length > 0 && items.every((j) => selectedJobs.has(j.id))}
            onChange={(e) => {
              const next = new Set(selectedJobs);
              if (e.target.checked) {
                items.forEach((j) => next.add(j.id));
              } else {
                items.forEach((j) => next.delete(j.id));
              }
              setSelectedJobs(next);
            }}
            style={{ width: "auto", margin: 0 }}
          />
        ),
        cell: ({ row }) => (
          <input
            type="checkbox"
            checked={selectedJobs.has(row.original.id)}
            onChange={(e) => {
              const next = new Set(selectedJobs);
              if (e.target.checked) {
                next.add(row.original.id);
              } else {
                next.delete(row.original.id);
              }
              setSelectedJobs(next);
            }}
            style={{ width: "auto", margin: 0 }}
          />
        ),
      },
      {
        accessorKey: "id",
        header: "Job Id",
        cell: ({ row }) => (
          <span className="font-bold text-xs text-text-muted" title={String(row.original.id)}>
            #{shortId(row.original.id)}
          </span>
        ),
      },
      {
        accessorKey: "title",
        header: "Role",
        cell: ({ row }) => {
          const j = row.original;
          return (
            <div>
              <div
                className="font-bold text-text hover:text-primary transition-colors cursor-pointer"
                onClick={() => navigate(`/requirements/${j.id}/report`)}
              >
                {j.title}
              </div>
              <div className="text-[11.5px] text-text-faint">
                {j.client || "HAN Digital"} · {years(j.minExperienceYears)}–{years(j.maxExperienceYears)} yrs
                {isFresherReq(j.minExperienceYears, j.maxExperienceYears) && (
                  <> · <strong className="text-primary font-bold">Fresher</strong></>
                )}
                {(j.updatedAt || j.createdAt) && (
                  <> · <span className="font-mono text-[10.5px]">Updated {fmtDate(j.updatedAt || j.createdAt)}</span></>
                )}
              </div>
            </div>
          );
        },
      },
      {
        accessorKey: "employmentType",
        header: "Type",
        cell: ({ row }) => {
          const type = row.original.employmentType;
          const label = employmentTypeLabel(type);
          let badgeColor = "bg-primary/10 text-primary border-primary/20";
          if (type === "FREELANCER") badgeColor = "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20";
          else if (type === "CONTRACT") badgeColor = "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20";
          else if (type === "INTERNSHIP") badgeColor = "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20";
          else if (type === "FULL_TIME") badgeColor = "bg-violet-500/10 text-violet-600 dark:text-violet-400 border-violet-500/20";
          return (
            <span className={`px-2.5 py-0.5 rounded-full text-[11px] font-bold border ${badgeColor}`}>
              {label}
            </span>
          );
        },
      },
      {
        accessorKey: "client",
        header: "Client",
        cell: ({ row }) => <span className="text-xs text-text">{row.original.client}</span>,
      },
      {
        accessorKey: "location",
        header: "Location",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.location}</span>,
      },
      {
        accessorKey: "numberOfPositions",
        header: "Positions",
        cell: ({ row }) => (
          <span className="text-xs font-semibold text-text">{row.original.numberOfPositions ?? "—"}</span>
        ),
      },
      {
        accessorKey: "hiringManager",
        header: "Hiring Manager",
        cell: ({ row }) => {
          const j = row.original;
          const hm =
            j.hiring_manager ||
            j.hiringManager ||
            (j.hiringManagerUserId ? hiringManagerMap[j.hiringManagerUserId] || `User #${j.hiringManagerUserId}` : "");
          return <span className="text-xs text-text-muted font-medium">{hm || "—"}</span>;
        },
      },
      {
        accessorKey: "recruiter",
        header: "Recruiters",
        cell: ({ row }) => {
          const j = row.original;
          let names = "";
          if (Array.isArray(j.recruiters) && j.recruiters.length > 0) {
            names = j.recruiters
              .map((r) => {
                const id = r.recruiterUserId ?? r.id ?? r;
                return recruiterMap[id] || (typeof r === "string" ? r : (id ? `User #${id}` : ""));
              })
              .filter(Boolean)
              .join(", ");
          } else if (j.recruiter) {
            names = j.recruiter;
          }
          return <span className="text-xs text-text-faint">{names || "—"}</span>;
        },
      },
      {
        id: "pipeline",
        header: "Pipeline Stages",
        cell: ({ row }) => {
          const stages = row.original.pipeline_stages || { screening: 0, hm_review: 0, interview: 0, offer: 0 };
          return (
            <div className="flex items-center gap-1.5">
              <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-indigo-500/10 text-indigo-600 dark:text-indigo-400" title="Screening">
                S: {stages.screening}
              </span>
              <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-violet-500/10 text-violet-600 dark:text-violet-400" title="Hiring Manager Review">
                HM: {stages.hm_review}
              </span>
              <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-amber-500/10 text-amber-600 dark:text-amber-400" title="Interview">
                I: {stages.interview}
              </span>
              <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-emerald-500/10 text-emerald-600 dark:text-emerald-400" title="Offer">
                O: {stages.offer}
              </span>
            </div>
          );
        }
      },
      {
        accessorKey: "status",
        header: "Status",
        cell: ({ row }) => (
          <Badge
            text={jobStatusLabel(row.original.status)}
            color={jobStatusColor(row.original.status)}
          />
        ),
      },
      {
        id: "actions",
        header: "Actions",
        cell: ({ row }) => {
          const j = row.original;
          return (
            <div className="flex items-center gap-1">
              <button
                className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                title="View"
                onClick={() => openModal((c) => <JobDetailModal job={j} onClose={c} />)}
              >
                <Eye className="w-3.5 h-3.5" />
              </button>
              <button
                className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                title="Pipeline report"
                onClick={() => navigate(`/requirements/${j.id}/report`)}
              >
                <BarChart2 className="w-3.5 h-3.5" />
              </button>
              {canJob && (
                <>
                  <button
                    className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                    title="Assign recruiters & hiring manager"
                    onClick={() => openModal((c) => <AssignRecruitersModal job={j} onClose={c} />)}
                  >
                    <Users className="w-3.5 h-3.5" />
                  </button>
                  <button
                    className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
                    title="Edit"
                    onClick={() => navigate(`/requirements/${j.id}/edit`, { state: { job: j } })}
                  >
                    <Edit3 className="w-3.5 h-3.5" />
                  </button>
                  <button
                    className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-red-600 hover:border-red-500 hover:bg-red-50 dark:hover:bg-red-950 flex items-center justify-center transition-colors"
                    title="Delete"
                    onClick={() => del(j.id)}
                  >
                    <Trash2 className="w-3.5 h-3.5" />
                  </button>
                </>
              )}
            </div>
          );
        },
      },
    ];
  }, [canJob, navigate, openModal, items, selectedJobs]);

  return (
    <div className="space-y-4">
      {/* Page Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text">
            {auth.isManagement ? "Requirements" : "Assigned Requirements"}
          </h1>
          <p className="text-xs text-text-muted mt-0.5">Manage job openings, headcount, and hiring pipelines.</p>
        </div>
        {canJob && (
          <Button variant="primary" icon={Plus} onClick={() => navigate("/requirements/new")}>
            Post Requirement
          </Button>
        )}
      </div>

      {/* Quick Status Tabs Strip — derived from real JobStatus values
          (ACTIVE / HOLD / CLOSED). No invalid IN_PROGRESS/SOURCING tab. */}
      <div className="flex items-center gap-2 border-b border-border pb-2 overflow-x-auto text-xs">
        {JOB_STATUS_TABS.map((tab) => {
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
        <div className="relative flex-1 min-w-[220px] max-w-xs">
          <Search className="w-4 h-4 absolute left-3 top-2.5 text-text-faint pointer-events-none" />
          <input
            type="text"
            placeholder="Search requirements..."
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            className="w-full pl-9 pr-3 py-1.5 rounded-xl text-xs bg-surface border border-border text-text placeholder:text-text-faint focus:outline-none focus:ring-1.5 focus:ring-primary shadow-2xs"
          />
        </div>
        <div className="w-40">
          <SelectInput
            value={status}
            onChange={(e) => setStatus(e.target.value)}
            options={[["", "All statuses"], ...Object.entries(JOB_STATUS_LABELS)]}
          />
        </div>
        <div className="w-40">
          <SelectInput
            value={jobType}
            onChange={(e) => setJobType(e.target.value)}
            title="Employment type"
            options={[["", "All types"], ...employmentTypes().map((t) => [t.value, t.label])]}
          />
        </div>
        <div className="w-48">
          <SelectInput
            value={level}
            onChange={(e) => setLevel(e.target.value)}
            title="Whether the requisition was written for freshers"
            options={[
              ["", "All hiring levels"],
              ...HIRING_LEVELS.map((l) => [l.value, l.label]),
            ]}
          />
        </div>
        <Input
          type="number"
          min="0"
          step="0.5"
          className="w-44"
          value={openTo}
          placeholder="Open to … yrs exp"
          title="Show requisitions whose experience band accepts a candidate with this many years"
          onChange={(e) => setOpenTo(e.target.value)}
        />
        {filtered && (
          <Button
            variant="ghost"
            size="sm"
            icon={X}
            onClick={() => {
              setQuery("");
              setStatus("");
              setJobType("");
              setLevel("");
              setOpenTo("");
            }}
          >
            Clear filters
          </Button>
        )}
      </div>

      {/* Bulk Action Bar */}
      {selectedJobs.size > 0 && (
        <div className="flex flex-wrap items-center gap-2 p-3 bg-surface border border-border rounded-xl shadow-sm">
          <strong className="text-sm font-semibold text-text">{selectedJobs.size} jobs selected</strong>
          <Button variant="primary" size="sm" onClick={() => handleBulk("publish", "HAN_CAREERS")}>
            Publish to Careers Portal
          </Button>
          <Button variant="primary" size="sm" onClick={() => handleBulk("publish", "LINKEDIN")}>
            Publish to LinkedIn
          </Button>
          <Button variant="ghost" size="sm" className="text-red-600 hover:text-red-700 font-semibold" onClick={() => handleBulk("withdraw", "HAN_CAREERS")}>
            Withdraw Careers
          </Button>
          <Button variant="ghost" size="sm" className="text-red-600 hover:text-red-700 font-semibold" onClick={() => handleBulk("withdraw", "LINKEDIN")}>
            Withdraw LinkedIn
          </Button>
          <div className="flex-1" />
          <Button variant="ghost" size="sm" onClick={() => setSelectedJobs(new Set())}>
            Clear
          </Button>
        </div>
      )}

      {/* Main Table */}
      {error ? (
        <ErrorBox err={error} />
      ) : (
        <DataTable
          data={items}
          columns={columns}
          loading={loading}
          emptyMessage={
            filtered ? "No requirements match these filters" : "No requirements found"
          }
          pageSize={10}
          pageIndex={data?.page}
          pageCount={data?.pages}
          onPageChange={(p) => setPage(p)}
          totalItems={data?.total}
        />
      )}
    </div>
  );
}
