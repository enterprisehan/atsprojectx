// Candidate-facing offer review — /offers/review?token=…
//
// Public page: no staff session. The token in the URL is the only credential;
// it is read here and handed straight to offerApi, never stored anywhere.
// Everything shown comes from the Offer Service review response — nothing is
// taken from other URL parameters.
import React, { useState } from "react";
import { useSearchParams } from "react-router-dom";
import { AlertTriangle, Briefcase, CheckCircle2, XCircle } from "lucide-react";
import { useAsync } from "../../hooks/useAsync.js";
import {
  EMPLOYMENT_TYPE_LABEL,
  FINAL_PUBLIC_ERROR_CODES,
  OFFER_DECISIONS,
  OFFER_STATUS_LABEL,
  formatOfferDateTime,
  formatOfferSalary,
  getPublicOfferReview,
  publicOfferErrorMessage,
  respondToPublicOffer,
} from "../../lib/offerApi.js";
import { PublicLayout } from "../../components/layout/PublicLayout.jsx";
import { Button } from "../../components/ui/Button.jsx";
import { CardSkeleton } from "../../components/ui/Skeletons.jsx";

export default function OfferReview() {
  const [params] = useSearchParams();
  const token = params.get("token") || "";

  if (!token.trim()) {
    return (
      <PublicLayout>
        <StateMessage
          title="Link incomplete"
          body="This offer link is missing its access token. Please use the link from your email exactly as sent."
        />
      </PublicLayout>
    );
  }
  return <OfferReviewForToken token={token} />;
}

