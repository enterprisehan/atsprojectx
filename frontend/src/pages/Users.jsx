import { useCallback, useEffect, useMemo, useState } from "react";
import { UserPlus, ArrowLeftRight, Pencil } from "lucide-react";
import { api, unwrap } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useRefresh, EVT } from "../lib/events.js";
import { PERM } from "../lib/constants.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { DataTable } from "../components/ui/DataTable.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import AddUserModal from "../modals/AddUserModal.jsx";
import TransferModal from "../modals/TransferModal.jsx";
import EditDepartmentModal from "../modals/EditDepartmentModal.jsx";

const PAGE_SIZE = 10;

export default function Users() {
  const auth = useAuth();
  const { openModal } = useModal();
  const [page, setPage] = useState(1);
  const [state, setState] = useState({ loading: true, data: null, error: null });

  const load = useCallback(async () => {
    setState((s) => ({ ...s, loading: true }));
    try {
      // Auth Service returns PagedResponse<StaffResponse> bare:
      // { items, total, page (1-based), size, pages }.
      const r = await api.get(`/users/staff?page=${page}&size=${PAGE_SIZE}`);
      setState({ loading: false, data: unwrap(r), error: null });
    } catch (error) {
      setState({ loading: false, data: null, error });
    }
  }, [page]);

  useEffect(() => {
    load();
  }, [load]);
  useRefresh(EVT.USERS, load);

  const canTransfer = auth.has(PERM.C_EDIT);
  const { loading, data, error } = state;
  const items = useMemo(() => {
    return (data?.items || []).filter(
      (u) =>
        (u.userType || "").toUpperCase() !== "CANDIDATE" &&
        (u.roleLabel || "").toLowerCase() !== "candidate"
    );
  }, [data?.items]);

  const columns = useMemo(
    () => [
      {
        accessorKey: "name",
        header: "Name",
        cell: ({ row }) => <span className="font-bold text-xs text-text">{row.original.name}</span>,
      },
      {
        accessorKey: "username",
        header: "Username",
        cell: ({ row }) => <span className="text-xs text-text-muted">@{row.original.username}</span>,
      },
      {
        accessorKey: "email",
        header: "Email",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.email}</span>,
      },
      {
        accessorKey: "roleLabel",
        header: "Role",
        cell: ({ row }) => <StatusBadge text={row.original.roleLabel} color="violet" />,
      },
      {
        accessorKey: "department",
        header: "Department",
        cell: ({ row }) => <span className="text-xs text-text-muted">{row.original.department || "—"}</span>,
      },
      {
        accessorKey: "active",
        header: "Status",
        cell: ({ row }) =>
          row.original.active ? (
            <StatusBadge text="Active" color="green" />
          ) : (
            <StatusBadge text="Inactive" color="red" />
          ),
      },
      {
        id: "actions",
        header: "Actions",
        cell: ({ row }) => (
          <button
            className="w-7 h-7 rounded-lg border border-border bg-surface text-text-muted hover:text-indigo-600 hover:border-indigo-500 hover:bg-indigo-50 dark:hover:bg-indigo-950 flex items-center justify-center transition-colors"
            title="Set department"
            onClick={() => openModal((c) => <EditDepartmentModal user={row.original} onClose={c} />)}
          >
            <Pencil className="w-3.5 h-3.5" />
          </button>
        ),
      },
    ],
    []
  );

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text">Users &amp; Roles</h1>
          <p className="text-xs text-text-muted mt-0.5">Manage recruiter accounts, system permissions, and transfers.</p>
        </div>
        <div className="flex items-center gap-2">
          {canTransfer && (
            <Button
              variant="outline"
              icon={ArrowLeftRight}
              onClick={() => openModal((c) => <TransferModal onClose={c} />)}
            >
              Transfer Candidates
            </Button>
          )}
          <Button
            variant="primary"
            icon={UserPlus}
            onClick={() => openModal((c) => <AddUserModal onClose={c} />)}
          >
            Add User
          </Button>
        </div>
      </div>

      {error ? (
        <ErrorBox err={error} />
      ) : (
        <DataTable
          data={items}
          columns={columns}
          loading={loading}
          emptyMessage="No users found."
          pageSize={PAGE_SIZE}
          pageIndex={data?.page}
          pageCount={data?.pages}
          onPageChange={(p) => setPage(p)}
          totalItems={data?.total}
        />
      )}
    </div>
  );
}
