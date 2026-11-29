// API client — wraps fetch with cookie auth + the standard ApiResponse envelope.
// Base is relative so it works behind the nginx proxy (prod) and the Vite proxy (dev).
//
// Auth is an HttpOnly cookie issued at login: the browser attaches it on every
// same-origin request, and no script can read it. Because cookies ride along
// automatically, unsafe methods must also carry the CSRF token (double submit).
import { csrfToken } from "./storage.js";
import { logFrontendEvent } from "./logger.js";

const BASE = import.meta.env.VITE_API_BASE || "/api/v1";

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

// `code` / `details` carry the Java ApiErrorResponse `error` (e.g.
// "INVALID_SCHEDULE") and `details` (field validation messages) when present.
export class ApiError extends Error {
  constructor(message, status, data, code = null, details = []) {
    super(message);
    this.status = status;
    this.data = data;
    this.code = code;
    this.details = details;
  }
}

// AuthContext registers a handler so a 401 can clear session + redirect to login.
let onUnauthorized = null;
export function setUnauthorizedHandler(fn) { onUnauthorized = fn; }

// Every request that mutates state needs the CSRF header; the cookie carries auth.
export function authFetchOptions(method = "GET", extraHeaders = {}) {
  const headers = { ...extraHeaders };
  if (!SAFE_METHODS.has(method)) {
    const csrf = csrfToken();
    if (csrf) headers["X-CSRF-Token"] = csrf;
  }
  return { method, headers, credentials: "same-origin" };
}

// Silent refresh. The access token is short-lived; when it expires the refresh
// cookie buys a new one without interrupting the user. Concurrent 401s share a
// single in-flight refresh so a burst of requests triggers one renewal, not N.
let refreshing = null;

export async function tryRefresh() {
  try {
    const res = await fetch(`${BASE}/auth/refresh`, authFetchOptions("POST"));
    return res.ok; // new cookies are already set on the browser
  } catch {
    return false;
  }
}

