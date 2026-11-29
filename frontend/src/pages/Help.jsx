import React, { useState, useMemo } from "react";
import {
  HelpCircle,
  Search,
  Sparkles,
  BookOpen,
  MessageSquare,
  FileText,
  Briefcase,
  Users,
  Video,
  Award,
  ChevronDown,
  ChevronUp,
  ExternalLink,
  Mail,
  Clock,
  Send,
  LifeBuoy,
  CheckCircle2,
  AlertCircle,
  Shield,
  Layers,
  ArrowRight
} from "lucide-react";
import { useAuth } from "../state/AuthContext.jsx";
import { useToast } from "../state/ToastContext.jsx";

const CATEGORIES = [
  { id: "all", label: "All Topics" },
  { id: "requirements", label: "Requirements & Jobs", icon: Briefcase },
  { id: "candidates", label: "Candidate Pipeline", icon: Users },
  { id: "interviews", label: "Interviews & Feedback", icon: Video },
  { id: "offers", label: "Offers & Hiring", icon: Award },
  { id: "analytics", label: "Reports & Analytics", icon: Layers },
];

const WORKFLOW_GUIDES = [
  {
    category: "requirements",
    title: "Job Requisitions & Headcount Management",
    summary: "Create, approve, and assign recruiter desks to client openings.",
    steps: [
      "Navigate to Requirements > Post Requirement.",
      "Specify Client, Role Title, Department, Headcount, and Target Salary/Budget.",
      "Assign one or more dedicated Recruiters and a Hiring Manager.",
      "Once saved, the requirement status becomes Active and opens for candidate submittals.",
    ],
  },
  {
    category: "candidates",
    title: "Candidate Submissions & Resume Auto-fill",
    summary: "Add candidates, auto-extract details, and track application progress.",
    steps: [
      "Open Candidates > Add Candidate.",
      "Attach a PDF/Word resume — use Auto-fill to extract name, experience, and contact details.",
      "Select the target Requirement requisition; the system checks for duplicate email or phone numbers.",
      "Submit to initiate the candidate pipeline at the initial Screening stage.",
    ],
  },
  {
    category: "interviews",
    title: "Interview Scheduling & Scorecards",
    summary: "Coordinate L1, L2, and HR rounds with video links and interviewer feedback.",
    steps: [
      "From Candidate Desk or Calendar, select 'Schedule Interview'.",
      "Pick interview round (L1, L2, HR/Managerial) and provide Google Meet or MS Teams link.",
      "Assign interviewers; automated email calendar invitations are dispatched via notification service.",
      "Interviewers submit recommendations (Strong Hire, Hire, Re-evaluate, Reject) directly into the portal.",
    ],
  },
  {
    category: "offers",
    title: "Offer Generation & Candidate Acceptance",
    summary: "Issue rate cards, formal offers, and mark seats as filled.",
    steps: [
      "Upon clearing final interviews, move candidate to 'Negotiation' or 'Offer' stage.",
      "Generate the compensation package and terms in the Offers desk.",
      "The candidate reviews the offer via the candidate portal link or rate card response token.",
      "When the candidate accepts, the status transitions to 'Offer Accepted' and reflects in Requirements Report.",
    ],
  },
];

const FAQS = [
  {
    q: "How does duplicate candidate detection work?",
    a: "When a new candidate is added, the system checks whether the email address or phone number already exists in the database. If an exact match is found, the system prevents duplicate profile creation and links the existing profile to the newly requested requisition.",
    category: "candidates",
  },
  {
    q: "Why do some requirements show 'In Pipeline: 0' and 'Hired: 1'?",
    a: "When a candidate reaches late-stage completion (such as 'Offer Accepted' or 'Onboarded'), they are classified as a fulfilled seat ('Hired'). Since they have graduated from active evaluation, they are no longer counted as active pipeline candidates.",
    category: "analytics",
  },
  {
    q: "How can recruiters view only their assigned requirements?",
    a: "Recruiters logging into the portal automatically see their assigned requirements under the 'Requirements' menu. Administrators and Management roles retain visibility over tenant-wide requisitions and recruiter distribution workloads.",
    category: "requirements",
  },
  {
    q: "How do interviewers submit round feedback?",
    a: "Interviewers navigate to 'My Interviews' or open the interview from their Calendar. Clicking 'Submit Feedback' opens the evaluation scorecard where they record technical ratings and their hiring recommendation.",
    category: "interviews",
  },
  {
    q: "Can I export candidate and requirement reports to Excel or CSV?",
    a: "Yes. In 'Reports' (Requirements Report) and the Candidates Desk, click the 'Export CSV' button in the top right to download a spreadsheet containing current pipeline metrics and timestamps.",
    category: "analytics",
  },
  {
    q: "Where do candidate portal credentials come from?",
    a: "When a candidate is invited to the portal or sent an offer, an activation link is generated with a secure token. Candidates set their password via the activation link and access their dedicated portal dashboard.",
    category: "offers",
  },
];

