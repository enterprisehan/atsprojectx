// Staff: one Offer Service offer, read fresh from GET /offers/{id}. Shows only
// fields the backend returned; empty timestamps are simply left out.
import React from "react";
import { useAsync } from "../../hooks/useAsync.js";
import {
  EMPLOYMENT_TYPE_LABEL,
  OFFER_STATUS_LABEL,
  describeOfferError,
  formatOfferDateTime,
  formatOfferSalary,
  getOffer,
  isOfferPastExpiry,
} from "../../lib/offerApi.js";
import { Modal } from "../ui/Modal.jsx";

export default function OfferDetailModal({ offerId, client, onClose }) {
  const { data: offer, loading, error } = useAsync(() => getOffer(offerId), [offerId]);

  return (
    <Modal
      title="Offer details"
      subtitle="Offer Service"
      onClose={onClose}
      footer={<button type="button" className="btn" onClick={onClose}>Close</button>}
    >
      {loading ? (
        <div className="muted text-sm">Loading offer…</div>
      ) : error ? (
        <div className="field-err" role="alert">{describeOfferError(error)}</div>
      ) : (
        <dl className="grid grid-cols-2 gap-x-4 gap-y-2.5 text-sm" aria-label="Offer details">
          <Row label="Candidate" value={offer.candidateName} />
          <Row label="Job" value={offer.jobTitle} />
          <Row label="Client" value={client || offer.client || offer.clientName} />
          <Row label="Salary" value={formatOfferSalary(offer.salary, offer.currency)} />
          <Row label="Currency" value={offer.currency} />
          <Row label="Employment type" value={EMPLOYMENT_TYPE_LABEL[offer.employmentType] || offer.employmentType} />
          <Row
            label="Status"
            value={`${OFFER_STATUS_LABEL[offer.status] || offer.status}${isOfferPastExpiry(offer) ? " (expired)" : ""}`}
          />
          <Row label="Expires" value={formatOfferDateTime(offer.expiresAt)} />
          <Row label="Created" value={formatOfferDateTime(offer.createdAt)} />
          <Row label="Accepted" value={formatOfferDateTime(offer.acceptedAt)} />
          <Row label="Declined" value={formatOfferDateTime(offer.declinedAt)} />
          <Row label="Decline reason" value={offer.declineReason} />
          <Row label="Withdrawn" value={formatOfferDateTime(offer.withdrawnAt)} />
        </dl>
      )}
    </Modal>
  );
}

function Row({ label, value }) {
  if (value === null || value === undefined || value === "") return null;
  return (
    <>
      <dt className="text-text-muted">{label}</dt>
      <dd className="text-text font-medium">{value}</dd>
    </>
  );
}
