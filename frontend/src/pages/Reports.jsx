import { useMemo } from "react";
import { useNavigate } from "react-router-dom";
import { FileText, Download } from "lucide-react";
import { api, unwrap } from "../lib/api.js";
import { useAsync } from "../hooks/useAsync.js";
import { jobStatusColor, jobStatusLabel } from "../lib/constants.js";
import { fmtDate } from "../lib/format.js";
import { Badge, ErrorBox } from "../components/ui/primitives.jsx";
import { Button } from "../components/ui/Button.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";

// One row per requisition, org-wide: who posted it, who owns it, and how it's
// going. Served by Job Service (GET /analytics/requirements-report), which
// joins its jobs with Application Service's per-job counts and Auth Service's
// display names — the Python JobReportService.build_all row, same field names.
export default function Reports() {
  const navigate = useNavigate();
  const { data, loading, error } = useAsync(
    () => api.get("/analytics/requirements-report").then((r) => unwrap(r) || []),
    [],
  );

  const columns = useMemo(
    () => [
      {
        accessorKey: "role",
        header: "Requirement",
        cell: ({ row }) => (
          <div>
            <a
              href="#"
              onClick={(e) => { e.preventDefault(); navigate(`/requirements/${row.original.id}/report`); }}
              className="font-bold text-xs text-text hover:text-indigo-600 transition-colors"
            >
              {row.original.role || "Untitled role"}
            </a>
            <div className="text-[11.5px] text-text-faint">{row.original.client || "—"}</div>
          </div>
        ),
      },
      {
        accessorKey: "job_status",
        header: "Status",
        cell: ({ row }) => <Badge text={jobStatusLabel(row.original.job_status)} color={jobStatusColor(row.original.job_status)} />,
      },
      {
        accessorKey: "posted_by",
        header: "Posted By",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.posted_by || "—"}</span>,
      },
      {
        accessorKey: "department",
        header: "Department",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.department || "—"}</span>,
      },
      {
        accessorKey: "hiring_manager",
        header: "Hiring Manager",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.hiring_manager || "—"}</span>,
      },
      {
        accessorKey: "recruiter",
        header: "Recruiter",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.recruiter || "—"}</span>,
      },
      {
        accessorKey: "candidates",
        header: "Applied",
        cell: ({ row }) => <span className="text-xs font-semibold text-text">{row.original.candidates}</span>,
      },
      {
        accessorKey: "in_pipeline",
        header: "In Pipeline",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.in_pipeline}</span>,
      },
      {
        accessorKey: "rejected",
        header: "Rejected",
        cell: ({ row }) => <span className="text-xs text-red-500 font-semibold">{row.original.rejected}</span>,
      },
      {
        accessorKey: "hired",
        header: "Hired",
        cell: ({ row }) => <span className="text-xs text-emerald-600 font-bold">{row.original.hired}</span>,
      },
      {
        accessorKey: "date_created",
        header: "Posted",
        cell: ({ row }) => <span className="text-xs text-text-faint">{fmtDate(row.original.date_created)}</span>,
      },
    ],
    [navigate],
  );

  // No server-side export for this report (unlike /candidates/export) — the
  // whole table is already in memory from one small request, so building the
  // CSV client-side avoids a redundant round trip for the same data.
  function exportCsv() {
    const header = ["Requirement", "Client", "Status", "Posted By", "Department",
                    "Hiring Manager", "Recruiter", "Applied", "In Pipeline", "Rejected", "Hired", "Posted"];
    const rows = (data || []).map((r) => [
      r.role, r.client, r.job_status, r.posted_by, r.department, r.hiring_manager,
      r.recruiter, r.candidates, r.in_pipeline, r.rejected, r.hired, r.date_created,
    ]);
    const csv = [header, ...rows]
      .map((row) => row.map((v) => `"${String(v ?? "").replace(/"/g, '""')}"`).join(","))
      .join("\r\n");
    const blob = new Blob([csv], { type: "text/csv;charset=utf-8;" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = "requirements-report.csv";
    a.click();
    URL.revokeObjectURL(url);
  }

  const totals = (data || []).reduce(
    (acc, r) => ({
      candidates: acc.candidates + r.candidates,
      hired: acc.hired + r.hired,
      rejected: acc.rejected + r.rejected,
    }),
    { candidates: 0, hired: 0, rejected: 0 },
  );

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text flex items-center gap-2">
            <FileText className="w-5 h-5 text-indigo-500" />
            Requirements Report
          </h1>
          <p className="text-xs text-text-muted mt-0.5">
            Every requirement, who posted it, who owns it, and how it's going.
            {data && ` ${data.length} requirement(s) · ${totals.candidates} applied · ${totals.hired} hired · ${totals.rejected} rejected.`}
          </p>
        </div>
        <Button variant="outline" icon={Download} onClick={exportCsv} disabled={!data?.length}>
          Export CSV
        </Button>
      </div>

      {loading && <CardSkeleton />}
      {error && <ErrorBox err={error} />}
      {data && (
        <DataTable
          data={data}
          columns={columns}
          emptyMessage="No requirements posted yet."
          pageSize={15}
        />
      )}
    </div>
  );
}
