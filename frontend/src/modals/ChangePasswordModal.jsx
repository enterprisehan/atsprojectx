import { useState } from "react";
import { api } from "../lib/api.js";
import { useToast } from "../state/ToastContext.jsx";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";

export default function ChangePasswordModal({ onClose }) {
  const toast = useToast();
  const [loading, setLoading] = useState(false);

  async function onSubmit(e) {
    e.preventDefault();
    const f = Object.fromEntries(new FormData(e.target));
    if (f.newPassword !== f.confirmPassword) { toast("New passwords do not match", "err"); return; }
    setLoading(true);
    try {
      // ChangePasswordRequest is exactly { oldPassword, newPassword, confirmPassword };
      // Auth Service identifies the account from the session, not the body.
      const res = await api.post("/auth/change_password", {
        oldPassword: f.oldPassword,
        newPassword: f.newPassword,
        confirmPassword: f.confirmPassword,
      });
      toast(res?.message || "Password updated");
      onClose();
    } catch (err) {
      toast(err.message, "err");
      setLoading(false);
    }
  }

  return (
    <Modal
      title="Change Password"
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <SubmitButton loading={loading}>Update password</SubmitButton>
        </>
      }
    >
      <div className="field"><label>Current password</label><input name="oldPassword" type="password" required /></div>
      <div className="field"><label>New password</label><input name="newPassword" type="password" required minLength={6} /></div>
      <div className="field"><label>Confirm new password</label><input name="confirmPassword" type="password" required /></div>
    </Modal>
  );
}
