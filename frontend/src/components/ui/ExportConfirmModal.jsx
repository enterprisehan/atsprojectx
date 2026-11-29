import { useState } from "react";

// Confirm what a CSV export will contain, before the file is generated.
//
// Two shapes, because the two cases genuinely differ in what can be shown:
//
//   rows given   a tick-box selection. Every candidate is listed and can be
//                dropped here, so the last chance to fix "I ticked one too
//                many" is before the file exists rather than after opening it.
//   rows null    a filtered or unfiltered export. The rows are not loaded —
//                the table holds one page — so there is nothing to list or
//                remove; what is shown is the count and the filters that
//                produced it. Offering a removable list here would be a
//                promise the page cannot keep.
export default function ExportConfirmModal({
  rows,
  total,
  filterSummary = [],
  onConfirm,
  onClose,
}) {
  // Removal is tracked as a keep-set rather than by mutating `rows`, so the
  // original order is preserved and a mis-click could be made undoable later
  // without restructuring anything.
  const [keep, setKeep] = useState(() => new Set((rows || []).map((r) => r.id)));
  // Find-in-list. This narrows what is DISPLAYED so a row can be located in a
  // long selection; it deliberately does not narrow the export. Treating it as
  // a filter would mean typing a name and pressing Export silently dropped
  // everyone else — the opposite of what a search box implies.
  const [find, setFind] = useState("");
  const picking = Array.isArray(rows);
  const kept = picking ? rows.filter((r) => keep.has(r.id)) : [];
  const removed = picking ? rows.length - kept.length : 0;
  const count = picking ? kept.length : total;

  const needle = find.trim().toLowerCase();
  const matches = (r) => !needle || [r.name, r.email, r.status, r.position]
    .some((v) => String(v || "").toLowerCase().includes(needle));
  const visible = kept.filter(matches);
  const hidden = kept.length - visible.length;

  const drop = (ids) => setKeep((prev) => {
    const n = new Set(prev);
    ids.forEach((id) => n.delete(id));
    return n;
  });

  return (
    <div className="modal modal-lg">
      <div className="modal-head">
        <div>
          <h3>{picking ? "Export these candidates?" : "Export this list?"}</h3>
          <div className="muted" style={{ fontSize: 11, textTransform: "uppercase", letterSpacing: ".03em" }}>
            {count} row{count === 1 ? "" : "s"} will be written to the CSV
          </div>
        </div>
        <div className="spacer" />
        <button type="button" className="btn btn-sm btn-ghost" onClick={onClose}>✕</button>
      </div>

      <div className="modal-body">
        {filterSummary.length > 0 && (
          <div className="notice-bar" style={{ marginBottom: 12 }}>
            Filters applied: {filterSummary.join(" · ")}
          </div>
        )}

        {!picking ? (
          <p className="muted">
            {total} candidate{total === 1 ? "" : "s"} match{total === 1 ? "es" : ""} what the table is
            showing. To choose individually instead, tick the rows you want and export again.
          </p>
        ) : count === 0 ? (
          <div className="notice-bar warn">
            Every candidate has been removed — there is nothing left to export.
          </div>
        ) : (
          <>
            {removed > 0 && (
              <div className="notice-bar warn" style={{ marginBottom: 12 }}>
                {removed} removed from this export. They stay in the ATS — this only
                changes what the file contains.
              </div>
            )}

            <div className="export-find">
              <div className="search">
                <span className="ico">⌕</span>
                <input
                  value={find}
                  placeholder="Find in this list — name, email, status…"
                  onChange={(e) => setFind(e.target.value)}
                />
              </div>
              {needle && visible.length > 0 && (
                <button type="button" className="btn btn-sm btn-danger"
                  onClick={() => drop(visible.map((r) => r.id))}>
                  Remove {visible.length} matching
                </button>
              )}
              {needle && (
                <button type="button" className="btn btn-sm btn-ghost" onClick={() => setFind("")}>
                  Clear
                </button>
              )}
            </div>

            {/* Says outright that searching does not shrink the export. A box
                labelled "find" that also silently filtered the file would be
                the single most expensive misunderstanding available here. */}
            {hidden > 0 && (
              <p className="hint" style={{ margin: "0 0 8px" }}>
                Showing {visible.length} of {kept.length}. Searching only helps you find rows
                to remove — all {kept.length} will still be exported.
              </p>
            )}

            {visible.length === 0 ? (
              <div className="notice-bar">Nobody in this list matches “{find.trim()}”.</div>
            ) : (
              <div className="export-list">
                {visible.map((r) => (
                  <div className="export-row" key={r.id}>
                    <div>
                      <strong>{r.name}</strong>
                      <div className="cell-sub">
                        {[r.email, r.experience ? `${r.experience} yrs` : "", r.status]
                          .filter(Boolean).join(" · ")}
                      </div>
                    </div>
                    <div className="spacer" />
                    <button
                      type="button"
                      className="icon-btn"
                      title={`Remove ${r.name} from this export`}
                      aria-label={`Remove ${r.name} from this export`}
                      onClick={() => drop([r.id])}
                    >✕</button>
                  </div>
                ))}
              </div>
            )}
          </>
        )}
      </div>

      <div className="modal-foot">
        <button className="btn" type="button" onClick={onClose}>Cancel</button>
        <button
          className="btn btn-primary"
          type="button"
          disabled={count === 0}
          onClick={() => onConfirm(picking ? kept.map((r) => r.id) : null)}
        >
          Export {count} candidate{count === 1 ? "" : "s"}
        </button>
      </div>
    </div>
  );
}
