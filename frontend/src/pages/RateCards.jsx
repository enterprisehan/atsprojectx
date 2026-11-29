import React, { useState, useEffect, useMemo } from "react";
import { useNavigate } from "react-router-dom";
import {
  FileText,
  Plus,
  Search,
  CheckCircle2,
  Clock,
  Send,
  Eye,
  Trash2,
  AlertCircle,
  ChevronRight,
  Copy,
  Mail,
  X
} from "lucide-react";
import { api, unwrap } from "../lib/api.js";
import { useAuth } from "../state/AuthContext.jsx";
import { useModal } from "../state/ModalContext.jsx";
import { useToast } from "../state/ToastContext.jsx";
import { Button } from "../components/ui/Button.jsx";
import { Badge } from "../components/ui/primitives.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import {
  acceptRateCardOnBehalf,
  sendRateCard,
  withdrawRateCard
} from "../lib/rateCardApi.js";
import RateCardModal from "../modals/RateCardModal.jsx";

const statusColor = (st) => {
  switch (st) {
    case "ACCEPTED": return "green";
    case "SENT": return "blue";
    case "DRAFT": return "gray";
    case "REVISION_REQUESTED": return "amber";
    case "WITHDRAWN": return "red";
    default: return "blue";
  }
};

export default function RateCards() {
  const auth = useAuth();
  const navigate = useNavigate();
  const { openModal } = useModal();
  const toast = useToast();

  const [activeTab, setActiveTab] = useState("");
  const [searchQuery, setSearchQuery] = useState("");
  const [rateCards, setRateCards] = useState([]);
  const [candidateMap, setCandidateMap] = useState({});
  const [loading, setLoading] = useState(true);
  const [selectedIds, setSelectedIds] = useState(new Set());
  const [pickerOpen, setPickerOpen] = useState(false);
  const [candidatesList, setCandidatesList] = useState([]);
  const [pickerLoading, setPickerLoading] = useState(false);
  const [pickerSearch, setPickerSearch] = useState("");

  const loadData = async () => {
    setLoading(true);
    try {
      const cardsRes = await api.get("/rate-cards?page=1&size=100").then(unwrap).catch(() => ({ items: [] }));
      const rawCards = cardsRes?.items || (Array.isArray(cardsRes) ? cardsRes : []);
      setRateCards(rawCards);

      const candidateIds = [...new Set(rawCards.map((c) => c.candidateId).filter((id) => id != null))];
      const map = {};

      if (candidateIds.length > 0) {
        try {
          const candsRes = await api.get(`/candidates/search?ids=${candidateIds.join(",")}&size=${candidateIds.length}&page=1`).then(unwrap);
          const cList = candsRes?.items || (Array.isArray(candsRes) ? candsRes : []);
          cList.forEach((c) => {
            if (c?.id != null) map[c.id] = c;
          });
        } catch {
          // Fallback to individual candidate lookups if batch search fails
        }

        // Fallback for any candidate IDs still missing from the map
        const missingIds = candidateIds.filter((cid) => !map[cid]);
        if (missingIds.length > 0) {
          await Promise.all(
            missingIds.map(async (cid) => {
              try {
                const res = await api.get(`/candidates/${cid}`).then(unwrap);
                if (res?.id != null) map[res.id] = res;
              } catch {}
            })
          );
        }
      }
      setCandidateMap(map);
    } catch (err) {
      toast(err?.message || "Failed to load rate cards", "err");
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, []);

  const totalCount = rateCards.length;
  const draftCount = rateCards.filter((c) => c.status === "DRAFT").length;
  const sentCount = rateCards.filter((c) => c.status === "SENT").length;
  const revisionCount = rateCards.filter((c) => c.status === "REVISION_REQUESTED").length;
  const acceptedCount = rateCards.filter((c) => c.status === "ACCEPTED").length;

  const filteredCards = useMemo(() => {
    return rateCards
      .filter((card) => {
        if (activeTab && card.status !== activeTab) return false;
        if (!searchQuery.trim()) return true;
        const q = searchQuery.toLowerCase();
        const cand = candidateMap[card.candidateId] || {};
        const candName = (card.candidateName || cand.name || "").toLowerCase();
        const candEmail = (card.candidateEmail || cand.email || "").toLowerCase();
        const role = (card.role || card.jobTitle || "").toLowerCase();
        const engagement = (card.billingType || card.engagementType || "").toLowerCase();
        return (
          candName.includes(q) ||
          candEmail.includes(q) ||
          role.includes(q) ||
          engagement.includes(q)
        );
      })
      .sort((a, b) => {
        const timeA = new Date(a.updatedAt || a.acceptedAt || a.sentAt || a.createdAt || 0).getTime();
        const timeB = new Date(b.updatedAt || b.acceptedAt || b.sentAt || b.createdAt || 0).getTime();
        return timeB - timeA;
      });
  }, [rateCards, activeTab, searchQuery, candidateMap]);

  const initials = (name) => {
    if (!name) return "C";
    return name
      .trim()
      .split(/\s+/)
      .map((p) => p[0])
      .slice(0, 2)
      .join("")
      .toUpperCase();
  };

  const handleSelectAll = (e) => {
    if (e.target.checked) {
      setSelectedIds(new Set(filteredCards.map((c) => c.id)));
    } else {
      setSelectedIds(new Set());
    }
  };

  const toggleSelect = (id) => {
    setSelectedIds((prev) => {
      const next = new Set(prev);
      if (next.has(id)) next.delete(id);
      else next.add(id);
      return next;
    });
  };

  const handleSend = async (card) => {
    if (!card.startDate) {
      toast("Start date is required before sending. Opening editor to set dates...", "err");
      const cand = candidateMap[card.candidateId] || {};
      const cName = card.candidateName || cand.name || `Candidate #${card.candidateId || "—"}`;
      openModal((close) => (
        <RateCardModal
          candidate={cand.id ? cand : { name: cName, id: card.candidateId }}
          applicationId={card.applicationId}
          onClose={() => {
            close();
            loadData();
          }}
        />
      ));
      return;
    }
    try {
      const res = await sendRateCard(card.id);
      const url = res?.data?.publicReviewUrl || res?.publicReviewUrl;
      if (url && navigator?.clipboard?.writeText) {
        try {
          await navigator.clipboard.writeText(url);
          toast("Rate card sent! Candidate review link copied to clipboard.");
        } catch {
          toast("Rate card sent to candidate successfully");
        }
      } else {
        toast("Rate card sent to candidate successfully");
      }
      loadData();
    } catch (err) {
      toast(err.message || "Failed to send rate card", "err");
    }
  };

  const handleAcceptOnBehalf = async (card) => {
    try {
      await acceptRateCardOnBehalf(card.id);
      toast("Rate card marked as accepted");
      loadData();
    } catch (err) {
      toast(err.message || "Failed to accept rate card", "err");
    }
  };

  const handleWithdraw = async (card) => {
    const reason = window.prompt("Reason for withdrawing this rate card:");
    if (!reason) return;
    try {
      await withdrawRateCard(card.id, reason);
      toast("Rate card withdrawn");
      loadData();
    } catch (err) {
      toast(err.message || "Failed to withdraw rate card", "err");
    }
  };

  const getCandidateReviewUrl = (card) => {
    return card.publicReviewUrl || `${window.location.origin}/candidate/applications/${card.applicationId}`;
  };

  const handleCopyReviewLink = async (card) => {
    const link = getCandidateReviewUrl(card);
    try {
      await navigator.clipboard.writeText(link);
      toast("Candidate review link copied to clipboard!");
    } catch {
      toast("Review link: " + link);
    }
  };

  const handleEmailRateCard = (card) => {
    const cand = candidateMap[card.candidateId] || {};
    const email = cand.email || "";
    const name = card.candidateName || cand.name || "Candidate";
    const role = card.role || "Consulting Role";
    const link = getCandidateReviewUrl(card);
    const subject = encodeURIComponent(`Consulting Rate Card & Commercial Agreement — ${role}`);
    const body = encodeURIComponent(
      `Hello ${name},\n\nYour consulting rate card and commercial terms have been prepared.\n\nPlease review and confirm your terms here:\n${link}\n\nAgreed Rate: ${card.currency || "INR"} ${Number(card.rate || 0).toLocaleString("en-IN")}/${card.billingType?.toLowerCase() || "hour"}\n\nBest regards,\nTalent Acquisition Team`
    );
    window.open(`mailto:${email}?subject=${subject}&body=${body}`, "_blank");
  };

  const openCandidatePicker = () => {
    setPickerSearch("");
    setPickerOpen(true);
    setPickerLoading(true);
    api.get("/candidates/search?size=50&page=1")
      .then(unwrap)
      .then((data) => {
        setCandidatesList(data?.items || (Array.isArray(data) ? data : []));
      })
      .catch(() => {
        setCandidatesList([]);
      })
      .finally(() => setPickerLoading(false));
  };

  useEffect(() => {
    if (!pickerOpen) return;
    if (!pickerSearch.trim()) return;
    const timer = setTimeout(async () => {
      setPickerLoading(true);
      try {
        const res = await api.get(`/candidates/search?q=${encodeURIComponent(pickerSearch.trim())}&size=50&page=1`).then(unwrap);
        setCandidatesList(res?.items || (Array.isArray(res) ? res : []));
      } catch {
        // preserve existing list
      } finally {
        setPickerLoading(false);
      }
    }, 250);
    return () => clearTimeout(timer);
  }, [pickerSearch, pickerOpen]);

  useEffect(() => {
    if (!pickerOpen) return;
    const handleKeyDown = (e) => {
      if (e.key === "Escape") {
        setPickerOpen(false);
      }
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [pickerOpen]);

  const filteredCandidates = useMemo(() => {
    if (!pickerSearch.trim()) return candidatesList;
    const q = pickerSearch.toLowerCase().trim();
    return candidatesList.filter((c) => {
      const name = (c.name || "").toLowerCase();
      const email = (c.email || "").toLowerCase();
      const pos = (c.position || "").toLowerCase();
      const client = (c.client || "").toLowerCase();
      return name.includes(q) || email.includes(q) || pos.includes(q) || client.includes(q);
    });
  }, [candidatesList, pickerSearch]);

  const handleSelectCandidate = (cand) => {
    setPickerOpen(false);
    openModal((close) => (
      <RateCardModal
        candidate={cand}
        applicationId={cand.applicationId || null}
        onClose={() => {
          close();
          loadData();
        }}
      />
    ));
  };

  return (
    <div className="space-y-4">
      {/* Page Header */}
      <div className="flex flex-wrap items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-bold text-text">Rate Cards — Freelancer</h1>
          <p className="text-xs text-text-muted mt-0.5">
            Manage contract rates, commercial billing terms, and freelancer hire agreements.
          </p>
        </div>

        <div className="flex items-center gap-2">
          <Button
            variant="primary"
            icon={Plus}
            onClick={openCandidatePicker}
          >
            Create Rate Card
          </Button>
        </div>
      </div>

      {/* Quick Status Tabs Strip */}
      <div className="flex items-center gap-2 border-b border-border pb-2 overflow-x-auto text-xs">
        <button
          type="button"
          onClick={() => setActiveTab("")}
          className={`pill-tab ${!activeTab ? "active" : ""}`}
        >
          All ({totalCount})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab("DRAFT")}
          className={`pill-tab ${activeTab === "DRAFT" ? "active" : ""}`}
        >
          Draft ({draftCount})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab("SENT")}
          className={`pill-tab ${activeTab === "SENT" ? "active" : ""}`}
        >
          Sent ({sentCount})
        </button>
        <button
          type="button"
          onClick={() => setActiveTab("ACCEPTED")}
          className={`pill-tab ${activeTab === "ACCEPTED" ? "active" : ""}`}
        >
          Accepted ({acceptedCount})
        </button>
      </div>

      {/* Toolbar */}
      <div className="flex flex-wrap items-center justify-between gap-3 p-3 rounded-2xl bg-surface border border-border shadow-xs">
        <div className="relative flex-1 min-w-[260px] max-w-md">
          <Search className="w-4 h-4 absolute left-3 top-2.5 text-text-faint pointer-events-none" />
          <input
            type="text"
            placeholder="Search by candidate name, email, or role..."
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            className="w-full pl-9 pr-3 py-1.5 rounded-xl text-xs bg-surface-2 border border-border text-text placeholder:text-text-faint focus:outline-none focus:ring-1.5 focus:ring-primary"
          />
        </div>

        <div className="flex items-center gap-2">
          {searchQuery && (
            <button
              type="button"
              onClick={() => setSearchQuery("")}
              className="text-xs text-text-muted hover:text-text px-2 py-1"
            >
              Clear
            </button>
          )}
        </div>
      </div>

      {/* Rate Cards Data Table */}
      <div className="rounded-2xl border border-border bg-surface shadow-xs overflow-hidden">
        {loading ? (
          <div className="p-6 space-y-3">
            <CardSkeleton />
            <CardSkeleton />
          </div>
        ) : (
          <div className="overflow-x-auto">
            <table className="w-full text-left text-xs">
              <thead>
                <tr className="border-b border-border bg-surface-2 text-text-faint font-semibold uppercase tracking-wider text-[11px]">
                  <th className="py-3 px-4 w-10">
                    <input
                      type="checkbox"
                      className="rounded border-border text-primary focus:ring-primary"
                      checked={
                        selectedIds.size > 0 &&
                        selectedIds.size === filteredCards.length
                      }
                      onChange={handleSelectAll}
                    />
                  </th>
                  <th className="py-3 px-4">Candidate</th>
                  <th className="py-3 px-4">Role</th>
                  <th className="py-3 px-4">Engagement</th>
                  <th className="py-3 px-4">Agreed Rate</th>
                  <th className="py-3 px-4">Period</th>
                  <th className="py-3 px-4">Last Updated</th>
                  <th className="py-3 px-4">Status</th>
                  <th className="py-3 px-4 text-right">Actions</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-border/60">
                {filteredCards.length === 0 ? (
                  <tr>
                    <td colSpan={9} className="py-12 text-center text-text-muted">
                      <FileText className="w-8 h-8 text-text-faint mx-auto mb-2 opacity-50" />
                      <p className="font-semibold text-xs text-text">No rate cards found</p>
                      <p className="text-[11px] text-text-faint mt-0.5">
                        {rateCards.length === 0
                          ? "Rate cards created for freelancer requisitions will appear here."
                          : "No rate cards match your search or filter."}
                      </p>
                    </td>
                  </tr>
                ) : (
                  filteredCards.map((card) => {
                    const cand = candidateMap[card.candidateId] || {};
                    const cName = card.candidateName || cand.name || `Candidate #${card.candidateId || "—"}`;
                    const cEmail = card.candidateEmail || cand.email || "—";
                    const isChecked = selectedIds.has(card.id);

                    return (
                      <tr
                        key={card.id}
                        className={`hover:bg-surface-2/50 transition-colors ${
                          isChecked ? "bg-primary/5" : ""
                        }`}
                      >
                        <td className="py-3 px-4">
                          <input
                            type="checkbox"
                            className="rounded border-border text-primary focus:ring-primary"
                            checked={isChecked}
                            onChange={() => toggleSelect(card.id)}
                          />
                        </td>
                        <td className="py-3 px-4">
                          <div className="flex items-center gap-2.5">
                            <div className="w-8 h-8 rounded-full bg-gradient-to-tr from-primary/20 to-violet/20 border border-primary/30 text-primary font-bold text-xs flex items-center justify-center shrink-0">
                              {initials(cName)}
                            </div>
                            <div>
                              <div className="font-bold text-text">
                                {cName}
                              </div>
                              <div className="text-[11px] text-text-faint font-mono">
                                {cEmail}
                              </div>
                            </div>
                          </div>
                        </td>
                        <td className="py-3 px-4 font-medium text-text">
                          <div>{card.role || card.jobTitle || "—"}</div>
                          {card.status === "DRAFT" && !card.startDate && (
                            <div className="text-[10px] text-amber-500 font-medium mt-0.5">
                              ⚠️ Start date pending
                            </div>
                          )}
                        </td>
                        <td className="py-3 px-4">
                          <span className="px-2 py-0.5 rounded-md text-[11px] font-semibold bg-surface-2 border border-border text-text">
                            {card.billingType || card.engagementType || "—"}
                          </span>
                        </td>
                        <td className="py-3 px-4 font-mono font-bold text-text">
                          {card.rate ? `${card.currency || "INR"} ${card.rate}` : "—"}
                        </td>
                        <td className="py-3 px-4 text-text-muted">
                          {card.startDate ? (
                            <span className="font-mono text-[11px] text-text">
                              {card.startDate} → {card.endDate || "Open"}
                            </span>
                          ) : (
                            <span className="text-[10px] text-amber-500 font-medium">⚠️ Date pending</span>
                          )}
                        </td>
                        <td className="py-3 px-4 text-text-muted">
                          <div className="flex flex-col">
                            <span className="font-semibold text-text text-xs whitespace-nowrap">
                              {card.updatedAt
                                ? new Date(card.updatedAt).toLocaleDateString(undefined, {
                                    day: "numeric",
                                    month: "short",
                                    year: "numeric"
                                  })
                                : card.createdAt
                                ? new Date(card.createdAt).toLocaleDateString(undefined, {
                                    day: "numeric",
                                    month: "short",
                                    year: "numeric"
                                  })
                                : "—"}
                            </span>
                            <span className="text-[10px] text-text-faint font-mono whitespace-nowrap">
                              {card.updatedAt
                                ? new Date(card.updatedAt).toLocaleTimeString(undefined, {
                                    hour: "2-digit",
                                    minute: "2-digit"
                                  })
                                : card.createdAt
                                ? new Date(card.createdAt).toLocaleTimeString(undefined, {
                                    hour: "2-digit",
                                    minute: "2-digit"
                                  })
                                : ""}
                            </span>
                          </div>
                        </td>
                        <td className="py-3 px-4">
                          <Badge
                            text={card.status || "DRAFT"}
                            color={statusColor(card.status)}
                          />
                        </td>
                        <td className="py-3 px-4 text-right">
                          <div className="flex items-center justify-end gap-1.5">
                            <button
                              type="button"
                              onClick={() =>
                                openModal((close) => (
                                  <RateCardModal
                                    candidate={cand.id ? cand : { name: cName, id: card.candidateId }}
                                    applicationId={card.applicationId}
                                    onClose={() => {
                                      close();
                                      loadData();
                                    }}
                                  />
                                ))
                              }
                              className="p-1.5 rounded-lg border border-border bg-surface text-text-muted hover:text-primary hover:border-primary/50 transition-colors"
                              title="View / Edit terms"
                            >
                              <Eye className="w-3.5 h-3.5" />
                            </button>

                            {(card.status === "DRAFT" || card.status === "REVISION_REQUESTED") && (
                              <button
                                type="button"
                                onClick={() => handleSend(card)}
                                className={`p-1.5 rounded-lg border transition-colors ${
                                  !card.startDate
                                    ? "border-amber-500/40 bg-amber-500/10 text-amber-600 hover:bg-amber-500/20"
                                    : "border-blue-500/30 bg-blue-500/10 text-blue-600 hover:bg-blue-500/20"
                                }`}
                                title={!card.startDate ? "Start date required before sending (click to edit)" : "Send to candidate"}
                              >
                                <Send className="w-3.5 h-3.5" />
                              </button>
                            )}

                            {card.status === "SENT" && (
                              <>
                                <button
                                  type="button"
                                  onClick={() => handleCopyReviewLink(card)}
                                  className="p-1.5 rounded-lg border border-indigo-500/30 bg-indigo-500/10 text-indigo-600 hover:bg-indigo-500/20 transition-colors"
                                  title="Copy candidate review link"
                                >
                                  <Copy className="w-3.5 h-3.5" />
                                </button>
                                <button
                                  type="button"
                                  onClick={() => handleEmailRateCard(card)}
                                  className="p-1.5 rounded-lg border border-purple-500/30 bg-purple-500/10 text-purple-600 hover:bg-purple-500/20 transition-colors"
                                  title="Email review link to freelancer"
                                >
                                  <Mail className="w-3.5 h-3.5" />
                                </button>
                                <button
                                  type="button"
                                  onClick={() => handleAcceptOnBehalf(card)}
                                  className="p-1.5 rounded-lg border border-emerald-500/30 bg-emerald-500/10 text-emerald-600 hover:bg-emerald-500/20 transition-colors"
                                  title="Accept on behalf"
                                >
                                  <CheckCircle2 className="w-3.5 h-3.5" />
                                </button>
                              </>
                            )}

                            {(card.status === "DRAFT" || card.status === "SENT" || card.status === "REVISION_REQUESTED") && (
                              <button
                                type="button"
                                onClick={() => handleWithdraw(card)}
                                className="p-1.5 rounded-lg border border-red-500/30 bg-red-500/10 text-red-600 hover:bg-red-500/20 transition-colors"
                                title="Withdraw"
                              >
                                <Trash2 className="w-3.5 h-3.5" />
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                    );
                  })
                )}
              </tbody>
            </table>
          </div>
        )}
      </div>

      {/* Candidate Picker Modal for Create Rate Card */}
      {pickerOpen && (
        <div
          className="overlay"
          role="dialog"
          aria-modal="true"
          aria-labelledby="select-candidate-title"
          onMouseDown={(e) => {
            if (e.target === e.currentTarget) setPickerOpen(false);
          }}
        >
          <div className="modal modal-lg max-w-2xl w-full mx-auto bg-surface rounded-2xl border border-border shadow-2xl overflow-hidden flex flex-col max-h-[85vh] animate-in fade-in zoom-in-95 duration-150">
            {/* Modal Head */}
            <div className="flex items-center justify-between px-6 py-4 border-b border-border bg-surface-2/50">
              <div className="flex items-center gap-3">
                <div className="w-10 h-10 rounded-xl bg-primary/10 border border-primary/20 flex items-center justify-center text-primary font-bold">
                  <FileText className="w-5 h-5" />
                </div>
                <div>
                  <h3 id="select-candidate-title" className="text-base font-bold text-text">
                    Select Candidate for Rate Card
                  </h3>
                  <p className="text-xs text-text-muted">
                    Choose a candidate to generate or edit a commercial rate card
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => setPickerOpen(false)}
                className="p-1.5 rounded-lg border border-border bg-surface text-text-muted hover:text-text hover:bg-surface-2 transition-colors"
                title="Close"
              >
                <X className="w-4 h-4" />
              </button>
            </div>

            {/* Search Input */}
            <div className="p-4 border-b border-border bg-surface">
              <div className="relative">
                <Search className="w-4 h-4 absolute left-3.5 top-1/2 -translate-y-1/2 text-text-faint" />
                <input
                  type="text"
                  placeholder="Search candidates by name, email, or position..."
                  value={pickerSearch}
                  onChange={(e) => setPickerSearch(e.target.value)}
                  autoFocus
                  className="w-full pl-10 pr-4 py-2 bg-surface-2/60 border border-border rounded-xl text-sm text-text placeholder-text-faint focus:outline-none focus:ring-2 focus:ring-primary/20 focus:border-primary transition-all"
                />
              </div>
            </div>

            {/* Candidate List */}
            <div className="flex-1 overflow-y-auto p-4 space-y-2 min-h-[260px]">
              {pickerLoading ? (
                <div className="space-y-2 py-2">
                  <CardSkeleton />
                  <CardSkeleton />
                  <CardSkeleton />
                </div>
              ) : filteredCandidates.length === 0 ? (
                <div className="text-center py-12">
                  <div className="w-12 h-12 rounded-full bg-surface-2 flex items-center justify-center mx-auto mb-3 text-text-faint">
                    <Search className="w-6 h-6" />
                  </div>
                  <p className="text-sm font-medium text-text">No candidates found</p>
                  <p className="text-xs text-text-muted mt-1">
                    {pickerSearch
                      ? `No candidate matches "${pickerSearch}"`
                      : "No candidates currently available"}
                  </p>
                </div>
              ) : (
                filteredCandidates.map((cand) => {
                  const existingCard = rateCards.find((rc) => rc.candidateId === cand.id);
                  return (
                    <div
                      key={cand.id}
                      onClick={() => handleSelectCandidate(cand)}
                      role="button"
                      tabIndex={0}
                      onKeyDown={(e) => {
                        if (e.key === "Enter" || e.key === " ") {
                          e.preventDefault();
                          handleSelectCandidate(cand);
                        }
                      }}
                      className="group flex items-center justify-between p-3 rounded-xl border border-border bg-surface hover:bg-surface-2/70 hover:border-primary/40 cursor-pointer transition-all shadow-2xs"
                    >
                      <div className="flex items-center gap-3 min-w-0">
                        <div className="w-9 h-9 rounded-full bg-primary/10 border border-primary/20 flex items-center justify-center text-xs font-bold text-primary shrink-0">
                          {initials(cand.name)}
                        </div>
                        <div className="min-w-0">
                          <div className="flex items-center gap-2">
                            <span className="text-sm font-semibold text-text truncate group-hover:text-primary transition-colors">
                              {cand.name}
                            </span>
                            {existingCard && (
                              <span className="px-2 py-0.5 text-[10px] font-medium rounded-full bg-blue-500/10 text-blue-600 dark:text-blue-400 border border-blue-500/20">
                                {existingCard.status || "Rate Card"}
                              </span>
                            )}
                          </div>
                          <div className="flex items-center gap-2 text-xs text-text-muted truncate mt-0.5">
                            {cand.email && <span>{cand.email}</span>}
                            {cand.position && (
                              <>
                                <span>•</span>
                                <span className="text-text-faint">{cand.position}</span>
                              </>
                            )}
                            {cand.client && (
                              <>
                                <span>•</span>
                                <span className="text-text-faint">{cand.client}</span>
                              </>
                            )}
                          </div>
                        </div>
                      </div>

                      <div className="flex items-center gap-2 shrink-0">
                        <span className="text-xs font-semibold text-primary opacity-0 group-hover:opacity-100 transition-opacity flex items-center gap-1">
                          Select <ChevronRight className="w-3.5 h-3.5" />
                        </span>
                      </div>
                    </div>
                  );
                })
              )}
            </div>

            {/* Modal Foot */}
            <div className="flex items-center justify-between px-6 py-3 border-t border-border bg-surface-2/40 text-xs text-text-muted">
              <span>{filteredCandidates.length} candidate(s) found</span>
              <Button variant="secondary" onClick={() => setPickerOpen(false)}>
                Cancel
              </Button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
