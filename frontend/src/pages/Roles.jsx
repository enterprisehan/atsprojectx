import React from "react";
import { ShieldCheck, Plus, Edit3, Trash2, Package, Key } from "lucide-react";
import { api, unwrap } from "../lib/api.js";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { useAsync } from "../hooks/useAsync.js";
import { useRefresh, EVT } from "../lib/events.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import { ConfirmModal } from "../components/ui/Modal.jsx";
import RoleEditModal from "../modals/RoleEditModal.jsx";

export default function Roles() {
  const { openModal } = useModal();
  const toast = useToast();
  const { data, loading, error, reload } = useAsync(async () => {
    const [roles, modules] = await Promise.all([
      // Auth Service returns both as bare JSON arrays (RoleResponse /
      // ModuleResponse), not in the { status, data } envelope.
      api.get("/roles").then((r) => unwrap(r) || []),
      api.get("/roles/modules").then((r) => unwrap(r) || []),
    ]);
    return { roles, modules };
  }, []);
  useRefresh(EVT.ROLES, reload);

  if (loading) {
    return (
      <div className="space-y-4">
        <div className="flex items-center justify-between">
          <div className="h-6 w-32 bg-surface-2 rounded animate-pulse" />
          <div className="h-9 w-28 bg-surface-2 rounded-lg animate-pulse" />
        </div>
        <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
          {Array.from({ length: 6 }).map((_, i) => (
            <CardSkeleton key={i} />
          ))}
        </div>
      </div>
    );
  }

  if (error) return <ErrorBox err={error} />;
  const { roles, modules } = data;

  function del(name) {
    openModal((close) => (
      <ConfirmModal
        title={`Delete role "${name}"?`}
        message="Users with this role will lose access until reassigned."
        onClose={close}
        onConfirm={async () => {
          try {
            await api.del(`/roles/${name}`);
            toast("Role deleted");
            close();
            reload();
          } catch (err) {
            toast(err.message, "err");
          }
        }}
      />
    ));
  }

  return (
    <div className="space-y-4">
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text">Roles &amp; Permissions</h1>
          <p className="text-xs text-text-muted mt-0.5">Enabled modules decide what navigation items appear in the sidebar.</p>
        </div>
        <Button
          variant="primary"
          icon={Plus}
          onClick={() => openModal((c) => <RoleEditModal role={null} modules={modules} onClose={c} />)}
        >
          Create Role
        </Button>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4">
        {roles.map((r) => (
          <div key={r.name} className="p-5 rounded-xl border border-border bg-surface shadow-sm flex flex-col justify-between space-y-4 hover:border-border-strong transition-all duration-150">
            <div>
              <div className="flex items-center gap-2 flex-wrap mb-2">
                <span className="font-bold text-base text-text flex items-center gap-1.5">
                  <ShieldCheck className="w-4 h-4 text-indigo-500" />
                  {r.label}
                </span>
                {r.admin && <StatusBadge text="Admin" color="violet" />}
                {r.builtin ? <StatusBadge text="Built-in" color="gray" /> : <StatusBadge text="Custom" color="blue" />}
              </div>
              <div className="text-xs text-text-muted min-h-[32px] line-clamp-2">
                {r.description || "No description provided."}
              </div>
            </div>

            <div className="space-y-3 pt-3 border-t border-border/50">
              <div className="text-xs text-text-faint flex items-center gap-3">
                <span className="flex items-center gap-1">
                  <Package className="w-3.5 h-3.5 text-indigo-500" />
                  <strong>{r.modules.length}</strong> of {modules.length} modules
                </span>
                <span className="flex items-center gap-1">
                  <Key className="w-3.5 h-3.5 text-violet-500" />
                  <strong>{r.permissions.length}</strong> permissions
                </span>
              </div>
              <div className="flex items-center gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  icon={Edit3}
                  onClick={() => openModal((c) => <RoleEditModal role={r} modules={modules} onClose={c} />)}
                >
                  Edit
                </Button>
                {!r.builtin && (
                  <Button
                    variant="danger"
                    size="sm"
                    icon={Trash2}
                    onClick={() => del(r.name)}
                  >
                    Delete
                  </Button>
                )}
              </div>
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}
