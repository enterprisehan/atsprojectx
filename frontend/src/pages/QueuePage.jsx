import { useState, useMemo, useEffect } from "react";
import { useParams, useNavigate } from "react-router-dom";
import { ArrowLeft, Zap } from "lucide-react";
import { api } from "../lib/api.js";
import { applicationStatusLabel } from "../lib/constants.js";
import { useAsync } from "../hooks/useAsync.js";
import { useRefresh, EVT } from "../lib/events.js";
import { useModal } from "../state/ModalContext.jsx";
import StatusModal from "../modals/StatusModal.jsx";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";

export default function QueuePage() {
  const { key } = useParams();
  const navigate = useNavigate();
  const { openModal } = useModal();
  const [page, setPage] = useState(1);

  const isInterviewQueue =
    key === "interviews_assigned" || key === "interview_scheduling" || key === "feedback_pending";

  useEffect(() => {
    if (key === "feedback_pending") {
      navigate("/my-interviews?feedback=pending", { replace: true });
    } else if (key === "interviews_assigned" || key === "interview_scheduling") {
      navigate("/my-interviews", { replace: true });
    }
  }, [key, navigate]);

  const { data, loading, error, reload } = useAsync(
    // Queues live in Application Service: each row is an application (it owns
    // status) carrying its candidate's display fields.
    () => {
      if (isInterviewQueue) return Promise.resolve({ items: [] });
      return api.get(`/applications/queues/${key}?page=${page}&size=20`).then((r) => r.data);
    },
    [key, page, isInterviewQueue]
  );
  useRefresh(EVT.CANDIDATES, reload);

  const [lastKey, setLastKey] = useState(key);
  if (lastKey !== key) {
    setLastKey(key);
    setPage(1);
  }

  const items = data?.items || [];

  const columns = useMemo(
    () => [
      {
        accessorKey: "name",
        header: "Name",
        cell: ({ row }) => <span className="font-bold text-xs text-text">{row.original.name}</span>,
      },
      {
        accessorKey: "position",
        header: "Position",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.position || "—"}</span>,
      },
      {
        accessorKey: "client",
        header: "Client",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.client || "—"}</span>,
      },
      {
        accessorKey: "status",
        header: "Status",
        cell: ({ row }) => <StatusBadge text={applicationStatusLabel(row.original.status)} />,
      },
      {
        accessorKey: "recruiter",
        header: "Recruiter",
        cell: ({ row }) => <span className="text-xs text-text-faint">{row.original.recruiter || row.original.management || "—"}</span>,
      },
      {
        id: "action",
        header: "Action",
        cell: ({ row }) => (
          <Button
            variant="primary"
            size="sm"
            icon={Zap}
            onClick={() => openModal((close) => (
              <StatusModal
                candidate={{ ...row.original, status: applicationStatusLabel(row.original.status) }}
                onClose={close}
              />
            ))}
          >
            Act
          </Button>
        ),
      },
    ],
    [openModal]
  );

  return (
    <div className="space-y-4">
      <div className="flex items-center justify-between">
        <div>
          <h1 className="text-xl font-bold text-text">Work Queue</h1>
          <p className="text-xs text-text-muted mt-0.5">Actionable candidate review pipeline.</p>
        </div>
        <Button variant="outline" icon={ArrowLeft} onClick={() => navigate("/dashboard")}>
          Back to Dashboard
        </Button>
      </div>

      {error ? (
        <ErrorBox err={error} />
      ) : (
        <DataTable
          data={items}
          columns={columns}
          loading={loading}
          emptyMessage="Nothing in this queue."
          pageSize={20}
          pageIndex={data?.page}
          pageCount={data?.pages}
          onPageChange={(p) => setPage(p)}
          totalItems={data?.total}
        />
      )}
    </div>
  );
}
