import React, { useEffect, useState } from "react";
import { Modal } from "../components/ui/Modal.jsx";
import { SubmitButton } from "../components/ui/form.jsx";
import { ErrorBox, CenterLoad, Badge } from "../components/ui/primitives.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { useAuth } from "../state/AuthContext.jsx";
import { emit, EVT } from "../lib/events.js";
import { recordFeedbackNotification } from "../lib/notificationStore.js";
import {
  getInterviewFeedback,
  submitInterviewFeedback,
  updateInterviewFeedback,
  describeInterviewError,
  HIRING_RECOMMENDATIONS,
} from "../lib/interviewApi.js";

function RatingInput({ label, value, onChange, disabled }) {
  return (
    <div className="field">
      <label>{label} *</label>
      <div style={{ display: "flex", gap: "8px", marginTop: "4px" }}>
        {[1, 2, 3, 4, 5].map((score) => {
          const isSelected = value === score;
          return (
            <button
              key={score}
              type="button"
              disabled={disabled}
              onClick={() => onChange(score)}
              className="btn btn-sm"
              style={{
                flex: 1,
                padding: "8px 0",
                fontWeight: isSelected ? "700" : "500",
                background: isSelected ? "var(--accent, #6366f1)" : "var(--surface-2, #f1f5f9)",
                color: isSelected ? "#ffffff" : "var(--text, #1e293b)",
                borderColor: isSelected ? "var(--accent, #6366f1)" : "var(--border, #cbd5e1)",
                transition: "all 0.15s ease",
              }}
            >
              {score}
            </button>
          );
        })}
      </div>
    </div>
  );
}

