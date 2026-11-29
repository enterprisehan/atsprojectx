import React from "react";
import { Award } from "lucide-react";

export function ScoreCard({ score = 85, label = "Skill Match Score", skills = [] }) {
  const percentage = Math.max(0, Math.min(100, score));

  return (
    <div className="p-4 rounded-xl border border-border bg-surface shadow-sm space-y-3">
      <div className="flex items-center justify-between">
        <span className="text-xs font-bold text-text-muted flex items-center gap-1.5">
          <Award className="w-4 h-4 text-indigo-500" />
          {label}
        </span>
        <span className="text-lg font-black text-indigo-600 dark:text-indigo-400">
          {percentage}%
        </span>
      </div>

      <div className="w-full h-2 rounded-full bg-surface-2 overflow-hidden">
        <div
          className="h-full rounded-full bg-gradient-to-r from-indigo-500 to-violet-500 transition-all duration-300"
          style={{ width: `${percentage}%` }}
        />
      </div>

      {skills.length > 0 && (
        <div className="flex flex-wrap gap-1 pt-1">
          {skills.map((s, i) => (
            <span
              key={i}
              className="px-2 py-0.5 rounded-md text-[11px] font-semibold bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border border-indigo-500/20"
            >
              {s}
            </span>
          ))}
        </div>
      )}
    </div>
  );
}

export default ScoreCard;
