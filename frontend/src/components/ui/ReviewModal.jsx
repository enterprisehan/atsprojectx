import { Fragment } from "react";

// A last-look dialog for the two forms that CREATE something — posting a
// requirement and adding a candidate.
//
// Both are long forms whose sections scroll off screen, so by the time the
// submit button is reached the top of the form is a memory. Neither record is
// trivially undoable either: a posted requisition is immediately visible on the
// public career portal, and a candidate carries an email address that the
// duplicate check keys on. Showing the values back, in the order they will be
// stored, turns "did I pick Contract or Full-time?" into something the user can
// answer without scrolling back up.
//
// Deliberately NOT shown when editing. An edit is a correction to a record that
// already exists and whose current state is on screen; a confirm step there is
// friction with nothing to catch.
export default function ReviewModal({
  title,
  intro,
  rows,
  warnings = [],
  confirmLabel = "Confirm",
  onConfirm,
  onClose,
  loading = false,
}) {
  // Blank fields are dropped rather than rendered as "—": this dialog exists to
  // let someone check what WILL be saved, and a wall of dashes buries it.
  const shown = rows.filter((r) => r && String(r.value ?? "").trim() !== "");

  return (
    <div className="modal modal-lg">
      <div className="modal-head">
        <div>
          <h3>{title}</h3>
          {intro && (
            <div className="muted" style={{ fontSize: 11, textTransform: "uppercase", letterSpacing: ".03em" }}>
              {intro}
            </div>
          )}
        </div>
        <div className="spacer" />
        <button type="button" className="btn btn-sm btn-ghost" onClick={onClose} disabled={loading}>✕</button>
      </div>
      <div className="modal-body">
        {warnings.map((w, i) => (
          <div className="notice-bar warn" key={i} style={{ marginBottom: 12 }}>{w}</div>
        ))}
        {/* dt/dd emitted as direct children, not wrapped in a div per pair:
            .review-kv is a two-column grid, and a wrapper would collapse each
            pair into a single cell. */}
        <dl className="review-kv">
          {shown.map((r) => (
            <Fragment key={r.label}>
              <dt>{r.label}</dt>
              <dd>{r.value}</dd>
            </Fragment>
          ))}
        </dl>
      </div>
      <div className="modal-foot">
        <button className="btn" type="button" onClick={onClose} disabled={loading}>
          Go back and edit
        </button>
        <button className="btn btn-primary" type="button" onClick={onConfirm} disabled={loading}>
          {loading ? "Saving…" : confirmLabel}
        </button>
      </div>
    </div>
  );
}
