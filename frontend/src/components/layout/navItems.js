import React from "react";
import {
  LayoutDashboard,
  Briefcase,
  Users,
  Layers,
  Award,
  Brain,
  BarChart3,
  Calendar,
  Video,
  UserCheck,
  ShieldCheck,
  FileText,
  KeyRound,
  HelpCircle,
  LogOut,
} from "lucide-react";

// Build the sidebar items from the role's enabled modules (grouped configuration).
export function buildGroupedNavItems({ modules, isManagement }) {
  const mods = new Set(modules && modules.length ? modules : ["dashboard"]);
  const has = (m) => mods.has(m);

  return [
    {
      title: "WORKSPACE",
      items: [
        { key: "dashboard", label: "Overview", icon: LayoutDashboard },
        has("requirements") ? { key: "requirements", label: isManagement ? "Requirements" : "Assigned Requirements", icon: Briefcase } : null,
        has("candidates") ? { key: "candidates", label: "Candidates", icon: Users } : null,
        (has("applications") || (isManagement && has("candidates"))) ? { key: "applications", label: "Applications", icon: Layers } : null,
        (has("rate_cards") || (isManagement && has("candidates"))) ? { key: "rate-cards", label: "Offers & Rate Cards", icon: Award } : null,
        has("profile_analysis") ? { key: "profile-analysis", label: "AI Profile Analysis", icon: Brain } : null,
        has("calendar") ? { key: "calendar", label: "Calendar", icon: Calendar } : null,
        // interview_feedback (P1): a panelist has no Calendar but still needs the
        // interviews they sit on, to give feedback.
        (has("calendar") || has("interview_feedback") || has("interviews") || has("interview") || has("my_interviews"))
          ? { key: "my-interviews", label: "My Interviews", icon: Video }
          : null,
      ].filter(Boolean),
    },
    {
      title: "INSIGHTS",
      items: [
        has("analytics") ? { key: "analytics", label: "Analytics", icon: BarChart3 } : null,
        { key: "reports", label: "Reports", icon: FileText },
      ].filter(Boolean),
    },
    {
      title: "ADMINISTRATION",
      items: [
        has("users") ? { key: "recruiters", label: "Recruiters", icon: UserCheck } : null,
        has("users") ? { key: "roles", label: "Roles & Permissions", icon: ShieldCheck } : null,
        has("audit") ? { key: "audit", label: "Audit Log", icon: FileText } : null,
      ].filter(Boolean),
    },
    {
      title: "PLATFORM",
      items: [
        { key: "settings", label: "Settings", icon: HelpCircle, tag: "Soon" },
      ].filter(Boolean),
    },
  ];
}

export function buildBottomItems() {
  return [
    { key: "change-password", label: "Change Password", icon: KeyRound, action: true },
    { key: "help", label: "Help & Support", icon: HelpCircle },
    { key: "logout", label: "Logout", icon: LogOut, action: true },
  ];
}

// Human-readable topbar title for a route key.
const NESTED_TITLES = [
  [/^requirements\/new$/, "post requirement"],
  [/^requirements\/.+\/edit$/, "edit requirement"],
  [/^requirements\/.+\/report$/, "requirement report"],
  [/^candidates\/new$/, "add candidate"],
  [/^candidates\/.+\/edit$/, "edit candidate"],
];

export const titleForKey = (key) => {
  const path = (key || "").replace(/^\/+/, "");
  const match = NESTED_TITLES.find(([re]) => re.test(path));
  if (match) return match[1];
  return path.split("/")[0].replace(/-/g, " ");
};
