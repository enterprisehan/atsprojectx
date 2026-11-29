// Centralized frontend logging utility conforming to Phase 3 Section 2.7.
// Transmits errors asynchronously to API Gateway /api/v1/logs/frontend.

const LOG_ENDPOINT = "/api/v1/logs/frontend";

// Helper to format ISO timestamp with +05:30 (Asia/Kolkata)
function getLocalIsoTimestamp() {
  const d = new Date();
  const offsetMinutes = -d.getTimezoneOffset();
  const sign = offsetMinutes >= 0 ? "+" : "-";
  const pad = (n) => String(Math.floor(Math.abs(n))).padStart(2, "0");
  const padMs = (n) => String(Math.floor(Math.abs(n))).padStart(3, "0");
  const hoursOffset = pad(offsetMinutes / 60);
  const minsOffset = pad(offsetMinutes % 60);

  const year = d.getFullYear();
  const month = pad(d.getMonth() + 1);
  const day = pad(d.getDate());
  const hours = pad(d.getHours());
  const minutes = pad(d.getMinutes());
  const seconds = pad(d.getSeconds());
  const ms = padMs(d.getMilliseconds());

  return `${year}-${month}-${day}T${hours}:${minutes}:${seconds}.${ms}${sign}${hoursOffset}:${minsOffset}`;
}

export function logFrontendEvent({
  level = "ERROR",
  loggerName = "frontend.logger",
  message = "Unknown frontend error",
  correlationId = null,
  errorType = "RUNTIME_ERROR",
  httpStatus = null,
  httpMethod = null,
  apiEndpoint = null,
  pageUrl = typeof window !== "undefined" ? window.location.pathname : null,
  executionDurationMs = null,
  stackTrace = null,
  componentStack = null,
  clientReportedTenantId = null,
  clientReportedUserId = null,
}) {
  const payload = {
    timestamp: getLocalIsoTimestamp(),
    serviceName: "talent-hiring-frontend",
    level: level.toUpperCase(),
    loggerName,
    message: String(message),
    correlationId,
    errorType,
    httpStatus,
    httpMethod,
    apiEndpoint,
    pageUrl,
    executionDurationMs,
    stackTrace: stackTrace ? String(stackTrace) : null,
    componentStack: componentStack ? String(componentStack) : null,
    browserInfo: typeof navigator !== "undefined" ? navigator.userAgent : null,
    clientReportedTenantId,
    clientReportedUserId,
  };

  try {
    const bodyStr = JSON.stringify(payload);
    // Use keepalive fetch so pending logs are delivered during page navigation
    fetch(LOG_ENDPOINT, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: bodyStr,
      keepalive: true,
      credentials: "same-origin",
    }).catch(() => {
      // Fail-silent in browser to prevent recursive error loops
    });
  } catch {
    // Fail-silent
  }
}

