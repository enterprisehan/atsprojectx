import { statusColor } from "../../lib/constants.js";

export const Loader = () => <span className="loader" />;
export const CenterLoad = () => (
  <div className="center-load"><span className="loader" /></div>
);
export const Spacer = () => <div className="spacer" />;

export function Badge({ text, color }) {
  const c = color || statusColor(text);
  return <span className={`badge ${c}`}>{text || "—"}</span>;
}

export function EmptyBox({ ico, msg }) {
  return (
    <div className="card">
      <div className="empty"><div className="big">{ico}</div>{msg}</div>
    </div>
  );
}

export function ErrorBox({ err, msg, title, onRetry }) {
  const message = msg || err?.message || (typeof err === "string" ? err : "Failed to load");
  const status = err?.status || err?.response?.status;
  const code = err?.code || err?.response?.data?.error;

  return (
    <div className="card p-5 rounded-xl border border-red-500/20 bg-red-500/5 text-left space-y-3">
      <div className="flex items-start justify-between gap-3 flex-wrap">
        <div className="flex items-center gap-2.5">
          <div className="w-8 h-8 rounded-lg bg-red-500/10 border border-red-500/20 flex items-center justify-center text-red-500 shrink-0 font-bold">
            ⚠
          </div>
          <div>
            <h4 className="text-xs font-bold text-text">
              {title || "Unable to Load Data"}
            </h4>
            <p className="text-[11.5px] text-text-muted">
              The application encountered a problem retrieving or processing this information.
            </p>
          </div>
        </div>
        {(status || code) && (
          <span className="px-2 py-0.5 rounded text-[11px] font-mono font-bold bg-red-500/15 text-red-600 dark:text-red-400 border border-red-500/20">
            {status ? `HTTP ${status}` : ""} {code && code !== status ? `· ${code}` : ""}
          </span>
        )}
      </div>

      <div className="p-3 rounded-lg border border-red-500/15 bg-surface/80 text-xs font-mono text-red-600 dark:text-red-400 break-words leading-relaxed">
        {message}
      </div>

      {onRetry && (
        <div className="pt-1">
          <button
            type="button"
            onClick={onRetry}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-bold rounded-lg bg-surface hover:bg-surface-2 text-text border border-border shadow-xs transition-colors cursor-pointer"
          >
            <span>↻</span>
            <span>Try Again</span>
          </button>
        </div>
      )}
    </div>
  );
}

// A simple proportional bar (matches .meter > span).
export function Meter({ pct, height }) {
  return (
    <div className="meter" style={height ? { height } : undefined}>
      <span style={{ width: `${Math.max(0, Math.min(100, pct))}%` }} />
    </div>
  );
}

export function StatTile({ label, value, sub, c = "indigo", ico = "▪" }) {
  return (
    <div className={`card stat c-${c}`}>
      <div className="stat-ico">{ico}</div>
      <div className="value">{value}</div>
      <div className="label">{label}</div>
      <div className="sub">{sub}</div>
    </div>
  );
}

export function PageHead({ title, children }) {
  return (
    <div className="flex items-center justify-between pb-4 mb-6 border-b border-border">
      <h1 className="text-xl font-bold text-text">{title}</h1>
      <div className="flex items-center gap-2">{children}</div>
    </div>
  );
}
