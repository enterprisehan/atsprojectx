import { useEffect, useState } from "react";
import { api, toUserOptions } from "../lib/api.js";
import { Modal } from "../components/ui/Modal.jsx";

export default function BulkAssignModal({ count, onClose, onAssign }) {
  const [opts, setOpts] = useState([]);
  useEffect(() => {
    api.get("/users/recruiter-options").then((r) => setOpts(toUserOptions(r).options)).catch(() => {});
  }, []);

  function onSubmit(e) {
    e.preventDefault();
    onClose();
    onAssign(e.target.rec.value);
  }

  return (
    <Modal
      title={`Assign ${count} candidate(s)`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>Cancel</button>
          <button className="btn btn-primary">Assign</button>
        </>
      }
    >
      <div className="field">
        <label>Recruiter</label>
        <select name="rec" required>{opts.map((o) => <option key={o.username}>{o.name}</option>)}</select>
      </div>
    </Modal>
  );
}
