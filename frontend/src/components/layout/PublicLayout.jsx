import React from "react";
import logo from "../../assets/logo.png";

// Shell for unauthenticated, token-gated candidate pages (JD confirmation,
// logistics, offer review, rate card). Deliberately NOT Shell.jsx: a
// candidate holding only a link must never see internal ATS navigation,
// sidebars, or any other staff-facing chrome. Built from the same design
// tokens as the rest of the app (var(--surface)/var(--border) via the
// Tailwind classes below) so it still looks like this product, just without
// the internal shell around it — mirrors AuthLayout.jsx's centered-card
// pattern, widened for content heavier than a login form.
export function PublicLayout({ children, maxWidth = "max-w-lg" }) {
  return (
    <div className="min-h-screen w-full flex flex-col items-center justify-center p-4 bg-bg">
      <div className={`w-full ${maxWidth} flex flex-col items-center text-center gap-2 mb-6`}>
        <img src={logo} alt="HAN Digital" className="h-9 w-auto object-contain" />
        <p className="text-xs text-text-muted">Talent Hiring Portal</p>
      </div>
      <div className={`w-full ${maxWidth} p-6 sm:p-8 rounded-2xl border border-border bg-surface shadow-lg`}>
        {children}
      </div>
      <p className="text-center text-[11px] text-text-faint pt-6">
        This is a secure, single-use link sent to you by HAN Digital. If you
        did not expect this email, you can safely ignore it.
      </p>
    </div>
  );
}

export default PublicLayout;
