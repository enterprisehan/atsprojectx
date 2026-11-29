import { api } from "./api.js";

/**
 * Security-related action patterns to strictly exclude from the business audit view.
 * Covers user login, logout, failed login, token operations (refresh, revoke, rotate, expire),
 * password changes/resets, OTP, session management, and auth service specific events.
 */
const SECURITY_ACTION_REGEX =
  /(LOGIN|LOGOUT|PASSWORD|OTP|REFRESH_TOKEN|TOKEN_|TOKEN$|AUTH_|AUTHENTICATION|SESSION_)/i;

/**
 * Check if an event action is a security event.
 */
export function isSecurityEvent(action) {
  if (!action || typeof action !== "string") return false;
  return SECURITY_ACTION_REGEX.test(action.trim());
}

/**
 * Recursively mask sensitive fields in objects or metadata.
 * Keys containing password, token, secret, cookie, session, credential, etc. will have their values redacted.
 */
const SENSITIVE_KEY_REGEX =
  /(password|token|secret|cookie|session|credential|auth_access|authorization|apiKey|privateKey)/i;

export function sanitizeDisplayData(data) {
  if (data === null || data === undefined) return data;
  if (typeof data === "string") return data;
  if (typeof data !== "object") return data;

  if (Array.isArray(data)) {
    return data.map((item) => sanitizeDisplayData(item));
  }

  const sanitized = {};
  for (const [key, value] of Object.entries(data)) {
    if (SENSITIVE_KEY_REGEX.test(key)) {
      sanitized[key] = "********";
    } else if (typeof value === "object" && value !== null) {
      sanitized[key] = sanitizeDisplayData(value);
    } else {
      sanitized[key] = value;
    }
  }
  return sanitized;
}

/**
 * Fetch business audit events with criteria and pagination.
 *
 * Supported backend query params:
 * - action
 * - actor
 * - entity_type (or entityType)
 * - entity_id (or entityId)
 * - source_service (or sourceService)
 * - outcome
 * - tenant_id (or tenantId)
 * - from (ISO string)
 * - to (ISO string)
 * - limit (number, max 200, default 50)
 * - offset (number, default 0)
 *
 * @param {Object} params
 * @returns {Promise<Array>} List of AuditEventResponse objects
 */
/**
 * The filter bar keeps IST day boundaries ("2026-11-18T00:00:00+05:30"); the API
 * takes an Instant, so send the equivalent UTC instant ("2026-11-17T18:30:00.000Z").
 */
function toUtcInstant(value) {
  const text = value.trim();
  const date = new Date(text);
  return Number.isNaN(date.getTime()) ? text : date.toISOString();
}

export async function getAuditEvents(params = {}) {
  const query = new URLSearchParams();

  if (params.action?.trim()) query.set("action", params.action.trim());
  if (params.actor?.trim()) query.set("actor", params.actor.trim());
  if (params.entityType?.trim()) query.set("entity_type", params.entityType.trim());
  if (params.entityId?.trim()) query.set("entity_id", params.entityId.trim());
  if (params.sourceService?.trim()) query.set("source_service", params.sourceService.trim());
  if (params.outcome?.trim()) query.set("outcome", params.outcome.trim());
  if (params.tenantId?.trim()) query.set("tenant_id", params.tenantId.trim());
  if (params.from?.trim()) query.set("from", toUtcInstant(params.from));
  if (params.to?.trim()) query.set("to", toUtcInstant(params.to));

  const limit = Number.isInteger(params.limit) && params.limit > 0 ? Math.min(params.limit, 200) : 50;
  const offset = Number.isInteger(params.offset) && params.offset >= 0 ? params.offset : 0;
  query.set("limit", limit.toString());
  query.set("offset", offset.toString());

  const queryString = query.toString();
  const path = `/audit${queryString ? `?${queryString}` : ""}`;

  const res = await api.get(path);
  const rawList = res?.data || (Array.isArray(res) ? res : []);

  // Filter out any security events that might be in the audit trail
  return rawList.filter((event) => !isSecurityEvent(event.action));
}

/**
 * Fetch a single audit event detail by ID or event UUID.
 *
 * @param {string|number} id
 * @returns {Promise<Object>} AuditEventResponse object
 */
export async function getAuditEventById(id) {
  if (!id) throw new Error("Audit event ID is required");
  const res = await api.get(`/audit/${encodeURIComponent(id)}`);
  const data = res?.data || res;
  return sanitizeDisplayData(data);
}
