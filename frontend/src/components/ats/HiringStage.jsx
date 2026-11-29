import React from "react";
import { Check } from "lucide-react";

const STAGES = ["Applied", "Screening", "Interview", "Offer", "Hired"];

export function HiringStage({ currentStage = "Applied" }) {
  const currentIndex = STAGES.findIndex(
    (s) => s.toLowerCase() === currentStage.toLowerCase()
  );
  const activeIdx = currentIndex >= 0 ? currentIndex : 0;

  return (
    <div className="w-full flex items-center justify-between gap-1 py-2">
      {STAGES.map((stage, i) => {
        const isDone = i < activeIdx;
        const isCurrent = i === activeIdx;
        return (
          <React.Fragment key={stage}>
            <div className="flex flex-col items-center gap-1">
              <div
                className={`w-6 h-6 rounded-full flex items-center justify-center text-xs font-bold transition-colors ${
                  isDone
                    ? "bg-emerald-500 text-white"
                    : isCurrent
                    ? "bg-indigo-600 text-white shadow-sm ring-2 ring-indigo-500/20"
                    : "bg-surface-2 text-text-faint border border-border"
                }`}
              >
                {isDone ? <Check className="w-3.5 h-3.5" /> : i + 1}
              </div>
              <span
                className={`text-[11px] font-semibold ${
                  isCurrent
                    ? "text-indigo-600 dark:text-indigo-400 font-bold"
                    : "text-text-faint"
                }`}
              >
                {stage}
              </span>
            </div>
            {i < STAGES.length - 1 && (
              <div
                className={`flex-1 h-0.5 transition-colors ${
                  i < activeIdx ? "bg-emerald-500" : "bg-border"
                }`}
              />
            )}
          </React.Fragment>
        );
      })}
    </div>
  );
}

export default HiringStage;
