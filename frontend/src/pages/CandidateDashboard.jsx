import React, { useMemo, useState } from "react";
import { useNavigate } from "react-router-dom";
import { useAuth } from "../state/AuthContext.jsx";
import { useTheme } from "../state/ThemeContext.jsx";
import { useAsync } from "../hooks/useAsync.js";
import { api, unwrap } from "../lib/api.js";
import { StatusBadge } from "../components/ats/StatusBadge.jsx";
import { Button } from "../components/ui/Button.jsx";
import { CardSkeleton } from "../components/ui/Skeletons.jsx";
import { ErrorBox, EmptyBox } from "../components/ui/primitives.jsx";
import {
  LogOut,
  User,
  RefreshCw,
  ChevronRight,
  Briefcase,
  AlertCircle,
  CheckCircle2,
  Clock,
  Building2,
  Calendar,
  Sparkles,
  Search,
  FileText,
  Mail,
  ShieldCheck,
  Award,
  ArrowRight,
  HelpCircle,
  ExternalLink,
  Layers,
  MapPin,
  Sun,
  Moon,
  Star
} from "lucide-react";
import logo from "../assets/logo.png";

export default function CandidateDashboard() {
  const { user, logout } = useAuth();
  const themeContext = useTheme();
  const theme = themeContext?.theme || "dark";
  const toggleTheme = themeContext?.toggle || (() => {});
  const navigate = useNavigate();

  const [activeTab, setActiveTab] = useState("all");
  const [activeNav, setActiveNav] = useState("Dashboard");
  const [searchQuery, setSearchQuery] = useState("");

  const { data, loading, error, refresh } = useAsync(async () => {
    const res = await api.get("/applications/my-applications");
    return unwrap(res) || [];
  }, []);

  const applications = Array.isArray(data) ? data : [];

  // Status classification
  const inProgressStatuses = new Set([
    "APPLIED", "SCREENING", "SCREENING_SELECTED", "SHORTLISTED", "UNDER_REVIEW",
    "INTERVIEW", "L1_SCHEDULE", "L2_SCHEDULE", "IN_REVIEW", "PENDING", "FINAL_REVIEW"
  ]);

  const offerStatuses = new Set([
    "OFFER_EXTENDED", "RATE_CARD_SENT", "NEGOTIATION", "OFFER_DISCUSSION", "ACTION_REQUIRED", "SELECTED"
  ]);

  const onboardingStatuses = new Set([
    "OFFER_ACCEPTED", "CONFIRMED", "HIRED", "RATE_CARD_ACCEPTED",
    "ON_BOARDED", "MOVED_TO_HRMS", "MOVED_TO_FREELANCER"
  ]);

  // Primary active application for side panel highlight (prefer confirmed/selected)
  const primaryApp = useMemo(() => {
    return (
      applications.find((a) => onboardingStatuses.has(a.status)) ||
      applications.find((a) => a.pendingOffer || a.awaitingConfirmation || a.status === "SELECTED" || offerStatuses.has(a.status)) ||
      applications[0] ||
      null
    );
  }, [applications]);

  const candidateName = primaryApp?.candidateName || user?.name || user?.username || "Candidate";
  const candidateId = primaryApp?.candidateId || user?.candidateId || user?.id || "—";

  const initials = useMemo(() => {
    if (!candidateName) return "C";
    return candidateName
      .trim()
      .split(/\s+/)
      .map((p) => p[0])
      .slice(0, 2)
      .join("")
      .toUpperCase();
  }, [candidateName]);

  const isOnboarding = (a) => onboardingStatuses.has(a.status);
  const isPendingOffer = (a) => (Boolean(a.pendingOffer) || Boolean(a.awaitingConfirmation) || offerStatuses.has(a.status) || a.status === "SELECTED") && !isOnboarding(a);
  const isInProgress = (a) => !isOnboarding(a) && !isPendingOffer(a) && a.status !== "REJECTED" && a.status !== "NOT_SELECTED";

  const inProgressCount = applications.filter(isInProgress).length;
  const offersCount = applications.filter(isPendingOffer).length;
  const onboardingCount = applications.filter(isOnboarding).length;

  // Filtered applications based on tabs and search query, sorted by most recent first
  const filteredApplications = useMemo(() => {
    return applications
      .filter((app) => {
        // Tab filter
        if (activeTab === "in_progress") {
          if (!isInProgress(app)) return false;
        } else if (activeTab === "offers") {
          if (!isPendingOffer(app)) return false;
        } else if (activeTab === "onboarding") {
          if (!isOnboarding(app)) return false;
        }

        // Search query
        if (!searchQuery.trim()) return true;
        const q = searchQuery.toLowerCase();
        const title = (app.jobTitle || "").toLowerCase();
        const id = (app.jobId || "").toLowerCase();
        const statusText = (app.statusLabel || app.status || "").toLowerCase();
        return title.includes(q) || id.includes(q) || statusText.includes(q);
      })
      .sort((a, b) => {
        const timeA = new Date(a.updatedAt || a.createdAt || 0).getTime();
        const timeB = new Date(b.updatedAt || b.createdAt || 0).getTime();
        return timeB - timeA;
      });
  }, [applications, activeTab, searchQuery]);

  return (
    <div className="min-h-screen bg-bg text-text flex flex-col font-sans antialiased selection:bg-indigo-500 selection:text-white">
      {/* Top Enterprise Navigation Header */}
      <header className="sticky top-0 z-30 border-b border-border bg-surface/95 backdrop-blur-md px-4 sm:px-6 lg:px-8 py-3 shadow-xs">
        <div className="max-w-6xl w-full mx-auto flex items-center justify-between gap-4">
          {/* Logo & Portal Brand */}
          <div className="flex items-center gap-3 sm:gap-4">
            <div className="flex items-center gap-2.5 sm:gap-3">
              <img src={logo} alt="HAN Digital" className="h-7 w-auto object-contain" />
              <div className="h-5 w-px bg-border hidden sm:block" />
              <span className="text-[11px] sm:text-xs font-bold uppercase tracking-wider text-indigo-500 dark:text-indigo-400 bg-indigo-50 dark:bg-indigo-950/60 px-2 sm:px-2.5 py-1 rounded-md border border-indigo-200/60 dark:border-indigo-800/50">
                Candidate Portal
              </span>
            </div>

            {/* Navigation Tabs - Visible across all device sizes */}
            <nav className="flex items-center gap-1 pl-2 sm:pl-3 border-l border-border/80">
              {["Dashboard", "My Applications", "Offers", "Documents"].map((navItem) => (
                <button
                  key={navItem}
                  type="button"
                  onClick={() => {
                    setActiveNav(navItem);
                    if (navItem === "Offers") setActiveTab("offers");
                    else if (navItem === "Documents") setActiveTab("onboarding");
                    else setActiveTab("all");
                  }}
                  className={`px-2.5 sm:px-3 py-1.5 rounded-lg text-xs font-semibold transition-all cursor-pointer ${
                    activeNav === navItem
                      ? "bg-indigo-600 text-white shadow-2xs"
                      : "text-text-muted hover:text-text hover:bg-surface-2"
                  }`}
                >
                  {navItem}
                </button>
              ))}
            </nav>
          </div>

          {/* User Profile, Theme Toggle & Logout */}
          <div className="flex items-center gap-2 sm:gap-3">
            {/* Theme toggle matching ATS */}
            <button
              type="button"
              onClick={toggleTheme}
              title={`Switch to ${theme === "dark" ? "light" : "dark"} mode`}
              className="p-1.5 rounded-xl border border-border bg-surface hover:bg-surface-2 text-text-muted hover:text-text transition-colors cursor-pointer"
            >
              {theme === "dark" ? <Sun className="w-4 h-4 text-amber-400" /> : <Moon className="w-4 h-4 text-indigo-600" />}
            </button>

            <div className="flex items-center gap-2 bg-surface-2/80 border border-border px-2.5 sm:px-3 py-1.5 rounded-xl shadow-2xs">
              <div className="w-7 h-7 rounded-lg bg-gradient-to-tr from-indigo-600 to-violet-600 text-white flex items-center justify-center font-bold text-xs shadow-xs">
                {initials}
              </div>
              <div className="hidden sm:block text-left">
                <p className="font-semibold text-text text-xs leading-tight">
                  {candidateName}
                </p>
                <p className="text-text-muted text-[11px] leading-tight font-mono truncate max-w-[130px]">
                  {user?.email || user?.username}
                </p>
              </div>
            </div>

            <Button
              variant="ghost"
              size="sm"
              icon={LogOut}
              onClick={logout}
              className="text-text-muted hover:text-rose-600 hover:bg-rose-50 dark:hover:bg-rose-950/30 text-xs font-medium h-8 px-2 sm:px-2.5"
              title="Sign Out"
            >
              <span className="hidden sm:inline">Sign Out</span>
            </Button>
          </div>
        </div>
      </header>

      {/* Main Content Area */}
      <main className="flex-1 max-w-6xl w-full mx-auto px-4 sm:px-6 lg:px-8 py-6 space-y-6">
        {/* Figma Hero Welcome Banner */}
        <div className="relative rounded-2xl bg-gradient-to-r from-indigo-700 via-indigo-600 to-violet-700 text-white p-6 sm:p-7 shadow-md shadow-indigo-900/15 overflow-hidden">
          {/* Subtle geometric gradient shapes */}
          <div className="absolute right-0 top-0 w-80 h-80 bg-white/10 rounded-full blur-3xl pointer-events-none -mr-16 -mt-16" />
          <div className="absolute left-1/3 -bottom-10 w-64 h-64 bg-violet-400/15 rounded-full blur-2xl pointer-events-none" />

          <div className="relative z-10 space-y-4">
            <div className="space-y-1.5 max-w-2xl">
              <div className="inline-flex items-center gap-1.5 px-2.5 py-0.5 rounded-full text-[11px] font-bold tracking-wide uppercase bg-white/15 text-indigo-100 border border-white/20 backdrop-blur-md">
                <Sparkles className="w-3.5 h-3.5 text-indigo-200" /> Career Workspace
              </div>
              <h1 className="text-2xl sm:text-3xl font-black tracking-tight text-white flex items-center gap-2">
                <span>Welcome, {candidateName}!</span>
                <span className="text-2xl">👋</span>
              </h1>
              <p className="text-xs sm:text-sm text-indigo-100/90 leading-relaxed font-normal">
                Track your active applications, review commercial rate terms, and manage onboarding milestones in one unified workspace.
              </p>
            </div>

            {/* 4 Stat Metric Cards */}
            <div className="grid grid-cols-2 sm:grid-cols-4 gap-3 pt-1">
              <div className="bg-surface text-text rounded-xl p-3.5 sm:p-4 shadow-sm border border-border">
                <div className="text-2xl font-black text-indigo-600 dark:text-indigo-400 leading-none">
                  {applications.length}
                </div>
                <div className="text-xs font-semibold text-text-muted mt-1.5 flex items-center gap-1">
                  <Briefcase className="w-3.5 h-3.5 text-indigo-500" /> Applications
                </div>
              </div>

              <div className="bg-surface text-text rounded-xl p-3.5 sm:p-4 shadow-sm border border-border">
                <div className="text-2xl font-black text-blue-600 dark:text-blue-400 leading-none">
                  {inProgressCount}
                </div>
                <div className="text-xs font-semibold text-text-muted mt-1.5 flex items-center gap-1">
                  <Clock className="w-3.5 h-3.5 text-blue-500" /> In Progress
                </div>
              </div>

              <div className="bg-surface text-text rounded-xl p-3.5 sm:p-4 shadow-sm border border-border">
                <div className="text-2xl font-black text-amber-600 dark:text-amber-400 leading-none">
                  {offersCount}
                </div>
                <div className="text-xs font-semibold text-text-muted mt-1.5 flex items-center gap-1">
                  <AlertCircle className="w-3.5 h-3.5 text-amber-500" /> Offer / Terms
                </div>
              </div>

              <div className="bg-surface text-text rounded-xl p-3.5 sm:p-4 shadow-sm border border-border">
                <div className="text-2xl font-black text-emerald-600 dark:text-emerald-400 leading-none">
                  {onboardingCount}
                </div>
                <div className="text-xs font-semibold text-text-muted mt-1.5 flex items-center gap-1">
                  <CheckCircle2 className="w-3.5 h-3.5 text-emerald-500" /> Confirmed / Hired
                </div>
              </div>
            </div>
          </div>
        </div>

        {/* Two-Column Layout */}
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
          {/* Main Applications Feed (8 of 12 columns on desktop) */}
          <section className="lg:col-span-8 space-y-4">
            <div className="flex items-center justify-between">
              <div className="flex items-center gap-2">
                <Layers className="w-4 h-4 text-indigo-600 dark:text-indigo-400" />
                <h2 className="text-xs font-bold uppercase tracking-wider text-text">
                  My Job Applications
                </h2>
                <span className="text-xs font-bold px-2 py-0.5 rounded-full bg-indigo-50 dark:bg-indigo-950/60 text-indigo-700 dark:text-indigo-300 border border-indigo-200/60">
                  {filteredApplications.length}
                </span>
              </div>

              <div className="flex items-center gap-2">
                <Button
                  variant="outline"
                  size="sm"
                  icon={RefreshCw}
                  onClick={refresh}
                  className="text-text-muted hover:text-text text-xs h-8 px-3 font-medium bg-surface shadow-2xs"
                >
                  Refresh
                </Button>
              </div>
            </div>

            {/* Filter Pills & Quick Search */}
            <div className="flex flex-col sm:flex-row items-stretch sm:items-center justify-between gap-3 p-3 rounded-2xl bg-surface border border-border shadow-xs">
              <div className="flex items-center gap-1.5 overflow-x-auto pb-1 sm:pb-0">
                {[
                  { key: "all", label: `All (${applications.length})` },
                  { key: "in_progress", label: `In Progress (${inProgressCount})` },
                  { key: "offers", label: `Pending Offers (${offersCount})` },
                  { key: "onboarding", label: `Selected (${onboardingCount})` },
                ].map((tab) => (
                  <button
                    key={tab.key}
                    type="button"
                    onClick={() => {
                      setActiveTab(tab.key);
                      if (tab.key === "offers") setActiveNav("Offers");
                      else if (tab.key === "onboarding") setActiveNav("Documents");
                      else if (tab.key === "all") setActiveNav("Dashboard");
                      else setActiveNav("My Applications");
                    }}
                    className={`px-3 py-1.5 rounded-xl text-xs font-semibold whitespace-nowrap transition-all cursor-pointer ${
                      activeTab === tab.key
                        ? "bg-indigo-600 text-white shadow-2xs"
                        : "bg-surface-2 text-text-muted hover:text-text hover:bg-border/60"
                    }`}
                  >
                    {tab.label}
                  </button>
                ))}
              </div>

              <div className="relative min-w-[200px]">
                <Search className="w-3.5 h-3.5 absolute left-3 top-2.5 text-text-faint pointer-events-none" />
                <input
                  type="text"
                  placeholder="Search applications..."
                  value={searchQuery}
                  onChange={(e) => setSearchQuery(e.target.value)}
                  className="w-full pl-8 pr-3 py-1.5 rounded-xl text-xs bg-surface-2 border border-border text-text placeholder:text-text-faint focus:outline-none focus:ring-1.5 focus:ring-indigo-500"
                />
              </div>
            </div>

            {/* Applications Cards List */}
            {loading ? (
              <div className="space-y-3">
                <CardSkeleton />
                <CardSkeleton />
              </div>
            ) : error ? (
              <ErrorBox err={error} onRetry={refresh} />
            ) : filteredApplications.length === 0 ? (
              <div className="border border-border rounded-2xl bg-surface p-12 text-center shadow-xs">
                <EmptyBox ico="◎" msg="No active job applications found" />
              </div>
            ) : (
              <div className="space-y-3">
                {filteredApplications.map((app) => {
                  const refCode = app.jobId
                    ? `REQ-${app.jobId.slice(0, 8).toUpperCase()}`
                    : "REQ-HAN-DIGITAL";

                  const isConfirmed = Boolean(
                    app.status === "SELECTED" ||
                    app.status === "OFFER_ACCEPTED" ||
                    app.status === "CONFIRMED" ||
                    app.status === "HIRED" ||
                    app.status === "RATE_CARD_ACCEPTED" ||
                    app.status === "ON_BOARDED"
                  );
                  const isOfferExtended = Boolean(app.pendingOffer) && !isConfirmed;
                  const isJdShared = Boolean(app.awaitingConfirmation || app.status === "ACTION_REQUIRED") && !isConfirmed;

                  return (
                    <div
                      key={app.id}
                      onClick={() => navigate(`/candidate/applications/${app.id}`)}
                      className="group relative border border-border/80 rounded-2xl bg-surface p-4.5 sm:p-5 shadow-xs transition-all duration-200 hover:border-indigo-400/80 hover:shadow-md cursor-pointer select-none space-y-3"
                    >
                      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4">
                        {/* Left: Role Icon & Details */}
                        <div className="flex items-start gap-3.5 min-w-0">
                          <div className={`w-11 h-11 rounded-xl flex items-center justify-center shrink-0 transition-transform duration-200 shadow-2xs ${
                            isConfirmed
                              ? "bg-emerald-50 dark:bg-emerald-950/50 text-emerald-600 dark:text-emerald-400 border border-emerald-200/60"
                              : isOfferExtended
                              ? "bg-indigo-600 text-white shadow-indigo-200"
                              : "bg-indigo-50 dark:bg-indigo-950/50 text-indigo-600 dark:text-indigo-400 border border-indigo-200/60"
                          }`}>
                            <Briefcase className="w-5 h-5" />
                          </div>

                          <div className="space-y-1 min-w-0">
                            <div className="flex flex-wrap items-center gap-2">
                              <h3 className="font-bold text-sm sm:text-base text-text group-hover:text-indigo-600 transition-colors truncate">
                                {app.jobTitle || "Job Position"}
                              </h3>

                              {isOfferExtended ? (
                                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-[11px] font-bold bg-amber-50 dark:bg-amber-950/50 text-amber-800 dark:text-amber-300 border border-amber-200 dark:border-amber-800 shadow-2xs animate-pulse">
                                  <Sparkles className="w-3 h-3 text-amber-600" />
                                  Action Required: Offer Extended
                                </span>
                              ) : isConfirmed ? (
                                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-[11px] font-bold bg-emerald-50 dark:bg-emerald-950/60 text-emerald-800 dark:text-emerald-300 border border-emerald-200/80 shadow-2xs">
                                  <CheckCircle2 className="w-3 h-3 text-emerald-600 dark:text-emerald-400" />
                                  Confirmed & Selected
                                </span>
                              ) : isJdShared ? (
                                <span className="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full text-[11px] font-bold bg-indigo-50 dark:bg-indigo-950/50 text-indigo-800 dark:text-indigo-300 border border-indigo-200 dark:border-indigo-800 shadow-2xs">
                                  <AlertCircle className="w-3 h-3 text-indigo-600" />
                                  Action Required: Review Role
                                </span>
                              ) : null}
                            </div>

                            <div className="flex flex-wrap items-center gap-2.5 text-xs text-text-muted font-medium">
                              <span className="font-mono bg-surface-2 text-text px-2 py-0.5 rounded-md text-[11px] border border-border">
                                {refCode}
                              </span>
                              <span>•</span>
                              <span>
                                Applied on{" "}
                                <span className="font-semibold text-text">
                                  {app.createdAt
                                    ? new Date(app.createdAt).toLocaleDateString(undefined, {
                                        year: "numeric",
                                        month: "short",
                                        day: "numeric",
                                      })
                                    : "—"}
                                </span>
                              </span>
                              {app.updatedAt && (
                                <>
                                  <span>•</span>
                                  <span>
                                    Updated{" "}
                                    <span className="font-semibold text-text">
                                      {new Date(app.updatedAt).toLocaleDateString(undefined, {
                                        year: "numeric",
                                        month: "short",
                                        day: "numeric",
                                      })}
                                    </span>
                                  </span>
                                </>
                              )}
                              {app.location && (
                                <>
                                  <span>•</span>
                                  <span className="flex items-center gap-1">
                                    <MapPin className="w-3 h-3 text-text-faint" />
                                    {app.location}
                                  </span>
                                </>
                              )}
                            </div>
                          </div>
                        </div>

                        {/* Right: Stage Badge & View Button */}
                        <div className="flex items-center gap-3 self-end sm:self-center shrink-0">
                          <StatusBadge text={app.statusLabel || app.status} />

                          <button
                            type="button"
                            className={`inline-flex items-center gap-1 px-3.5 py-1.5 rounded-xl text-xs font-semibold transition-all duration-200 shadow-2xs cursor-pointer ${
                              isOfferExtended
                                ? "bg-indigo-600 hover:bg-indigo-700 text-white shadow-indigo-200 hover:shadow-indigo-300"
                                : isConfirmed
                                ? "bg-emerald-600 hover:bg-emerald-700 text-white shadow-emerald-200 hover:shadow-emerald-300"
                                : "bg-surface-2 hover:bg-border text-text border border-border"
                            }`}
                            onClick={(e) => {
                              e.stopPropagation();
                              navigate(`/candidate/applications/${app.id}`);
                            }}
                          >
                            <span>
                              {isOfferExtended
                                ? "Review Offer"
                                : isConfirmed
                                ? "View Journey"
                                : "View"}
                            </span>
                            <ChevronRight className="w-3.5 h-3.5 group-hover:translate-x-0.5 transition-transform" />
                          </button>
                        </div>
                      </div>

                      {/* Real Application Progression Bar */}
                      <div className="flex flex-wrap items-center justify-between gap-2 pt-2.5 border-t border-border/50 text-xs text-text-muted">
                        <div className="flex items-center gap-2">
                          <Award className="w-3.5 h-3.5 text-indigo-500 shrink-0" />
                          <span className="text-text-muted">Requisition Ref:</span>
                          <span className="font-mono font-semibold text-text">
                            {refCode}
                          </span>
                        </div>

                        <div className="flex items-center gap-2 text-[11px] font-medium text-text-muted">
                          {app.experience && (
                            <span>Experience: <strong className="text-text">{app.experience}</strong></span>
                          )}
                          {app.budget && (
                            <>
                              <span>•</span>
                              <span>Terms: <strong className="text-text">{app.budget}</strong></span>
                            </>
                          )}
                        </div>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </section>

          {/* Right Column / Sidebar (4 of 12 columns on desktop) */}
          <aside className="lg:col-span-4 space-y-5">
            {/* Candidate Profile Summary Card */}
            <div className="rounded-2xl border border-border bg-surface p-5 shadow-xs space-y-4">
              <div className="flex items-center gap-3 pb-3 border-b border-border">
                <div className="w-12 h-12 rounded-2xl bg-gradient-to-tr from-indigo-600 to-violet-600 text-white flex items-center justify-center font-bold text-base shadow-sm">
                  {initials}
                </div>
                <div>
                  <h3 className="font-bold text-sm text-text">
                    {candidateName}
                  </h3>
                  <p className="text-xs text-text-muted font-mono truncate max-w-[190px]">
                    {user?.email || user?.username}
                  </p>
                  <span className="inline-flex items-center gap-1 mt-1 text-[10px] font-bold uppercase tracking-wider text-emerald-600 bg-emerald-50 dark:bg-emerald-950/50 px-2 py-0.5 rounded-full border border-emerald-200/60">
                    <ShieldCheck className="w-3 h-3 text-emerald-600" /> Active Candidate
                  </span>
                </div>
              </div>

              <div className="space-y-2 text-xs">
                <div className="flex justify-between py-1 border-b border-border/50 text-text-muted">
                  <span>Candidate ID</span>
                  <span className="font-bold font-mono text-text">
                    #{candidateId}
                  </span>
                </div>
                <div className="flex justify-between py-1 border-b border-border/50 text-text-muted">
                  <span>Applications Filed</span>
                  <span className="font-bold text-text">{applications.length}</span>
                </div>
                <div className="flex justify-between py-1 text-text-muted">
                  <span>Portal Account</span>
                  <span className="font-bold text-emerald-600">Verified</span>
                </div>
              </div>
            </div>


            {/* Active Milestone / Journey Highlight Card */}
            {primaryApp && (
              <div className="rounded-2xl border border-indigo-200/80 dark:border-indigo-900/60 bg-gradient-to-br from-indigo-50/70 to-violet-50/40 dark:from-indigo-950/30 dark:to-surface p-5 shadow-xs space-y-3">
                <div className="flex items-center gap-2 text-indigo-700 dark:text-indigo-400 font-bold text-xs uppercase tracking-wider">
                  <Sparkles className="w-4 h-4" /> Latest Action Item
                </div>

                <div className="space-y-1.5">
                  <div className="text-xs font-semibold text-text">
                    Role: {primaryApp.jobTitle || "Job Position"}
                  </div>
                  <p className="text-xs text-text-muted leading-relaxed">
                    {onboardingStatuses.has(primaryApp.status)
                      ? "🎉 Congratulations! You have been formally confirmed and selected. Your onboarding paperwork and next steps are in progress."
                      : primaryApp.pendingOffer
                      ? "Commercial rate terms have been extended. Review and accept your rate card."
                      : "Your application is currently advancing through screening and interview stages."}
                  </p>
                </div>

                <button
                  type="button"
                  onClick={() => navigate(`/candidate/applications/${primaryApp.id}`)}
                  className="w-full mt-2 py-2 px-3.5 rounded-xl bg-indigo-600 hover:bg-indigo-700 text-white text-xs font-semibold flex items-center justify-center gap-1.5 shadow-xs transition-colors cursor-pointer"
                >
                  <span>Open Application Journey</span>
                  <ArrowRight className="w-3.5 h-3.5" />
                </button>
              </div>
            )}

            {/* Support & Recruiter Contact */}
            <div className="rounded-2xl border border-border bg-surface p-5 shadow-xs space-y-3 text-xs">
              <div className="flex items-center gap-2 font-bold text-text">
                <HelpCircle className="w-4 h-4 text-indigo-600" />
                <span>Need Assistance?</span>
              </div>
              <p className="text-text-muted leading-relaxed">
                Have questions regarding your interview schedules, offer letters, or paperwork submission? Reach out to our talent team:
              </p>
              <div className="p-3 rounded-xl bg-surface-2 border border-border space-y-1 font-mono text-[11px]">
                <div className="flex items-center gap-1.5 text-text">
                  <Mail className="w-3.5 h-3.5 text-indigo-600 shrink-0" />
                  <span>onboarding@handigital.com</span>
                </div>
              </div>
            </div>
          </aside>
        </div>
      </main>
    </div>
  );
}
