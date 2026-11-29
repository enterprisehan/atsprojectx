import React, { useState, useEffect, useRef } from "react";
import { useNavigate } from "react-router-dom";
import { Search, Users, Briefcase, UserCheck, ChevronRight, Loader2 } from "lucide-react";
import { api } from "../lib/api.js";
import { useModal } from "../state/ModalContext.jsx";
import CandidateDetailModal from "./CandidateDetailModal.jsx";
import { Badge } from "../components/ui/primitives.jsx";

export default function SearchModal({ onClose }) {
  const navigate = useNavigate();
  const { openModal } = useModal();
  const [query, setQuery] = useState("");
  const [results, setResults] = useState({ candidates: [], requirements: [], recruiters: [] });
  const [loading, setLoading] = useState(false);
  const inputRef = useRef(null);
  const debounceRef = useRef(null);

  useEffect(() => {
    if (inputRef.current) {
      inputRef.current.focus();
    }
  }, []);

  useEffect(() => {
    if (!query.trim()) {
      setResults({ candidates: [], requirements: [], recruiters: [] });
      return;
    }

    setLoading(true);
    if (debounceRef.current) clearTimeout(debounceRef.current);

    debounceRef.current = setTimeout(async () => {
      const q = query.trim();
      try {
        let candidates = [];
        let requirements = [];
        let recruiters = [];

        // Query candidate-service with query parameter
        try {
          const candRes = await api.get(`/candidates/search?q=${encodeURIComponent(q)}&size=10`);
          candidates = candRes?.data?.items || (Array.isArray(candRes?.data) ? candRes.data : []);
        } catch {
          candidates = [];
        }

        // Query job-service for matching requirements
        try {
          const jobRes = await api.get(`/jobs?size=50`);
          const items = jobRes?.data?.items || (Array.isArray(jobRes?.data) ? jobRes.data : []);
          const lowerQ = q.toLowerCase();
          requirements = items
            .filter((j) =>
              (j.title || j.role || "").toLowerCase().includes(lowerQ) ||
              (j.client || "").toLowerCase().includes(lowerQ) ||
              (j.skills || []).some((s) => s.toLowerCase().includes(lowerQ))
            )
            .slice(0, 10);
        } catch {
          requirements = [];
        }

        setResults({ candidates, requirements, recruiters });
      } catch (err) {
        console.error("Search failed:", err);
      } finally {
        setLoading(false);
      }
    }, 250);

    return () => clearTimeout(debounceRef.current);
  }, [query]);

  const handleSelectCandidate = (id) => {
    onClose();
    openModal((close) => <CandidateDetailModal id={id} onClose={close} />);
  };

  const handleSelectRequirement = (id) => {
    onClose();
    navigate(`/requirements/${id}/report`);
  };

  const hasResults =
    results.candidates.length > 0 ||
    results.requirements.length > 0 ||
    results.recruiters.length > 0;

  return (
    <div className="modal modal-lg max-w-xl mx-auto overflow-hidden bg-surface rounded-xl border border-border shadow-2xl flex flex-col">
      {/* Search Header */}
      <div className="flex items-center gap-3 px-4 py-3 border-b border-border bg-surface-2">
        <Search className="w-5 h-5 text-text-faint shrink-0" />
        <input
          ref={inputRef}
          type="text"
          placeholder="Search candidates, requirements, recruiters..."
          value={query}
          onChange={(e) => setQuery(e.target.value)}
          className="flex-1 bg-transparent border-none text-sm text-text placeholder-text-faint focus:outline-none focus:ring-0 p-0"
        />
        {loading && <Loader2 className="w-4 h-4 text-primary animate-spin shrink-0" />}
        <button
          type="button"
          onClick={onClose}
          className="text-xs font-bold text-text-muted hover:text-text border border-border px-2 py-1 rounded bg-surface hover:bg-surface-2 transition-all"
        >
          ESC
        </button>
      </div>

      {/* Results Body */}
      <div className="flex-1 max-h-[400px] overflow-y-auto p-4 space-y-4">
        {!query.trim() && (
          <div className="text-center py-8">
            <p className="text-sm text-text-muted">Type something to search...</p>
            <p className="text-xs text-text-faint mt-1">Ctrl + K triggers this search workspace anytime.</p>
          </div>
        )}

        {query.trim() && !loading && !hasResults && (
          <div className="text-center py-8">
            <p className="text-sm text-text-muted">No results found for "{query}"</p>
            <p className="text-xs text-text-faint mt-1">Try another search keyword.</p>
          </div>
        )}

        {/* Candidates Section */}
        {results.candidates.length > 0 && (
          <div className="space-y-1.5">
            <div className="flex items-center gap-2 px-2 text-[10px] font-bold text-text-faint tracking-wider uppercase">
              <Users className="w-3.5 h-3.5" />
              <span>Candidates</span>
            </div>
            <div className="space-y-0.5">
              {results.candidates.map((c) => (
                <div
                  key={c.id}
                  onClick={() => handleSelectCandidate(c.id)}
                  className="flex items-center justify-between p-2.5 rounded-lg hover:bg-surface-2 cursor-pointer transition-colors border border-transparent hover:border-border"
                >
                  <div className="flex flex-col min-w-0">
                    <span className="text-sm font-semibold text-text truncate">{c.name}</span>
                    <span className="text-xs text-text-muted truncate">{c.position} · {c.client}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <Badge text={c.status} />
                    <ChevronRight className="w-4 h-4 text-text-faint" />
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Requirements Section */}
        {results.requirements.length > 0 && (
          <div className="space-y-1.5">
            <div className="flex items-center gap-2 px-2 text-[10px] font-bold text-text-faint tracking-wider uppercase">
              <Briefcase className="w-3.5 h-3.5" />
              <span>Requirements</span>
            </div>
            <div className="space-y-0.5">
              {results.requirements.map((r) => (
                <div
                  key={r.id}
                  onClick={() => handleSelectRequirement(r.id)}
                  className="flex items-center justify-between p-2.5 rounded-lg hover:bg-surface-2 cursor-pointer transition-colors border border-transparent hover:border-border"
                >
                  <div className="flex flex-col min-w-0">
                    <span className="text-sm font-semibold text-text truncate">{r.role}</span>
                    <span className="text-xs text-text-muted truncate">{r.client} · {r.location}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className={`px-1.5 py-0.5 rounded text-[10px] font-bold uppercase ${
                      r.status === 'Active' ? 'bg-success-soft text-success' : 'bg-surface-2 text-text-muted border border-border'
                    }`}>
                      {r.status}
                    </span>
                    <ChevronRight className="w-4 h-4 text-text-faint" />
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Recruiters Section */}
        {results.recruiters.length > 0 && (
          <div className="space-y-1.5">
            <div className="flex items-center gap-2 px-2 text-[10px] font-bold text-text-faint tracking-wider uppercase">
              <UserCheck className="w-3.5 h-3.5" />
              <span>Recruiters & Users</span>
            </div>
            <div className="space-y-0.5">
              {results.recruiters.map((u) => (
                <div
                  key={u.id}
                  onClick={() => { onClose(); navigate("/recruiters"); }}
                  className="flex items-center justify-between p-2.5 rounded-lg hover:bg-surface-2 cursor-pointer transition-colors border border-transparent hover:border-border"
                >
                  <div className="flex flex-col min-w-0">
                    <span className="text-sm font-semibold text-text truncate">{u.name}</span>
                    <span className="text-xs text-text-muted truncate">{u.email}</span>
                  </div>
                  <div className="flex items-center gap-2">
                    <span className="px-1.5 py-0.5 rounded text-[10px] font-bold bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 capitalize">
                      {u.role}
                    </span>
                    <ChevronRight className="w-4 h-4 text-text-faint" />
                  </div>
                </div>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
