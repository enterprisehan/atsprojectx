import { useState } from "react";
import { api } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { Field, SubmitButton } from "../components/ui/form.jsx";

export default function RoleEditModal({ role, modules, onClose }) {
  const auth = useAuth();
  const toast = useToast();
  const edit = !!role;
  // Auth Service's RoleResponse: { name, label, description, modules, admin, builtin, active, permissions }.
  const r = role || { name: "", label: "", description: "", modules: [], admin: false, builtin: false };

  const [label, setLabel] = useState(r.label);
  const [name, setName] = useState("");
  const [description, setDescription] = useState(r.description || "");
  const [enabled, setEnabled] = useState(() => new Set(r.modules));
  const [isAdmin, setIsAdmin] = useState(!!r.admin);
  const [loading, setLoading] = useState(false);

  const adminLocked = r.builtin && r.admin; // built-in admin roles keep admin
  const onCount = isAdmin ? modules.length : enabled.size;

  function toggleModule(key, on) {
    if (isAdmin) return;
    setEnabled((prev) => { const n = new Set(prev); on ? n.add(key) : n.delete(key); return n; });
  }
  function toggleAll(on) {
    if (isAdmin) return;
    setEnabled(on ? new Set(modules.map((m) => m.key)) : new Set());
  }

  async function onSubmit(e) {
    e.preventDefault();
    setLoading(true);
    const payload = {
      label, description,
      modules: isAdmin ? modules.map((m) => m.key) : [...enabled],
      // RoleUpsertRequest binds `admin` (an unknown `is_admin` would be ignored).
      admin: isAdmin,
    };
    if (!edit) payload.name = name;
    try {
      if (edit) await api.put(`/roles/${r.name}`, payload);
      else await api.post("/roles", payload);
      toast(edit ? "Role updated" : "Role created");
      // If I edited my own role, refresh /users/me so my sidebar updates live.
      if (edit && r.name === auth.role) await auth.refreshMe();
      emit(EVT.ROLES);
      onClose();
    } catch (err) { toast(err.message, "err"); setLoading(false); }
  }

  return (
    <Modal
      title={edit ? "Edit Role" : "Create Role"}
      subtitle="Permissions decide which modules appear in the sidebar"
      onClose={onClose}
      large
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>{edit ? "Save Changes" : "Create Role"}</SubmitButton>
        </>
      }
    >
      <div className="grid-2">
        {edit ? (
          <div className="field"><label>Role name</label><input value={r.name} disabled /></div>
        ) : (
          <Field name="name" label="Role name (unique)" required value={name} onChange={(e) => setName(e.target.value)} />
        )}
        <Field name="label" label="Display label" required value={label} onChange={(e) => setLabel(e.target.value)} />
      </div>
      <div className="field"><label>Description</label><textarea value={description} onChange={(e) => setDescription(e.target.value)} /></div>

      <div style={{ display: "flex", alignItems: "center", margin: "8px 0 10px" }}>
        <strong style={{ fontSize: 12, textTransform: "uppercase", letterSpacing: ".03em" }}>Enabled Modules</strong>
        <div className="spacer" />
        <span className="muted" style={{ fontSize: 12, marginRight: 10 }}>{onCount} of {modules.length}</span>
        <label style={{ display: "inline-flex", alignItems: "center", gap: 6, fontSize: 12.5, fontWeight: 600, cursor: "pointer" }}>
          <input type="checkbox" style={{ width: "auto" }} checked={onCount === modules.length} onChange={(e) => toggleAll(e.target.checked)} /> ALL
        </label>
      </div>
      <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
        {modules.map((m) => (
          <label key={m.key} className="card" style={{ padding: "12px 14px", display: "flex", alignItems: "center", gap: 11, cursor: "pointer" }}>
            <input type="checkbox" style={{ width: "auto" }} disabled={isAdmin}
              checked={isAdmin || enabled.has(m.key)} onChange={(e) => toggleModule(m.key, e.target.checked)} />
            <div style={{ flex: 1 }}>
              <div className="cell-strong" style={{ fontSize: 13 }}>{m.label}</div>
              <div className="cell-sub">{m.description || ""}</div>
            </div>
          </label>
        ))}
      </div>
      <label className="card" style={{ padding: "12px 14px", display: "flex", alignItems: "center", gap: 11, marginTop: 12, cursor: "pointer" }}>
        <input type="checkbox" style={{ width: "auto" }} checked={isAdmin} disabled={adminLocked} onChange={(e) => setIsAdmin(e.target.checked)} />
        <div>
          <div className="cell-strong" style={{ fontSize: 13 }}>Full admin access</div>
          <div className="cell-sub">Grants every permission + all modules (overrides selection)</div>
        </div>
      </label>
    </Modal>
  );
}
