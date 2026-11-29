// Staff: the candidate's Offer Service offers — create, list, view, and withdraw.
//
// Lives in CandidateDetailModal's Offers tab next to (not replacing) the
// legacy offer history. Candidate decisions (accept/decline) are performed
// directly by the candidate through the Candidate Portal.
//
// Two hiring flows, decided by the JOB's employment type (Spec v1.0):
//   Freelancer job → the hire is agreed through a rate card raised on the
//                    application; there is no offer, so Create Offer is hidden
//                    and Create Rate Card is shown instead.
//   Any other job  → the employment offer (Create Offer), as before.
import React, { useState } from "react";
import { Eye, FileText, Plus, Undo2 } from "lucide-react";
import { useAsync } from "../../hooks/useAsync.js";
import { loadApplicationOptions } from "../../lib/interviewApi.js";
import { PERM } from "../../lib/constants.js";
import { useAuth } from "../../state/AuthContext.jsx";
import RateCardModal from "../../modals/RateCardModal.jsx";
import { isFreelancerJob } from "../../lib/rateCardApi.js";
import {
  EMPLOYMENT_TYPE_LABEL,
  OFFER_STATUS_LABEL,
  describeOfferError,
  formatOfferDateTime,
  formatOfferSalary,
  isOfferPastExpiry,
  listCandidateOffers,
  withdrawOffer,
} from "../../lib/offerApi.js";
import { useToast } from "../../state/ToastContext.jsx";
import { Button } from "../ui/Button.jsx";
import { ConfirmModal } from "../ui/Modal.jsx";
import { Badge } from "../ui/primitives.jsx";
import CreateOfferModal from "./CreateOfferModal.jsx";
import OfferDetailModal from "./OfferDetailModal.jsx";

const STATUS_COLOR = { PENDING: "amber", ACCEPTED: "green", DECLINED: "red", WITHDRAWN: "gray" };

export default function JavaOffersSection({ candidateId, client: initialClient, applicationId, candidate }) {
  const toast = useToast();
  const auth = useAuth();
  const { data: offers, loading, error, reload } = useAsync(() => listCandidateOffers(candidateId), [candidateId]);
  // The application's job decides the flow; unknown (still loading, failed, or
  // no application in context) keeps the offer flow, as before.
  const { data: applications } = useAsync(
    () => (applicationId ? loadApplicationOptions(candidateId) : Promise.resolve([])),
    [candidateId, applicationId]
  );
  const currentApplication = applicationId
    ? (applications || []).find((a) => String(a.id) === String(applicationId))
    : null;
  const freelancerJob = isFreelancerJob(currentApplication);
  // No auth context (isolated rendering): show it and let the server decide.
  const canManageRateCards = !auth || auth.has(PERM.RATECARD);
  const [rateCardsOpen, setRateCardsOpen] = useState(false);
  const [creating, setCreating] = useState(false);
  const [detailId, setDetailId] = useState(null);
  const [withdrawing, setWithdrawing] = useState(null); // the offer awaiting confirmation
  const [withdrawBusy, setWithdrawBusy] = useState(false);

  function onCreated() {
    setCreating(false);
    toast("Offer created");
    reload();
  }

  async function confirmWithdraw() {
    setWithdrawBusy(true);
    try {
      await withdrawOffer(withdrawing.id);
      toast("Offer withdrawn");
    } catch (err) {
      toast(describeOfferError(err), "err");
    } finally {
      // Either way the backend is authoritative: show its current state.
      setWithdrawBusy(false);
      setWithdrawing(null);
      reload();
    }
  }

  return (
    <section className="space-y-2" aria-label="Offer Service offers">
      {freelancerJob && (
        <div className="flex items-center justify-between" aria-label="Freelancer rate card">
          <div>
            <h4 className="text-xs font-bold text-text-muted uppercase">Rate card (freelancer hiring)</h4>
            <p className="text-[11px] text-text-faint mt-0.5">
              {currentApplication.jobTitle} is a freelancer position, so the hire is agreed through a rate card,
              not an offer.
            </p>
          </div>
          {canManageRateCards && (
            <Button size="sm" variant="primary" icon={FileText} onClick={() => setRateCardsOpen(true)}>
              Create Rate Card
            </Button>
          )}
        </div>
      )}
      {rateCardsOpen && (
        <div className="overlay" onMouseDown={(e) => { if (e.target === e.currentTarget) setRateCardsOpen(false); }}>
          <RateCardModal
            candidate={candidate || { id: candidateId, name: "Candidate", client: initialClient }}
            applicationId={applicationId}
            onClose={() => setRateCardsOpen(false)}
          />
        </div>
      )}
      <div className="flex items-center justify-between">
        <div>
          <h4 className="text-xs font-bold text-text-muted uppercase">Offers (Offer Service)</h4>
          <p className="text-[11px] text-text-faint mt-0.5">
            Create and manage compensation offers for this candidate.
          </p>
        </div>
        {!freelancerJob && (
          <Button size="sm" variant="primary" icon={Plus} onClick={() => setCreating(true)}>Create Offer</Button>
        )}
      </div>

      {loading && !offers ? (
        <div className="text-xs text-text-faint py-2">Loading offers…</div>
      ) : error ? (
        <div className="text-xs text-text-faint py-2">Offer Service offers could not be loaded.</div>
      ) : offers.length === 0 ? (
        <div className="text-xs text-text-faint py-2">No Offer Service offers for this candidate.</div>
      ) : (
        offers.map((offer) => {
          const client = offer.client || offer.clientName || initialClient || "";
          return (
            <OfferRow
              key={offer.id}
              offer={offer}
              client={client}
              onDetails={() => setDetailId(offer.id)}
              onWithdraw={() => setWithdrawing(offer)}
            />
          );
        })
      )}

      {creating && (
        <div className="overlay" onMouseDown={(e) => { if (e.target === e.currentTarget) setCreating(false); }}>
          <CreateOfferModal
            candidateId={candidateId}
            applicationId={applicationId}
            onClose={() => setCreating(false)}
            onCreated={onCreated}
          />
        </div>
      )}
      {detailId && (
        <div className="overlay" onMouseDown={(e) => { if (e.target === e.currentTarget) setDetailId(null); }}>
          <OfferDetailModal
            offerId={detailId}
            client={offers?.find((o) => o.id === detailId)?.client || initialClient || ""}
            onClose={() => setDetailId(null)}
          />
        </div>
      )}
      {withdrawing && (
        <div className="overlay">
          <ConfirmModal
            title="Withdraw offer?"
            message={`Withdraw the ${withdrawing.jobTitle || ""} offer? The candidate will no longer be able to accept it. This cannot be undone.`}
            confirmLabel="Withdraw offer"
            loading={withdrawBusy}
            onConfirm={confirmWithdraw}
            onClose={() => setWithdrawing(null)}
          />
        </div>
      )}
    </section>
  );
}

