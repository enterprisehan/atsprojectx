import React from "react";
import { useNavigate } from "react-router-dom";
import { CheckCircle2, AlertCircle } from "lucide-react";
import { api } from "../lib/api.js";
import { useAsync } from "../hooks/useAsync.js";
import { useRefresh, EVT } from "../lib/events.js";
import { Skeleton, CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox } from "../components/ui/primitives.jsx";
import { getQueueRoute } from "../lib/constants.js";

export default function WorkQueues() {
  const navigate = useNavigate();
  const { data, loading, error, reload } = useAsync(
    () => api.get("/applications/queues").then((r) => r.data || []),
    []
  );
  useRefresh(EVT.CANDIDATES, reload);

  if (loading) {
    return (
      <div className="p-5 rounded-xl border border-border bg-surface mb-6 shadow-sm">
        <div className="flex items-center gap-3 mb-4">
          <Skeleton className="h-5 w-24" />
          <Skeleton className="h-4 w-40" />
        </div>
        <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 gap-3">
          {Array.from({ length: 4 }).map((_, i) => (
            <Skeleton key={i} className="h-24 w-full rounded-xl" />
          ))}
        </div>
      </div>
    );
  }

  if (error) return <ErrorBox err={error} />;
  if (!data || !data.length) return null;

  const blocking = data.filter((q) => q.blocking);
  const watching = data.filter((q) => !q.blocking);
  const waiting = blocking.reduce((n, q) => n + q.count, 0);

  return (
    <div className="p-5 rounded-xl border border-border bg-surface mb-6 shadow-sm">
      <div className="flex items-center gap-3 mb-4">
        <h3 className="text-base font-bold text-text m-0">My Work</h3>
        <span className="text-xs font-medium text-text-muted flex items-center gap-1.5">
          {waiting === 0 ? (
            <>
              <CheckCircle2 className="w-3.5 h-3.5 text-emerald-500" />
              <span>Nothing is waiting on you</span>
            </>
          ) : (
            <>
              <AlertCircle className="w-3.5 h-3.5 text-amber-500" />
              <span className="text-amber-600 dark:text-amber-400 font-semibold">
                {waiting} candidate{waiting === 1 ? "" : "s"} waiting on you
              </span>
            </>
          )}
        </span>
      </div>

      <div className="grid grid-cols-1 sm:grid-cols-2 md:grid-cols-3 lg:grid-cols-4 gap-3">
        {[...blocking, ...watching].map((q) => {
          const isNeedsAction = q.blocking && q.count > 0;
          return (
            <button
              key={q.key}
              title={q.description}
              onClick={() => navigate(getQueueRoute(q.key))}
              className={`p-3.5 rounded-xl text-left border transition-all duration-150 flex flex-col justify-between group ${
                isNeedsAction
                  ? "bg-indigo-500/5 border-indigo-500/30 hover:border-indigo-500"
                  : "bg-surface-2/60 border-border hover:border-border-strong hover:bg-surface-2"
              }`}
            >
              <div>
                <div className="flex items-center justify-between">
                  <span className="text-2xl font-black text-text tracking-tight group-hover:text-indigo-600 dark:group-hover:text-indigo-400 transition-colors">
                    {q.count}
                  </span>
                  {isNeedsAction && (
                    <span className="px-2 py-0.5 rounded-full text-[10px] font-bold uppercase tracking-wider bg-indigo-500 text-white">
                      Action Needed
                    </span>
                  )}
                </div>
                <div className="mt-2 text-xs font-bold text-text group-hover:text-indigo-600 dark:group-hover:text-indigo-400 transition-colors">
                  {q.label}
                </div>
              </div>
              <div className="text-[11.5px] text-text-faint line-clamp-2 mt-1">
                {q.description}
              </div>
            </button>
          );
        })}
      </div>
    </div>
  );
}