function OfferReviewForToken({ token }) {
  const { data, loading, error, reload } = useAsync(() => getPublicOfferReview(token), [token]);

  // The backend's answer to a response replaces the loaded review.
  const [answered, setAnswered] = useState(null);
  const [confirmingDecline, setConfirmingDecline] = useState(false);
  const [submitting, setSubmitting] = useState(null);
  const [notice, setNotice] = useState(null); // { kind: "success" | "error", text }
  const [locked, setLocked] = useState(false);

  if (loading && !answered) {
    return (
      <PublicLayout>
        <CardSkeleton />
      </PublicLayout>
    );
  }

  if (error && !answered) {
    const final = FINAL_PUBLIC_ERROR_CODES.has(error.code);
    return (
      <PublicLayout>
        <StateMessage title={final ? "This offer isn't available" : "We couldn't load your offer"} body={publicOfferErrorMessage(error)} />
        {!final && (
          <div className="flex justify-center mt-4">
            <Button variant="outline" onClick={reload}>Try again</Button>
          </div>
        )}
      </PublicLayout>
    );
  }

  const offer = answered || data;
  const canRespond = offer.actionable && !locked;

  async function respond(decision) {
    setNotice(null);
    setSubmitting(decision);
    try {
      const updated = await respondToPublicOffer(token, decision);
      setAnswered(updated);
      setLocked(true);
      setConfirmingDecline(false);
      setNotice({
        kind: "success",
        text: decision === OFFER_DECISIONS.ACCEPT ? "Offer accepted successfully." : "Offer declined successfully.",
      });
    } catch (err) {
      setNotice({ kind: "error", text: publicOfferErrorMessage(err) });
      if (FINAL_PUBLIC_ERROR_CODES.has(err?.code)) {
        setLocked(true);
        setConfirmingDecline(false);
      }
    } finally {
      setSubmitting(null);
    }
  }

  return (
    <PublicLayout maxWidth="max-w-xl">
      <div className="flex items-center gap-2 mb-1">
        <Briefcase className="w-5 h-5 text-indigo-500" />
        <h1 className="text-lg font-bold text-text">Your offer</h1>
      </div>
      <p className="text-sm text-text-muted mb-5">
        {offer.candidateName ? `Hi ${offer.candidateName}, ` : ""}here are the details of your offer
        {offer.jobTitle ? <> for <span className="font-medium text-text">{offer.jobTitle}</span></> : null}.
      </p>

      <dl className="grid grid-cols-2 gap-x-4 gap-y-3 text-sm p-4 rounded-xl border border-border bg-surface-2 mb-5">
        <Row label="Candidate" value={offer.candidateName} />
        <Row label="Position" value={offer.jobTitle} />
        <Row label="Employment type" value={EMPLOYMENT_TYPE_LABEL[offer.employmentType] || offer.employmentType} />
        <Row label="Salary" value={formatOfferSalary(offer.salary, offer.currency)} strong />
        <Row label="Currency" value={offer.currency} />
        <Row label="Offer expires" value={formatOfferDateTime(offer.expiresAt)} />
        <Row
          label="Status"
          value={`${OFFER_STATUS_LABEL[offer.status] || offer.status}${offer.expired && offer.status === "PENDING" ? " (expired)" : ""}`}
          testId="offer-status"
        />
      </dl>

      {notice && (
        <div
          role={notice.kind === "error" ? "alert" : "status"}
          className={`flex items-start gap-2 text-sm rounded-lg p-3 mb-4 ${
            notice.kind === "success" ? "bg-emerald-500/10 text-emerald-700" : "bg-red-500/10 text-red-600"
          }`}
        >
          {notice.kind === "success" ? <CheckCircle2 className="w-4 h-4 mt-0.5" /> : <XCircle className="w-4 h-4 mt-0.5" />}
          <span>{notice.text}</span>
        </div>
      )}

      {!notice && offer.expired && offer.status === "PENDING" && (
        <Banner text="This offer has expired and can no longer be accepted or declined." />
      )}
      {!notice && offer.status === "ACCEPTED" && (
        <Banner text={`You accepted this offer${offer.acceptedAt ? ` on ${formatOfferDateTime(offer.acceptedAt)}` : ""}.`} />
      )}
      {!notice && offer.status === "DECLINED" && (
        <Banner text={`You declined this offer${offer.declinedAt ? ` on ${formatOfferDateTime(offer.declinedAt)}` : ""}.`} />
      )}

      {canRespond && !confirmingDecline && (
        <div className="flex gap-2">
          <Button variant="outline" className="flex-1" disabled={!!submitting} onClick={() => setConfirmingDecline(true)}>
            Decline Offer
          </Button>
          <Button
            variant="primary"
            className="flex-1"
            loading={submitting === OFFER_DECISIONS.ACCEPT}
            disabled={!!submitting}
            onClick={() => respond(OFFER_DECISIONS.ACCEPT)}
          >
            Accept Offer
          </Button>
        </div>
      )}

      {canRespond && confirmingDecline && (
        <>
          <p className="text-sm text-text-muted mb-3">Are you sure you want to decline this offer? This cannot be undone.</p>
          <div className="flex gap-2">
            <Button variant="outline" className="flex-1" disabled={!!submitting} onClick={() => setConfirmingDecline(false)}>
              Back
            </Button>
            <Button
              variant="danger"
              className="flex-1"
              loading={submitting === OFFER_DECISIONS.DECLINE}
              disabled={!!submitting}
              onClick={() => respond(OFFER_DECISIONS.DECLINE)}
            >
              Confirm decline
            </Button>
          </div>
        </>
      )}
    </PublicLayout>
  );
}

function Row({ label, value, strong = false, testId }) {
  if (value === null || value === undefined || value === "") return null;
  return (
    <>
      <dt className="text-text-muted">{label}</dt>
      <dd className={`text-text ${strong ? "font-semibold" : "font-medium"}`} data-testid={testId}>{value}</dd>
    </>
  );
}

function Banner({ text }) {
  return (
    <div role="note" className="flex items-start gap-2 text-sm rounded-lg p-3 mb-4 bg-amber-500/10 text-amber-700">
      <AlertTriangle className="w-4 h-4 mt-0.5" />
      <span>{text}</span>
    </div>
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
