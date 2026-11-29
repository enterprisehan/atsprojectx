import React from "react";

const colors = [
  "from-blue-500 to-indigo-600 bg-indigo-500/10 text-indigo-600 dark:text-indigo-400",
  "from-violet-500 to-purple-600 bg-violet-500/10 text-violet-600 dark:text-violet-400",
  "from-fuchsia-500 to-pink-600 bg-pink-500/10 text-pink-600 dark:text-pink-400",
  "from-amber-500 to-orange-600 bg-amber-500/10 text-amber-600 dark:text-amber-400",
  "from-emerald-500 to-green-600 bg-emerald-500/10 text-emerald-600 dark:text-emerald-400",
  "from-cyan-500 to-teal-600 bg-cyan-500/10 text-cyan-600 dark:text-cyan-400"
];

export default function BarChart({ items, labelW = 150, emptyMsg = "No data yet." }) {
  if (!items.length) return <p className="text-xs text-text-faint py-4">{emptyMsg}</p>;
  const max = Math.max(1, ...items.map((i) => i.count));
  return items.map((i, idx) => {
    const label = String(i.label);
    const colorStyle = colors[idx % colors.length];
    const [gradientClass, badgeClass] = colorStyle.split(" bg-");
    const colorBase = badgeClass.split(" ")[0];

    return (
      <div key={idx} className="flex items-center gap-3 py-1.5 group" title={`${label}: ${i.count}${i.note ? ` (${i.note})` : ""}`}>
        <div style={{ width: labelW, flex: "none" }} className="text-xs text-text-muted font-semibold truncate flex items-center gap-2">
          <span className={`w-1.5 h-1.5 rounded-full shrink-0 bg-${colorBase.replace("-600", "-500").replace("-400", "-500").replace("/10", "")}`} />
          <span>{label}</span>
        </div>
        <div className="flex-1 bg-surface-2 h-3 rounded-full overflow-hidden border border-border/40 relative">
          <div
            style={{ width: `${(i.count / max) * 100}%` }}
            className={`h-full bg-gradient-to-r ${gradientClass} rounded-full transition-all duration-500 ease-out`}
          />
        </div>
        <strong className="text-xs text-text font-bold w-8 text-right shrink-0">{i.count}</strong>
        {i.note !== undefined && (
          <span className={`text-[9px] font-black px-1.5 py-0.5 rounded bg-${colorBase} text-${badgeClass.split(" ")[1]} w-11 text-center shrink-0`}>
            {i.note}
          </span>
        )}
      </div>
    );
  });
}

