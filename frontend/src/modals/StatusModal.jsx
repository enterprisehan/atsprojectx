import { useState } from "react";
import { api, toUserOptions, unwrap } from "../lib/api.js";
import { useAsync } from "../hooks/useAsync.js";
import { useToast } from "../state/ToastContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import { Badge, CenterLoad, ErrorBox } from "../components/ui/primitives.jsx";
import { statusColor } from "../lib/constants.js";

const ACCENT = {
  green: { fg: "var(--success)", soft: "var(--success-soft)" },
  red: { fg: "var(--danger)", soft: "var(--danger-soft)" },
  amber: { fg: "var(--warning)", soft: "var(--warning-soft)" },
  blue: { fg: "var(--info)", soft: "var(--info-soft)" },
  violet: { fg: "var(--violet)", soft: "var(--violet-soft)" },
  gray: { fg: "var(--text-muted)", soft: "var(--surface-2)" },
};

const accentFor = (target) => ACCENT[statusColor(target)] || ACCENT.gray;

export default function StatusModal({ candidate: c, onClose }) {
  const toast = useToast();
  const [loading, setLoading] = useState(false);
  const [picked, setPicked] = useState(null);
  const [confirming, setConfirming] = useState(false);

  /*
   * Application Service is the authoritative owner of pipeline state.
   * Candidate Service owns candidate identity/profile only.
   *
   * A candidate row may not contain applicationId, so resolve the
   * application through candidateId + jobId when necessary.
   */
  const existingApplicationId = c.application_id || c.applicationId;
  const candidateId = c.candidate_id || c.candidateId || c.id;
  const jobId = c.job_id || c.jobId;

  const {
    data: application,
    loading: loadingApplication,
    error: applicationError,
  } = useAsync(
    () => {
      if (existingApplicationId) {
        return Promise.resolve({ id: existingApplicationId });
      }

      if (!candidateId || !jobId) {
        return Promise.resolve(null);
      }

      return api
        .get(`/applications/by-candidate/${candidateId}/job/${jobId}`)
        .then(unwrap);
    },
    [existingApplicationId, candidateId, jobId],
  );

  const applicationId = existingApplicationId || application?.id;

  const {
    data: actions,
    loading: loadingActions,
    error: actionsError,
  } = useAsync(
    () =>
      applicationId
        ? api
          .get(`/applications/${applicationId}/actions`)
          .then((r) => unwrap(r) ?? [])
        : Promise.resolve([]),
    [applicationId],
  );

  const { data: job } = useAsync(
    () =>
      jobId
        ? api.get(`/jobs/${jobId}`).then(unwrap)
        : Promise.resolve(null),
    [jobId],
  );

  // Job Service's JobResponse carries hiringManagerUserId; `hiring_manager`
  // (a display name) was the legacy API's field. The picker options resolve
  // the id to a name, so they are loaded whenever the job is.
  const hmUserId = job?.hiringManagerUserId ?? null;

  const { data: hmOptions } = useAsync(
    () =>
      job
        ? api
          .get(
            `/users/hiring-manager-options${job.department
              ? `?department=${encodeURIComponent(job.department)}`
              : ""
            }`,
          )
          .then(toUserOptions)
        : Promise.resolve(null),
    [job?.id, job?.department],
  );

  const assignedHiringManager = job?.hiring_manager
    || (hmUserId != null
      ? hmOptions?.options?.find((o) => String(o.id) === String(hmUserId))?.name || `User #${hmUserId}`
      : null);

  const pickedAccent = picked ? accentFor(picked.target) : null;

  function hiringManagerNote() {
    if (assignedHiringManager) return assignedHiringManager;

    const names = hmOptions?.options?.map((o) => o.name) || [];

    if (!names.length) return "Unassigned";

    const scope =
      hmOptions?.matched_department && job?.department
        ? `${job.department} `
        : "";

    return `Unassigned — eligible ${scope}hiring manager${names.length > 1 ? "s" : ""
      }: ${names.join(", ")}`;
  }

  async function onSubmit(e) {
    e.preventDefault();

    if (!applicationId || !picked) {
      if (!applicationId) {
        toast(
          "This candidate is not linked to an application for this job",
          "err",
        );
      }
      return;
    }

    const reason = new FormData(e.target).get("comments") || "";

    if (picked.reasonRequired && !reason.trim()) {
      toast("A reason is required for this action", "err");
      return;
    }

    /*
     * First click only opens the confirmation panel.
     * The actual pipeline transition happens after explicit confirmation.
     */
    if (!confirming) {
      setConfirming(true);
      return;
    }

    setLoading(true);

    try {
      await api.patch(`/applications/${applicationId}/status`, {
        action: picked.action,
        reason,
      });

      toast(`${picked.label} — done`);

      emit(EVT.CANDIDATES);

      onClose();
    } catch (err) {
      toast(err.message, "err");
      setLoading(false);
    }
  }

  function pick(a) {
    setPicked(a);
    setConfirming(false);
  }

  /*
   * The backend currently returns:
   *   action
   *   target
   *   permission
   *   reasonRequired
   *
   * Keep the frontend display model local so the UI remains readable.
   */
  function displayLabel(action) {
    return action
      .split(".")
      .pop()
      .replaceAll("_", " ")
      .replace(/\b\w/g, (letter) => letter.toUpperCase());
  }

  function displayDescription(action, target) {
    return `Move application to ${target.replaceAll("_", " ")}`;
  }

  const actionsLoading = loadingApplication || loadingActions;
  const error = applicationError || actionsError;

  return (
    <Modal
      title={`Move ${c.name}`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" onClick={onClose}>
            Cancel
          </button>

          {confirming && (
            <button
              type="button"
              className="btn"
              disabled={loading}
              onClick={() => setConfirming(false)}
            >
              ← Change action
            </button>
          )}

          <SubmitButton
            loading={loading}
            disabled={loading || !picked}
            className="btn"
            style={
              pickedAccent
                ? {
                  background: pickedAccent.fg,
                  borderColor: pickedAccent.fg,
                  color: "#fff",
                  boxShadow: "none",
                }
                : undefined
            }
          >
            {!picked
              ? "Select an action"
              : confirming
                ? `Confirm — ${picked.label}`
                : picked.label}
          </SubmitButton>
        </>
      }
    >
      <div
        style={{
          display: "flex",
          alignItems: "center",
          justifyContent: "space-between",
          flexWrap: "wrap",
          gap: "8px 16px",
          padding: "12px 14px",
          marginBottom: 18,
          background: "var(--surface-2)",
          border: "1px solid var(--border)",
          borderRadius: "var(--radius-sm)",
        }}
      >
        <div style={{ display: "flex", alignItems: "center", gap: 8 }}>
          <span className="muted" style={{ fontSize: 12.5 }}>
            Current stage
          </span>

          <Badge text={c.status} />
        </div>

        {job && (
          <div style={{ fontSize: 12.5, textAlign: "right" }}>
            <div style={{ fontWeight: 620 }}>
              {job.role || job.title || "Requisition"}
              {job.department ? ` · ${job.department}` : ""}
            </div>

            <div className="muted">
              Hiring manager:{" "}
              <span
                style={{
                  color: "var(--text)",
                  fontWeight: 600,
                }}
              >
                {hiringManagerNote()}
              </span>
            </div>
          </div>
        )}
      </div>

      {actionsLoading && <CenterLoad />}

      {error && <ErrorBox err={error} />}

      {!loading && !applicationId && (
        <ErrorBox
          err={{
            message:
              "This candidate is not linked to an application for this job. Pipeline actions are managed by Application Service.",
          }}
        />
      )}

      {actions && actions.length === 0 && applicationId && (
        <p className="muted">
          There are no actions available to you for a candidate at this stage.
        </p>
      )}

      {actions && actions.length > 0 && (
        <div className="field">
          <label>Action</label>

          <div style={{ display: "grid", gap: 8 }}>
            {actions.map((a) => {
              const normalizedTarget = String(a.target || "").replaceAll(
                "_",
                " ",
              );

              const uiAction = {
                ...a,
                label: displayLabel(a.action),
                description:
                  a.description ||
                  displayDescription(a.action, normalizedTarget),
                requires_reason: Boolean(a.reasonRequired),
              };

              const accent = accentFor(a.target);
              const isPicked = picked?.action === a.action;

              return (
                <label
                  key={a.action}
                  style={{
                    display: "flex",
                    alignItems: "flex-start",
                    gap: 11,
                    textAlign: "left",
                    cursor: "pointer",
                    padding: "11px 13px",
                    borderRadius: "var(--radius-sm)",
                    border: `1.5px solid ${isPicked ? accent.fg : "var(--border)"
                      }`,
                    background: isPicked
                      ? accent.soft
                      : "var(--surface)",
                    boxShadow: isPicked ? "var(--shadow-sm)" : "none",
                    transition:
                      "border-color .12s ease, background .12s ease, box-shadow .12s ease",
                  }}
                >
                  <span
                    aria-hidden="true"
                    style={{
                      width: 9,
                      height: 9,
                      borderRadius: "50%",
                      marginTop: 5,
                      flex: "none",
                      background: accent.fg,
                    }}
                  />

                  <input
                    type="radio"
                    name="action"
                    value={a.action}
                    checked={isPicked}
                    onChange={() => pick(uiAction)}
                    style={{
                      marginTop: 3,
                      width: "auto",
                      accentColor: accent.fg,
                    }}
                  />

                  <span style={{ flex: 1 }}>
                    <span
                      style={{
                        display: "flex",
                        alignItems: "center",
                        gap: 8,
                        flexWrap: "wrap",
                      }}
                    >
                      <strong>{uiAction.label}</strong>

                      <span
                        style={{
                          fontSize: 11,
                          fontWeight: 700,
                          letterSpacing: ".02em",
                          color: accent.fg,
                          background: accent.soft,
                          padding: "1px 8px",
                          borderRadius: 999,
                        }}
                      >
                        {normalizedTarget}
                      </span>
                    </span>

                    {uiAction.description && (
                      <span
                        className="muted"
                        style={{
                          display: "block",
                          fontSize: 12.5,
                          marginTop: 2,
                        }}
                      >
                        {uiAction.description}
                      </span>
                    )}
                  </span>
                </label>
              );
            })}
          </div>
        </div>
      )}

      {confirming && picked && (
        <div
          style={{
            padding: "12px 14px",
            marginBottom: 16,
            borderRadius: "var(--radius-sm)",
            border: `1.5px solid ${pickedAccent.fg}`,
            background: pickedAccent.soft,
          }}
        >
          <div style={{ fontWeight: 650, marginBottom: 4 }}>
            Confirm: move {c.name} to{" "}
            {String(picked.target || "").replaceAll("_", " ")}
          </div>

          <div className="muted" style={{ fontSize: 12.5 }}>
            {picked.target === "HIRING_MANAGER_REVIEW" ? (
              assignedHiringManager ? (
                <>
                  This hands the candidate to{" "}
                  <strong style={{ color: "var(--text)" }}>
                    {assignedHiringManager}
                  </strong>{" "}
                  for review.
                </>
              ) : (
                <>
                  No hiring manager is assigned to this requisition yet.{" "}
                  <strong style={{ color: "var(--text)" }}>
                    {hiringManagerNote()}
                  </strong>
                </>
              )
            ) : (
              <>
                Hiring manager on record for this requisition:{" "}
                <strong style={{ color: "var(--text)" }}>
                  {hiringManagerNote()}
                </strong>
                .
              </>
            )}
          </div>
        </div>
      )}

      <div className="field">
        <label>
          Comments
          {picked?.requires_reason && (
            <span style={{ color: "var(--danger)" }}> *</span>
          )}
        </label>

        <textarea
          name="comments"
          placeholder={
            picked?.requires_reason ? "Required — why?" : "Optional notes…"
          }
          style={
            picked?.requires_reason
              ? { borderColor: "var(--danger)" }
              : undefined
          }
        />
      </div>
    </Modal>
  );
}