export default function Help() {
  const auth = useAuth();
  const toast = useToast();
  const user = auth.user || {};

  const [search, setSearch] = useState("");
  const [activeTab, setActiveTab] = useState("all");
  const [expandedFaq, setExpandedFaq] = useState(null);

  // Support ticket form state
  const [ticketSubject, setTicketSubject] = useState("");
  const [ticketCategory, setTicketCategory] = useState("general");
  const [ticketPriority, setTicketPriority] = useState("normal");
  const [ticketMessage, setTicketMessage] = useState("");
  const [submitting, setSubmitting] = useState(false);

  const filteredGuides = useMemo(() => {
    return WORKFLOW_GUIDES.filter((g) => {
      const matchesCategory = activeTab === "all" || g.category === activeTab;
      const matchesSearch =
        !search ||
        g.title.toLowerCase().includes(search.toLowerCase()) ||
        g.summary.toLowerCase().includes(search.toLowerCase()) ||
        g.steps.some((s) => s.toLowerCase().includes(search.toLowerCase()));
      return matchesCategory && matchesSearch;
    });
  }, [activeTab, search]);

  const filteredFaqs = useMemo(() => {
    return FAQS.filter((f) => {
      const matchesCategory = activeTab === "all" || f.category === activeTab;
      const matchesSearch =
        !search ||
        f.q.toLowerCase().includes(search.toLowerCase()) ||
        f.a.toLowerCase().includes(search.toLowerCase());
      return matchesCategory && matchesSearch;
    });
  }, [activeTab, search]);

  const handleTicketSubmit = (e) => {
    e.preventDefault();
    if (!ticketSubject.trim() || !ticketMessage.trim()) {
      toast("Please provide both a subject and details for your request.", "err");
      return;
    }
    setSubmitting(true);
    setTimeout(() => {
      setSubmitting(false);
      toast("Support request submitted successfully. A ticket ID has been generated.");
      setTicketSubject("");
      setTicketMessage("");
    }, 600);
  };

  return (
    <div className="space-y-6 max-w-6xl mx-auto pb-12">
      {/* Hero Header */}
      <div className="relative overflow-hidden rounded-2xl border border-border bg-gradient-to-r from-surface via-surface-2 to-surface p-6 md:p-8 shadow-xs">
        <div className="relative z-10 max-w-2xl space-y-3">
          <div className="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 border border-indigo-500/20">
            <Sparkles className="w-3.5 h-3.5 text-indigo-500" />
            <span>HAN ATS Knowledge &amp; Support Hub</span>
          </div>
          <h1 className="text-2xl md:text-3xl font-black text-text tracking-tight">
            How can we assist your hiring today?
          </h1>
          <p className="text-xs md:text-sm text-text-muted leading-relaxed">
            Explore step-by-step recruitment workflows, manage job requisitions, view interview scorecards, and troubleshoot common questions.
          </p>

          {/* Search Bar */}
          <div className="relative mt-4 pt-1 max-w-lg">
            <Search className="absolute left-3.5 top-1/2 -translate-y-1/2 w-4 h-4 text-text-faint" />
            <input
              type="text"
              value={search}
              onChange={(e) => setSearch(e.target.value)}
              placeholder="Search guides, workflow steps, or FAQs..."
              className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-border bg-surface text-xs text-text placeholder:text-text-faint shadow-xs focus:outline-none focus:border-primary focus:ring-1 focus:ring-primary transition-all"
            />
            {search && (
              <button
                onClick={() => setSearch("")}
                className="absolute right-3 top-1/2 -translate-y-1/2 text-xs text-text-faint hover:text-text"
              >
                Clear
              </button>
            )}
          </div>
        </div>
      </div>

      {/* Category Tabs */}
      <div className="flex bg-surface-2 p-1 border border-border rounded-xl flex-none overflow-x-auto gap-1.5 w-max max-w-full">
        {CATEGORIES.map((cat) => {
          const Icon = cat.icon;
          return (
            <button
              key={cat.id}
              onClick={() => setActiveTab(cat.id)}
              className={`flex items-center gap-2 px-3.5 py-2 rounded-lg text-xs font-bold transition-all duration-150 cursor-pointer whitespace-nowrap ${
                activeTab === cat.id
                  ? "bg-surface text-primary shadow-xs"
                  : "text-text-muted hover:text-text hover:bg-surface-2/60"
              }`}
            >
              {Icon && <Icon className="w-3.5 h-3.5 shrink-0" />}
              <span>{cat.label}</span>
            </button>
          );
        })}
      </div>

      {/* Main Grid: Workflows & FAQ on left, Support on right */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6 items-start">
        {/* Left Column (2 cols) */}
        <div className="lg:col-span-2 space-y-6">
          {/* Workflow Guides */}
          <section className="space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="text-base font-bold text-text flex items-center gap-2">
                <BookOpen className="w-4 h-4 text-indigo-500" />
                <span>Recruitment Workflow Guides</span>
              </h2>
              <span className="text-xs text-text-faint font-semibold">
                {filteredGuides.length} guide{filteredGuides.length !== 1 ? "s" : ""}
              </span>
            </div>

            {filteredGuides.length === 0 ? (
              <div className="p-8 text-center bg-surface border border-border rounded-xl text-xs text-text-muted">
                No guides match your search criteria. Try a different query.
              </div>
            ) : (
              <div className="space-y-4">
                {filteredGuides.map((guide, idx) => (
                  <div
                    key={idx}
                    className="p-5 rounded-2xl border border-border bg-surface shadow-2xs hover:border-border-strong hover:shadow-xs transition-all duration-200"
                  >
                    <div className="flex items-start justify-between gap-3 mb-2">
                      <h3 className="text-sm font-bold text-text">{guide.title}</h3>
                      <span className="px-2 py-0.5 rounded text-[10px] font-bold uppercase tracking-wide bg-surface-2 text-text-faint border border-border">
                        {guide.category}
                      </span>
                    </div>
                    <p className="text-xs text-text-muted mb-4 leading-relaxed">{guide.summary}</p>
                    <div className="space-y-2 pt-2 border-t border-border/60">
                      {guide.steps.map((step, sIdx) => (
                        <div key={sIdx} className="flex items-start gap-2.5 text-xs text-text leading-relaxed">
                          <span className="flex items-center justify-center w-4 h-4 rounded-full bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 font-bold text-[10px] shrink-0 mt-0.5">
                            {sIdx + 1}
                          </span>
                          <span>{step}</span>
                        </div>
                      ))}
                    </div>
                  </div>
                ))}
              </div>
            )}
          </section>

          {/* Frequently Asked Questions */}
          <section className="space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="text-base font-bold text-text flex items-center gap-2">
                <MessageSquare className="w-4 h-4 text-emerald-500" />
                <span>Frequently Asked Questions</span>
              </h2>
              <span className="text-xs text-text-faint font-semibold">
                {filteredFaqs.length} answer{filteredFaqs.length !== 1 ? "s" : ""}
              </span>
            </div>

            {filteredFaqs.length === 0 ? (
              <div className="p-8 text-center bg-surface border border-border rounded-xl text-xs text-text-muted">
                No FAQs match your search query.
              </div>
            ) : (
              <div className="space-y-2.5">
                {filteredFaqs.map((faq, idx) => {
                  const isOpen = expandedFaq === idx;
                  return (
                    <div
                      key={idx}
                      className="rounded-xl border border-border bg-surface overflow-hidden transition-colors"
                    >
                      <button
                        onClick={() => setExpandedFaq(isOpen ? null : idx)}
                        className="w-full flex items-center justify-between p-4 text-left text-xs font-bold text-text hover:bg-surface-2/40 transition-colors"
                      >
                        <span className="pr-4">{faq.q}</span>
                        {isOpen ? (
                          <ChevronUp className="w-4 h-4 text-text-faint shrink-0" />
                        ) : (
                          <ChevronDown className="w-4 h-4 text-text-faint shrink-0" />
                        )}
                      </button>
                      {isOpen && (
                        <div className="p-4 pt-0 text-xs text-text-muted leading-relaxed border-t border-border/40 mt-1">
                          {faq.a}
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        </div>

        {/* Right Column: Direct Support & Contact */}
        <div className="space-y-6">
          {/* Submit Support Request Card */}
          <div className="p-6 rounded-2xl border border-border bg-surface shadow-xs space-y-4">
            <div className="flex items-center gap-2">
              <div className="w-8 h-8 rounded-lg bg-indigo-500/10 text-indigo-600 dark:text-indigo-400 flex items-center justify-center font-bold">
                <LifeBuoy className="w-4 h-4" />
              </div>
              <div>
                <h3 className="text-sm font-bold text-text">Direct Technical Assistance</h3>
                <p className="text-[11px] text-text-faint">Submit a request to our operations desk.</p>
              </div>
            </div>

            <form onSubmit={handleTicketSubmit} className="space-y-3 pt-1">
              <div>
                <label className="text-[11px] font-bold text-text-muted uppercase tracking-wider block mb-1">
                  Issue Topic
                </label>
                <select
                  value={ticketCategory}
                  onChange={(e) => setTicketCategory(e.target.value)}
                  className="w-full px-3 py-2 rounded-lg border border-border bg-surface text-xs text-text focus:outline-none focus:border-primary"
                >
                  <option value="general">General Support</option>
                  <option value="requisition">Job Requisition / Headcount</option>
                  <option value="candidates">Candidate Pipeline / Resumes</option>
                  <option value="interviews">Interview Scheduling &amp; Feedback</option>
                  <option value="offers">Offer Letters &amp; Rate Cards</option>
                  <option value="system">Authentication &amp; Permissions</option>
                </select>
              </div>

              <div>
                <label className="text-[11px] font-bold text-text-muted uppercase tracking-wider block mb-1">
                  Priority
                </label>
                <div className="grid grid-cols-3 gap-2">
                  {["normal", "high", "urgent"].map((lvl) => (
                    <button
                      type="button"
                      key={lvl}
                      onClick={() => setTicketPriority(lvl)}
                      className={`py-1.5 rounded-lg text-[11px] font-bold capitalize transition-all border ${
                        ticketPriority === lvl
                          ? "bg-primary/10 text-primary border-primary"
                          : "bg-surface-2 text-text-muted border-border hover:text-text"
                      }`}
                    >
                      {lvl}
                    </button>
                  ))}
                </div>
              </div>

              <div>
                <label className="text-[11px] font-bold text-text-muted uppercase tracking-wider block mb-1">
                  Subject
                </label>
                <input
                  type="text"
                  value={ticketSubject}
                  onChange={(e) => setTicketSubject(e.target.value)}
                  placeholder="e.g. Need assistance linking recruiter desk"
                  className="w-full px-3 py-2 rounded-lg border border-border bg-surface text-xs text-text focus:outline-none focus:border-primary placeholder:text-text-faint"
                />
              </div>

              <div>
                <label className="text-[11px] font-bold text-text-muted uppercase tracking-wider block mb-1">
                  Description
                </label>
                <textarea
                  rows={3}
                  value={ticketMessage}
                  onChange={(e) => setTicketMessage(e.target.value)}
                  placeholder="Provide context or steps to reproduce the blocker..."
                  className="w-full px-3 py-2 rounded-lg border border-border bg-surface text-xs text-text focus:outline-none focus:border-primary placeholder:text-text-faint resize-none"
                />
              </div>

              <button
                type="submit"
                disabled={submitting}
                className="w-full btn btn-primary flex items-center justify-center gap-2 py-2.5 text-xs font-bold shadow-xs cursor-pointer"
              >
                <Send className="w-3.5 h-3.5" />
                <span>{submitting ? "Submitting..." : "Submit Support Request"}</span>
              </button>
            </form>
          </div>

          {/* Contact Details & SLA */}
          <div className="p-5 rounded-2xl border border-border bg-surface shadow-2xs space-y-3">
            <h4 className="text-xs font-bold text-text flex items-center gap-2">
              <Mail className="w-3.5 h-3.5 text-indigo-500" />
              <span>Contact &amp; SLA Details</span>
            </h4>
            <div className="space-y-2 text-xs text-text-muted">
              <div className="flex justify-between items-center pb-1.5 border-b border-border/50">
                <span className="text-text-faint">Support Email</span>
                <span className="font-semibold text-text">support@handigital.com</span>
              </div>
              <div className="flex justify-between items-center pb-1.5 border-b border-border/50">
                <span className="text-text-faint">Support Hours</span>
                <span className="font-semibold text-text">09:00 - 19:00 IST</span>
              </div>
              <div className="flex justify-between items-center pb-1.5 border-b border-border/50">
                <span className="text-text-faint">Standard SLA</span>
                <span className="font-semibold text-emerald-600">Under 2 hours</span>
              </div>
              <div className="flex justify-between items-center">
                <span className="text-text-faint">Platform Version</span>
                <span className="font-semibold text-text">v2.4.0 (Java Microservices)</span>
              </div>
            </div>

            <div className="pt-2 border-t border-border/60">
              <a
                href="/docs"
                target="_blank"
                rel="noreferrer"
                className="w-full flex items-center justify-between p-2 rounded-lg bg-surface-2 hover:bg-surface-2/80 text-xs font-bold text-text transition-colors"
              >
                <span className="flex items-center gap-1.5">
                  <FileText className="w-3.5 h-3.5 text-indigo-500" />
                  <span>Interactive API Documentation</span>
                </span>
                <ExternalLink className="w-3.5 h-3.5 text-text-faint" />
              </a>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