function OfferRow({ offer, client, onDetails, onWithdraw }) {
  const pending = offer.status === "PENDING";
  const pastExpiry = isOfferPastExpiry(offer);

  return (
    <div className="p-3 rounded-xl border border-border bg-surface-2 space-y-2" data-testid="java-offer">
      <div className="flex items-center justify-between gap-2">
        <span className="text-sm font-bold text-text">
          {offer.jobTitle} · {formatOfferSalary(offer.salary, offer.currency)}
        </span>
        <div className="flex items-center gap-1.5">
          <Badge text={OFFER_STATUS_LABEL[offer.status] || offer.status} color={STATUS_COLOR[offer.status] || "gray"} />
          {pastExpiry && <Badge text="Expired" color="gray" />}
          {offer.employmentType && (
            <Badge text={EMPLOYMENT_TYPE_LABEL[offer.employmentType] || offer.employmentType} color="blue" />
          )}
        </div>
      </div>
      <div className="text-[11px] text-text-faint">
        {offer.candidateName ? `${offer.candidateName} · ` : ""}
        {client ? `${client} · ` : ""}
        {offer.currency}
        {offer.expiresAt ? ` · Expires ${formatOfferDateTime(offer.expiresAt)}` : ""}
        {offer.createdAt ? ` · Created ${formatOfferDateTime(offer.createdAt)}` : ""}
      </div>

      {offer.status === "DECLINED" && offer.declineReason && (
        <div className="text-xs bg-rose-50 text-rose-800 border border-rose-200 rounded-lg p-2.5 flex items-start gap-2">
          <span className="font-semibold shrink-0">Decline Reason:</span>
          <span className="italic">"{offer.declineReason}"</span>
        </div>
      )}

      <div className="flex flex-wrap gap-2">
        <Button size="sm" variant="ghost" icon={Eye} onClick={onDetails}>Details</Button>
        {pending && (
          <Button size="sm" variant="ghost" icon={Undo2} onClick={onWithdraw}>Withdraw</Button>
        )}
      </div>
    </div>
  );
}
