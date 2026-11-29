import React from "react";
import {
  Activity,
  CheckCircle2,
  AlertTriangle,
  Layers,
} from "lucide-react";

const colorMap = {
  indigo: "bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border-indigo-500/20",
  emerald: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20",
  rose: "bg-rose-500/10 text-rose-600 dark:text-rose-400 border-rose-500/20",
  amber: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20",
  cyan: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-400 border-cyan-500/20",
  blue: "bg-blue-500/10 text-blue-600 dark:text-blue-400 border-blue-500/20",
  gray: "bg-surface-2 text-text-muted border-border",
};

const bgGlowMap = {
  indigo: "bg-indigo-500",
  emerald: "bg-emerald-500",
  rose: "bg-rose-500",
  cyan: "bg-cyan-500",
};

export function AuditOverviewCards({ events = [], loading = false }) {
  const total = events.length;
  const successful = events.filter((e) => (e.outcome || "SUCCESS").toUpperCase() === "SUCCESS").length;
  const failed = events.filter((e) => {
    const o = (e.outcome || "").toUpperCase();
    return o === "FAILED" || o === "FAILURE";
  }).length;
  
  const uniqueServices = new Set(
    events.map((e) => e.source_service || e.module || "Unknown").filter(Boolean)
  ).size;

  const cards = [
    {
      title: "Active Batch Events",
      value: total,
      sub: "Records in current view",
      icon: Activity,
      color: "indigo",
    },
    {
      title: "Successful Actions",
      value: successful,
      sub: total > 0 ? `${Math.round((successful / total) * 100)}% verified operations` : "100% verified operations",
      icon: CheckCircle2,
      color: "emerald",
    },
    {
      title: "Failed Actions",
      value: failed,
      sub: failed > 0 ? `${failed} exceptions detected` : "Clean execution run",
      icon: AlertTriangle,
      color: failed > 0 ? "rose" : "indigo",
    },
    {
      title: "Participating Services",
      value: uniqueServices,
      sub: "Active microservices",
      icon: Layers,
      color: "cyan",
    },
  ];

  return (
    <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
      {cards.map((card, index) => {
        const Icon = card.icon;
        return (
          <div
            key={index}
            className="p-5 rounded-2xl border border-border bg-surface shadow-xs flex flex-col justify-between hover:border-border-strong hover:shadow-md transition-all duration-200 relative overflow-hidden group"
          >
            {/* Subtle glow circle matching Dashboard.jsx */}
            <div
              className={`absolute -right-6 -bottom-6 w-16 h-16 rounded-full blur-xl opacity-15 transition-all duration-300 group-hover:scale-150 ${
                bgGlowMap[card.color] || bgGlowMap.indigo
              }`}
            />

            <div>
              {/* Icon badge */}
              <div
                className={`w-9 h-9 rounded-xl flex items-center justify-center border mb-3 ${
                  colorMap[card.color] || colorMap.indigo
                } shadow-2xs`}
              >
                <Icon className="w-5 h-5" />
              </div>

              {/* Metric info */}
              <div>
                <span className="text-[10px] font-black text-text-faint uppercase tracking-wider block">
                  {card.title}
                </span>
                <span className="text-2xl font-black text-text tracking-tight block mt-1">
                  {loading ? <span className="opacity-40 animate-pulse text-xl">...</span> : card.value}
                </span>
              </div>
            </div>

            {/* Subtext */}
            <div className="mt-3 pt-2.5 border-t border-border/50">
              <span className="text-[11px] text-text-faint font-medium block">
                {card.sub}
              </span>
            </div>
          </div>
        );
      })}
    </div>
  );
}
