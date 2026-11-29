import { useEffect, useState } from "react";
import { api, unwrap } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { Field, SubmitButton } from "../components/ui/form.jsx";

// A fixed list, not free text — see the matching comment in
// RequirementForm.jsx. Only meaningful for recruiter/hiring_manager
// accounts, but shown regardless since the role is picked in this same form.
const DEPARTMENTS = ["Engineering", "Annotation", "Corporate"];

export default function AddUserModal({ onClose }) {
  const toast = useToast();
  const [roles, setRoles] = useState([]);
  const [loading, setLoading] = useState(false);

  useEffect(() => {
    // GET /roles is a bare RoleResponse[] from Auth Service.
    api.get("/roles").then((r) => setRoles((unwrap(r) || []).filter((x) => x.name !== "candidate"))).catch(() => {});
  }, []);

  async function onSubmit(e) {
    e.preventDefault();
    setLoading(true);
    const f = Object.fromEntries(new FormData(e.target));
    // CreateStaffRequest: { username, name, email, userType, password, department }.
    const payload = {
      name: f.name,
      username: f.username,
      email: f.email,
      userType: f.userType,
      password: f.password,
      department: f.department || null,
    };
    try {
      await api.post("/users/staff", payload);
      toast("User created");
      emit(EVT.USERS);
      onClose();
    } catch (err) { toast(err.message, "err"); setLoading(false); }
  }

  return (
    <Modal
      title="Add User"
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Create user</SubmitButton>
        </>
      }
    >
      <div className="grid-2">
        <Field name="name" label="Full name" required />
        <Field name="username" label="Username" required />
        <Field name="email" label="Email" required />
        <div className="field">
          <label>Role</label>
          <select name="userType">{roles.map((r) => <option key={r.name} value={r.name}>{r.label}</option>)}</select>
        </div>
        <Field name="password" label="Initial password" required />
        <div className="field">
          <label>Department</label>
          <select name="department" defaultValue="">
            <option value="">— Unassigned —</option>
            {DEPARTMENTS.map((d) => <option key={d} value={d}>{d}</option>)}
          </select>
        </div>
      </div>
      <p className="muted" style={{ fontSize: 12 }}>
        The user signs in at the login screen with these credentials (role detected automatically).
      </p>
    </Modal>
  );
}
