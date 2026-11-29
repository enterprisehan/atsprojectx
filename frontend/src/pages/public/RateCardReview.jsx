import React, { useState } from "react";
import { useParams, useSearchParams } from "react-router-dom";
import { CheckCircle2, RotateCcw, FileSpreadsheet } from "lucide-react";
import { useAsync } from "../../hooks/useAsync.js";
import { getRateCard, acceptRateCard, requestRateCardRevision } from "../../lib/candidateApi.js";
import { PublicLayout } from "../../components/layout/PublicLayout.jsx";
import { Button } from "../../components/ui/Button.jsx";
import { FormField, TextareaInput } from "../../components/ui/Input.jsx";
import { CardSkeleton } from "../../components/ui/Skeletons.jsx";
import { fmtDate } from "../../lib/format.js";

const ACTIONABLE_STATUS = "SENT";

const TERMINAL_COPY = {
  ACCEPTED: {
    title: "Rate card accepted",
    body: "Thanks — your acceptance has been recorded. Our team will follow up with next steps.",
  },
  REVISION_REQUESTED: {
    title: "Revision requested",
    body: "Thanks — we've passed your notes along. We'll send an updated rate card shortly.",
  },
  WITHDRAWN: {
    title: "This rate card is no longer active",
    body: "This rate card has been withdrawn. If you were expecting a new one, please check for a more recent email.",
  },
};

export default function RateCardReview() {
  const { token: routeToken } = useParams();
  const [searchParams] = useSearchParams();
  const token = (routeToken || searchParams.get("token") || "").trim();
  // getRateCard -> getPublicRateCardReview already unwraps the { status, message, data }
  // envelope, so the resolved value IS the PublicRateCardReviewResponse (camelCase).
  const { data, loading, error } = useAsync(() => getRateCard(token), [token]);

  const [revisingMode, setRevisingMode] = useState(false);
  const [notes, setNotes] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState(null);
  const [result, setResult] = useState(null); // "ACCEPTED" | "REVISION_REQUESTED"

  async function accept() {
    setSubmitError(null);
    setSubmitting(true);
    try {
      await acceptRateCard(token);
      setResult("ACCEPTED");
    } catch (err) {
      setSubmitError(err.message || "Something went wrong. Please try again.");
    } finally {
      setSubmitting(false);
    }
  }

  async function requestRevision() {
    setSubmitError(null);
    if (notes.trim().length < 1) {
      setSubmitError("Please describe what you'd like changed.");
      return;
    }
    setSubmitting(true);
    try {
      await requestRateCardRevision(token, notes.trim());
      setResult("REVISION_REQUESTED");
    } catch (err) {
      setSubmitError(err.message || "Something went wrong. Please try again.");
    } finally {
      setSubmitting(false);
    }
  }

  if (!token) {
    return (
      <PublicLayout>
        <StateMessage title="Link incomplete" body="This link is missing its access token. Please use the link from your email exactly as sent." />
      </PublicLayout>
    );
  }

  if (loading) {
    return (
      <PublicLayout>
        <CardSkeleton />
      </PublicLayout>
    );
  }

  if (error || !data) {
    return (
      <PublicLayout>
        <StateMessage title="This link isn't valid" body={error?.message || "This rate-card link is invalid or has expired."} />
      </PublicLayout>
    );
  }

  const status = result || data.status;
  if (status && status !== ACTIONABLE_STATUS) {
    const copy = TERMINAL_COPY[status] || { title: "Response recorded", body: "Thanks for your response." };
    return (
      <PublicLayout>
        <div className="flex flex-col items-center text-center gap-3">
          {status === "ACCEPTED" ? (
            <CheckCircle2 className="w-10 h-10 text-emerald-500" />
          ) : (
            <RotateCcw className="w-10 h-10 text-text-faint" />
          )}
          <h1 className="text-lg font-bold text-text">{copy.title}</h1>
          <p className="text-sm text-text-muted">{copy.body}</p>
        </div>
      </PublicLayout>
    );
  }

  return (
    <PublicLayout maxWidth="max-w-xl">
      <div className="flex items-center gap-2 mb-1">
        <FileSpreadsheet className="w-5 h-5 text-indigo-500" />
        <h1 className="text-lg font-bold text-text">Your rate card</h1>
      </div>
      <p className="text-sm text-text-muted mb-5">
        Please review the commercial terms below{data.role ? ` for ${data.role}` : ""}.
      </p>

      <dl className="grid grid-cols-2 gap-x-4 gap-y-3 text-sm p-4 rounded-xl border border-border bg-surface-2 mb-5">
        {data.role ? (
          <>
            <dt className="text-text-muted">Role</dt>
            <dd className="text-text font-medium">{data.role}</dd>
          </>
        ) : null}
        {data.project ? (
          <>
            <dt className="text-text-muted">Project</dt>
            <dd className="text-text font-medium">{data.project}</dd>
          </>
        ) : null}
        <dt className="text-text-muted">Rate</dt>
        <dd className="text-text font-semibold">
          {data.currency} {data.rate} / {(data.billingType || "").toLowerCase()}
        </dd>
        {data.maxHours ? (
          <>
            <dt className="text-text-muted">Max hours</dt>
            <dd className="text-text font-medium">{data.maxHours}</dd>
          </>
        ) : null}
        {data.startDate ? (
          <>
            <dt className="text-text-muted">Start date</dt>
            <dd className="text-text font-medium">{fmtDate(data.startDate)}</dd>
          </>
        ) : null}
        {data.endDate ? (
          <>
            <dt className="text-text-muted">End date</dt>
            <dd className="text-text font-medium">{fmtDate(data.endDate)}</dd>
          </>
        ) : null}
      </dl>

      {revisingMode ? (
        <>
          <FormField label="What would you like changed?" required>
            <TextareaInput
              value={notes}
              onChange={(e) => setNotes(e.target.value)}
              placeholder="Describe the revision you're requesting"
            />
          </FormField>
          {submitError ? <p className="text-xs text-red-500 font-medium mb-3">{submitError}</p> : null}
          <div className="flex gap-2">
            <Button variant="outline" className="flex-1" onClick={() => setRevisingMode(false)} disabled={submitting}>
              Back
            </Button>
            <Button variant="secondary" className="flex-1" loading={submitting} onClick={requestRevision}>
              Submit request
            </Button>
          </div>
        </>
      ) : (
        <>
          {submitError ? <p className="text-xs text-red-500 font-medium mb-3">{submitError}</p> : null}
          <div className="flex gap-2">
            <Button variant="outline" className="flex-1" onClick={() => setRevisingMode(true)} disabled={submitting}>
              Request revision
            </Button>
            <Button variant="primary" className="flex-1" loading={submitting} onClick={accept}>
              Accept
            </Button>
          </div>
        </>
      )}
    </PublicLayout>
  );
}

function StateMessage({ title, body }) {
  return (
    <div className="text-center py-4">
      <h1 className="text-lg font-bold text-text mb-1.5">{title}</h1>
      <p className="text-sm text-text-muted">{body}</p>
    </div>
  );
}
