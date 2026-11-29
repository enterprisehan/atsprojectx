import { useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";

// A fixed list, not free text — see the matching comment in
// RequirementForm.jsx. A staff account's department is compared exactly
// against a requisition's, so an unlisted spelling would silently fail to
// match anything and fall back to "everyone" instead of erroring.
const DEPARTMENTS = ["Engineering", "Annotation", "Corporate"];

// Small and single-purpose on purpose: department is the only field staff
// accounts can be edited on today (name/email/role have no edit path yet),
// so this is a lightweight PATCH dialog rather than a full "edit user" form.
export default function EditDepartmentModal({ user, onClose }) {
  const toast = useToast();
  const [department, setDepartment] = useState(user.department || "");
  const [loading, setLoading] = useState(false);

  async function onSubmit(e) {
    e.preventDefault();
    setLoading(true);
    try {
      await api.patch(`/users/staff/${user.id}`, { department: department.trim() || null });
      toast("Department updated");
      emit(EVT.USERS);
      onClose();
    } catch (err) { toast(err.message, "err"); setLoading(false); }
  }

  return (
    <Modal
      title={`Set department — ${user.name}`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Save</SubmitButton>
        </>
      }
    >
      <div className="field">
        <label>Department</label>
        <select value={department} onChange={(e) => setDepartment(e.target.value)}>
          <option value="">— Unassigned —</option>
          {DEPARTMENTS.map((d) => <option key={d} value={d}>{d}</option>)}
        </select>
      </div>
      {/* Users rows are Auth Service StaffResponse: userType, canonical uppercase. */}
      {user.userType === "HIRING_MANAGER" && (
        <p className="muted" style={{ fontSize: 12.5 }}>
          Used to narrow the "Assign hiring manager" picker on requisitions in this department.
        </p>
      )}
    </Modal>
  );
}
