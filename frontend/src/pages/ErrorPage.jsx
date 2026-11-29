import React, { useState } from "react";
import { useLocation, useNavigate } from "react-router-dom";
import {
  AlertTriangle,
  ShieldAlert,
  FileQuestion,
  RefreshCw,
  Home,
  ArrowLeft,
  ServerCrash,
  Clock,
  WifiOff,
  ChevronDown,
  ChevronUp,
} from "lucide-react";
import { Button } from "../components/ui/Button.jsx";

export function ErrorPage({
  type: propType,
  title: propTitle,
  message: propMessage,
  details: propDetails,
  status: propStatus,
  onRetry: propOnRetry,
}) {
  const navigate = useNavigate();
  const location = useLocation();
  const searchParams = new URLSearchParams(location.search);
  const [showDetails, setShowDetails] = useState(false);

  // Extract values with precedence: Props -> Route State -> Query Params -> Defaults
  const state = location.state || {};
  const type = String(propType || state.type || searchParams.get("type") || "404");
  const status = propStatus || state.status || (type.match(/^\d+$/) ? type : null);
  const details = propDetails || state.details || (state.error ? String(state.error?.stack || state.error?.message || state.error) : null);

  const configs = {
    404: {
      icon: FileQuestion,
      badge: "404 Not Found",
      badgeColor: "amber",
      title: propTitle || state.title || "Page Not Found",
      message:
        propMessage ||
        state.message ||
        "The page or resource you requested does not exist or has been moved.",
      tip: "Double-check the URL path, or use the navigation sidebar to find what you need.",
    },
    403: {
      icon: ShieldAlert,
      badge: "403 Forbidden",
      badgeColor: "rose",
      title: propTitle || state.title || "Access Restricted",
      message:
        propMessage ||
        state.message ||
        "You do not have sufficient permissions to view this module or requisition.",
      tip: "If you believe this is in error, reach out to your system administrator to adjust your role assignments.",
    },
    500: {
      icon: AlertTriangle,
      badge: "500 Server Error",
      badgeColor: "rose",
      title: propTitle || state.title || "System Exception",
      message:
        propMessage ||
        state.message ||
        "An unexpected error occurred while processing your request.",
      tip: "Try refreshing the page. If the issue continues, check the application logs.",
    },
    502: {
      icon: ServerCrash,
      badge: "502 Bad Gateway",
      badgeColor: "rose",
      title: propTitle || state.title || "Upstream Service Unavailable",
      message:
        propMessage ||
        state.message ||
        "The API Gateway could not establish a connection with an upstream microservice (e.g. AI Service, Candidate Service, or Document Service).",
      tip: "Verify that all backend microservices are healthy (`docker compose ps`) and discovery registry is synchronized.",
    },
    503: {
      icon: ServerCrash,
      badge: "503 Service Unavailable",
      badgeColor: "rose",
      title: propTitle || state.title || "Service Temporarily Unavailable",
      message:
        propMessage ||
        state.message ||
        "The requested service or file storage is temporarily overloaded or undergoing maintenance.",
      tip: "The service may be warming up or restarting. Wait a few moments and try again.",
    },
    504: {
      icon: Clock,
      badge: "504 Gateway Timeout",
      badgeColor: "amber",
      title: propTitle || state.title || "Gateway Request Timeout",
      message:
        propMessage ||
        state.message ||
        "The upstream service or AI engine took too long to complete the request before the gateway timeout was reached.",
      tip: "When analyzing large résumés or screening batches with Gemini AI, try reducing the batch size or retry shortly.",
    },
    network: {
      icon: WifiOff,
      badge: "Connection Lost",
      badgeColor: "rose",
      title: propTitle || state.title || "Network Disconnected",
      message:
        propMessage ||
        state.message ||
        "Unable to reach the server. Please check your internet connection or server availability.",
      tip: "Ensure the local application gateway service is running and healthy.",
    },
  };

  const current = configs[type] || configs[500];
  const Icon = current.icon;
  const onRetry = propOnRetry || state.onRetry || null;

  return (
    <div className="min-h-[70vh] flex flex-col items-center justify-center p-6 text-center animate-fadeIn">
      {/* Icon orb */}
      <div className="relative mb-5">
        <div className="w-16 h-16 rounded-2xl bg-gradient-to-tr from-indigo-500/15 via-purple-500/15 to-rose-500/15 text-indigo-600 dark:text-indigo-400 flex items-center justify-center border border-indigo-500/25 shadow-md shadow-indigo-500/5">
          <Icon className="w-8 h-8 text-rose-500" />
        </div>
        {status && (
          <span className="absolute -bottom-2 -right-2 px-2 py-0.5 rounded-md text-[11px] font-black font-mono bg-surface border border-border text-rose-600 dark:text-rose-400 shadow-xs">
            {status}
          </span>
        )}
      </div>

      {/* Badge */}
      <div className="mb-2">
        <span className="px-2.5 py-1 rounded-full text-[11.5px] font-bold bg-rose-500/10 text-rose-600 dark:text-rose-400 border border-rose-500/20">
          {current.badge}
        </span>
      </div>

      {/* Title & Message */}
      <h2 className="text-2xl font-black text-text tracking-tight mb-2.5 max-w-lg">
        {current.title}
      </h2>
      <p className="text-sm text-text-muted max-w-md mb-4 leading-relaxed">
        {current.message}
      </p>

      {/* Helpful Guidance Tip */}
      <div className="max-w-md w-full p-3.5 mb-6 rounded-xl border border-border bg-surface-2/60 text-left space-y-1">
        <div className="text-xs font-bold text-text flex items-center gap-1.5">
          <span className="text-indigo-500">💡</span>
          <span>Troubleshooting Guidance</span>
        </div>
        <p className="text-xs text-text-muted leading-relaxed">
          {current.tip}
        </p>
      </div>

      {/* Technical details toggle (if available) */}
      {details && (
        <div className="max-w-md w-full mb-6 text-left">
          <button
            type="button"
            onClick={() => setShowDetails((v) => !v)}
            className="flex items-center gap-1.5 text-xs font-semibold text-text-faint hover:text-text cursor-pointer transition-colors"
          >
            {showDetails ? <ChevronUp className="w-3.5 h-3.5" /> : <ChevronDown className="w-3.5 h-3.5" />}
            <span>{showDetails ? "Hide technical diagnostic details" : "Show technical diagnostic details"}</span>
          </button>
          {showDetails && (
            <pre className="mt-2 p-3 rounded-lg border border-border bg-surface font-mono text-[11px] text-text-muted overflow-x-auto max-h-48 whitespace-pre-wrap leading-relaxed">
              {details}
            </pre>
          )}
        </div>
      )}

      {/* Action buttons */}
      <div className="flex items-center gap-3 flex-wrap justify-center">
        {onRetry ? (
          <Button variant="secondary" icon={RefreshCw} onClick={onRetry}>
            Try Again
          </Button>
        ) : (
          <Button variant="secondary" icon={RefreshCw} onClick={() => window.location.reload()}>
            Reload Page
          </Button>
        )}
        <Button variant="outline" icon={ArrowLeft} onClick={() => navigate(-1)}>
          Go Back
        </Button>
        <Button variant="primary" icon={Home} onClick={() => navigate("/dashboard")}>
          Back to Dashboard
        </Button>
      </div>
    </div>
  );
}

export default ErrorPage;