export default function InterviewScorecardModal({ interview, onClose }) {
  const toast = useToast();
  const auth = useAuth?.() || {};
  const user = auth.user || null;
  const [fetching, setFetching] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState(null);
  const [isEdit, setIsEdit] = useState(false);

  const [technicalRating, setTechnicalRating] = useState(0);
  const [domainRating, setDomainRating] = useState(0);
  const [communicationRating, setCommunicationRating] = useState(0);
  const [recommendation, setRecommendation] = useState("");
  const [strengths, setStrengths] = useState("");
  const [weaknesses, setWeaknesses] = useState("");
  const [comments, setComments] = useState("");

  const interviewId = interview?.id;

  useEffect(() => {
    let active = true;
    if (!interviewId) {
      setFetching(false);
      return;
    }

    setFetching(true);
    getInterviewFeedback(interviewId)
      .then((existing) => {
        if (!active) return;
        if (existing) {
          setIsEdit(true);
          setTechnicalRating(existing.technicalRating || 0);
          setDomainRating(existing.domainRating || 0);
          setCommunicationRating(existing.communicationRating || 0);
          setRecommendation(existing.recommendation || "");
          setStrengths(existing.strengths || "");
          setWeaknesses(existing.weaknesses || "");
          setComments(existing.comments || "");
        }
      })
      .catch((err) => {
        if (!active) return;
        setError(describeInterviewError(err));
      })
      .finally(() => {
        if (active) setFetching(false);
      });

    return () => {
      active = false;
    };
  }, [interviewId]);

  async function onSubmit(e) {
    e.preventDefault();
    setError(null);

    // Frontend validation
    if (!technicalRating || technicalRating < 1 || technicalRating > 5) {
      setError("Please provide a Technical Skills rating from 1 to 5.");
      return;
    }
    if (!domainRating || domainRating < 1 || domainRating > 5) {
      setError("Please provide a Domain Knowledge rating from 1 to 5.");
      return;
    }
    if (!communicationRating || communicationRating < 1 || communicationRating > 5) {
      setError("Please provide a Communication rating from 1 to 5.");
      return;
    }
    if (!recommendation) {
      setError("Please select a Hiring Recommendation.");
      return;
    }

    setSubmitting(true);
    const payload = {
      technicalRating,
      domainRating,
      communicationRating,
      recommendation,
      strengths: strengths.trim() || null,
      weaknesses: weaknesses.trim() || null,
      comments: comments.trim() || null,
    };

    try {
      if (isEdit) {
        await updateInterviewFeedback(interviewId, payload);
        toast("Scorecard updated successfully");
      } else {
        await submitInterviewFeedback(interviewId, payload);
        toast("Scorecard submitted successfully");
      }
      const recPair = HIRING_RECOMMENDATIONS.find(([val]) => val === recommendation);
      recordFeedbackNotification({
        senderUserId: user?.id || user?.user_id,
        senderName: user?.name || user?.full_name || user?.email || "Interviewer",
        candidateName: interview?.candidate_name || interview?.candidateName || "Candidate",
        candidateId: interview?.candidate_id || interview?.candidateId,
        round: interview?.round || "Interview",
        recommendation,
        recommendationLabel: recPair ? recPair[1] : recommendation,
        interviewId,
      });
      emit(EVT.INTERVIEWS);
      emit(EVT.CANDIDATES);
      onClose();
    } catch (err) {
      const msg = describeInterviewError(err);
      setError(msg);
      toast(msg, "err");
      setSubmitting(false);
    }
  }

  const interviewTitle = interview?.subject || "Interview Scorecard";
  const roundLabel = interview?.round || "Interview";

  return (
    <Modal
      title={isEdit ? "Edit Scorecard" : "Interview Scorecard"}
      subtitle={`${interviewTitle} · ${roundLabel}`}
      onClose={onClose}
      onSubmit={onSubmit}
      footer={
        <>
          <button type="button" className="btn" disabled={submitting} onClick={onClose}>
            Cancel
          </button>
          <SubmitButton loading={submitting}>
            {isEdit ? "Update Scorecard" : "Submit Scorecard"}
          </SubmitButton>
        </>
      }
    >
      {fetching && <CenterLoad />}

      {!fetching && (
        <>
          {isEdit && (
            <div style={{ marginBottom: "16px", display: "flex", alignItems: "center", gap: "8px" }}>
              <Badge text="Previously Saved" />
              <span className="muted" style={{ fontSize: "12px" }}>
                You can edit the ratings, feedback, or recommendation below.
              </span>
            </div>
          )}

          {error && <ErrorBox err={typeof error === "string" ? { message: error } : error} />}

          <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr 1fr", gap: "12px", marginBottom: "16px" }}>
            <RatingInput
              label="Technical Skills"
              value={technicalRating}
              onChange={setTechnicalRating}
              disabled={submitting}
            />
            <RatingInput
              label="Domain Knowledge"
              value={domainRating}
              onChange={setDomainRating}
              disabled={submitting}
            />
            <RatingInput
              label="Communication"
              value={communicationRating}
              onChange={setCommunicationRating}
              disabled={submitting}
            />
          </div>

          <div className="field" style={{ marginBottom: "16px" }}>
            <label>Hiring Recommendation *</label>
            <div style={{ display: "flex", gap: "8px", marginTop: "4px" }}>
              {HIRING_RECOMMENDATIONS.map(([val, label]) => {
                const isSelected = recommendation === val;
                let activeColor = "var(--accent, #6366f1)";
                if (val === "STRONG_HIRE") activeColor = "var(--success, #10b981)";
                if (val === "HIRE") activeColor = "var(--info, #3b82f6)";
                if (val === "NO_HIRE") activeColor = "var(--danger, #ef4444)";

                return (
                  <button
                    key={val}
                    type="button"
                    disabled={submitting}
                    onClick={() => setRecommendation(val)}
                    className="btn btn-sm"
                    style={{
                      flex: 1,
                      padding: "8px 0",
                      fontWeight: isSelected ? "700" : "500",
                      background: isSelected ? activeColor : "var(--surface-2, #f1f5f9)",
                      color: isSelected ? "#ffffff" : "var(--text, #1e293b)",
                      borderColor: isSelected ? activeColor : "var(--border, #cbd5e1)",
                      transition: "all 0.15s ease",
                    }}
                  >
                    {label}
                  </button>
                );
              })}
            </div>
          </div>

          <div className="field" style={{ marginBottom: "14px" }}>
            <label>Strengths</label>
            <textarea
              rows={3}
              placeholder="Key strengths, problem solving ability, technical depth..."
              value={strengths}
              maxLength={2000}
              onChange={(e) => setStrengths(e.target.value)}
              disabled={submitting}
            />
            <div className="muted" style={{ fontSize: "11px", textAlign: "right", marginTop: "2px" }}>
              {strengths.length} / 2000
            </div>
          </div>

          <div className="field" style={{ marginBottom: "14px" }}>
            <label>Weaknesses / Areas for Improvement</label>
            <textarea
              rows={3}
              placeholder="Areas where candidate struggled or needs development..."
              value={weaknesses}
              maxLength={2000}
              onChange={(e) => setWeaknesses(e.target.value)}
              disabled={submitting}
            />
            <div className="muted" style={{ fontSize: "11px", textAlign: "right", marginTop: "2px" }}>
              {weaknesses.length} / 2000
            </div>
          </div>

          <div className="field" style={{ marginBottom: "14px" }}>
            <label>Written Comments</label>
            <textarea
              rows={3}
              placeholder="General notes, rationale for hiring recommendation, next steps..."
              value={comments}
              maxLength={4000}
              onChange={(e) => setComments(e.target.value)}
              disabled={submitting}
            />
            <div className="muted" style={{ fontSize: "11px", textAlign: "right", marginTop: "2px" }}>
              {comments.length} / 4000
            </div>
          </div>
        </>
      )}
    </Modal>
  );
}