async function send(method, path, body, headers = {}) {
  const opts = authFetchOptions(method, { "Content-Type": "application/json", ...headers });
  return fetch(BASE + path, {
    ...opts,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
}

async function request(method, path, body, headers) {
  const startTime = Date.now();
  let res;
  try {
    res = await send(method, path, body, headers);
  } catch (err) {
    const duration = Date.now() - startTime;
    // Section 2.6: Network Drop / Connection Refused -> LOG as ERROR
    logFrontendEvent({
      level: "ERROR",
      loggerName: "api.client",
      message: "Network drop / connection refused calling " + path,
      errorType: "NETWORK_ERROR",
      httpStatus: null,
      httpMethod: method,
      apiEndpoint: BASE + path,
      executionDurationMs: duration,
    });
    throw new ApiError("Network error — is the API running?", 0);
  }

  const duration = Date.now() - startTime;
  const correlationId = res.headers ? res.headers.get("X-Correlation-Id") : null;

  // A 401 on a normal call means the access token aged out. Renew once from the
  // refresh cookie and replay. Auth routes are excluded: a failed login is also
  // a 401, and refreshing it would be nonsense.
  if (res.status === 401 && !path.startsWith("/auth/")) {
    refreshing = refreshing ?? tryRefresh();
    const renewed = await refreshing;
    refreshing = null;
    if (renewed) {
      try {
        res = await send(method, path, body, headers);
      } catch (err) {
        logFrontendEvent({
          level: "ERROR",
          loggerName: "api.client",
          message: "Network drop / connection refused on retry calling " + path,
          errorType: "NETWORK_ERROR",
          httpStatus: null,
          httpMethod: method,
          apiEndpoint: BASE + path,
          executionDurationMs: Date.now() - startTime,
        });
        throw new ApiError("Network error — is the API running?", 0);
      }
    }
    // Still unauthorized: the session is genuinely over. Drop the user and let
    // RequireAuth redirect to login.
    if (res.status === 401 && onUnauthorized) onUnauthorized();
  }

  // Section 2.6 telemetry logging
  if (res.status >= 500) {
    logFrontendEvent({
      level: "ERROR",
      loggerName: "api.client",
      message: `API HTTP ${res.status} error from ${path}`,
      errorType: "HTTP_ERROR",
      httpStatus: res.status,
      httpMethod: method,
      apiEndpoint: BASE + path,
      correlationId,
      executionDurationMs: duration,
    });
  } else if (res.status === 404) {
    logFrontendEvent({
      level: "WARN",
      loggerName: "api.client",
      message: `API HTTP 404 not found from ${path}`,
      errorType: "HTTP_ERROR",
      httpStatus: 404,
      httpMethod: method,
      apiEndpoint: BASE + path,
      correlationId,
      executionDurationMs: duration,
    });
  }

  return parse(res);
}

async function parse(res) {
  let payload = null;
  try { payload = await res.json(); } catch { /* non-JSON */ }
  if (!res.ok) {
    const msg = payload?.message || `Request failed (${res.status})`;
    throw new ApiError(
      msg,
      res.status,
      payload?.data,
      typeof payload?.error === "string" ? payload.error : null,
      Array.isArray(payload?.details) ? payload.details : []
    );
  }
  return payload; // { status, message, data }
}

export const api = {
  get: (p) => request("GET", p),
  // Optional extra headers (e.g. a routing marker); auth/CSRF handling is unchanged.
  post: (p, b, h) => request("POST", p, b, h),
  put: (p, b) => request("PUT", p, b),
  patch: (p, b) => request("PATCH", p, b),
  del: (p, b) => request("DELETE", p, b),
};

// Candidate-facing, token-gated endpoints. The token in the request is the
// only credential, so nothing of the staff session goes along: no cookies
// (credentials "omit"), no CSRF header, and an error status — whatever it is —
// never triggers the silent refresh or the redirect to login.
async function publicRequest(method, path, body) {
  const startTime = Date.now();
  let res;
  try {
    res = await fetch(BASE + path, {
      method,
      credentials: "omit",
      headers: body !== undefined ? { "Content-Type": "application/json" } : {},
      body: body !== undefined ? JSON.stringify(body) : undefined,
    });
  } catch {
    const duration = Date.now() - startTime;
    logFrontendEvent({
      level: "ERROR",
      loggerName: "api.publicClient",
      message: "Network drop / connection refused calling public " + path,
      errorType: "NETWORK_ERROR",
      httpStatus: null,
      httpMethod: method,
      apiEndpoint: BASE + path,
      executionDurationMs: duration,
    });
    throw new ApiError("Network error — is the API running?", 0);
  }

  const duration = Date.now() - startTime;
  const correlationId = res.headers ? res.headers.get("X-Correlation-Id") : null;

  if (res.status >= 500) {
    logFrontendEvent({
      level: "ERROR",
      loggerName: "api.publicClient",
      message: `Public API HTTP ${res.status} error from ${path}`,
      errorType: "HTTP_ERROR",
      httpStatus: res.status,
      httpMethod: method,
      apiEndpoint: BASE + path,
      correlationId,
      executionDurationMs: duration,
    });
  } else if (res.status === 404) {
    logFrontendEvent({
      level: "WARN",
      loggerName: "api.publicClient",
      message: `Public API HTTP 404 not found from ${path}`,
      errorType: "HTTP_ERROR",
      httpStatus: 404,
      httpMethod: method,
      apiEndpoint: BASE + path,
      correlationId,
      executionDurationMs: duration,
    });
  }

  return parse(res);
}

export const publicApi = {
  get: (p) => publicRequest("GET", p),
  post: (p, b) => publicRequest("POST", p, b),
};

// Java services return some bodies bare (Auth Service; Job Service's
// GET/POST/PUT /jobs/{id}) and others in the { status, message, data }
// envelope. Accept either — the same rule AuthContext uses.
export const unwrap = (r) =>
  r && typeof r === "object" && "status" in r && "data" in r ? r.data : r;

// Auth Service's recruiter/hiring-manager picker body is
// { options: [{ id, name, username, email, active, department }], matchedDepartment }.
// Normalized to the { options, matched_department } shape the pickers render,
// with is_active mirrored from `active` so inactive accounts stay disabled.
export function toUserOptions(r) {
  const body = unwrap(r) || {};
  const options = Array.isArray(body.options) ? body.options : [];
  return {
    options: options.map((o) => ({ ...o, is_active: o.is_active ?? o.active })),
    matched_department: body.matchedDepartment ?? body.matched_department ?? true,
  };
}

// The raw base, for binary downloads (résumé/CSV) that bypass the JSON wrapper.
export const apiBase = BASE;
