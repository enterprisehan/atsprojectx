// Formatting helpers (ported 1:1 from the legacy SPA).
export const initials = (n) =>
  (n || "?").split(/\s+/).map((w) => w[0]).slice(0, 2).join("").toUpperCase();

export const fmtDate = (d) => {
  if (!d) return "—";
  const [y, m, day] = String(d).slice(0, 10).split("-");
  return day ? `${day}-${m}-${y}` : d;
};

export const fmtDateTime = (iso) => (iso ? String(iso).slice(0, 16).replace("T", " ") : "");

/** Every user-facing time in this app is Indian Standard Time. */
export const APP_TIME_ZONE = "Asia/Kolkata";

const HAS_ZONE = /(?:Z|[+-]\d{2}:?\d{2})$/i;

const IST_PARTS = new Intl.DateTimeFormat("en-GB", {
  timeZone: APP_TIME_ZONE,
  year: "numeric",
  month: "2-digit",
  day: "2-digit",
  hour: "2-digit",
  minute: "2-digit",
  second: "2-digit",
  hourCycle: "h23",
});

/**
 * "yyyy-MM-dd HH:mm IST" (or "HH:mm:ss" with seconds) for an instant such as
 * "2026-11-18T03:44:05Z" — converted to IST whatever the browser's zone is.
 * A timestamp without a zone is a server local time (the services run in IST):
 * it is shown as written, not shifted. Unparseable input is returned unchanged.
 */
export function fmtDateTimeIST(iso, { seconds = false } = {}) {
  if (!iso) return "";
  const text = String(iso).trim();
  if (!HAS_ZONE.test(text)) {
    const local = text.slice(0, seconds ? 19 : 16).replace("T", " ");
    return /^\d{4}-\d{2}-\d{2} \d{2}:\d{2}/.test(local) ? `${local} IST` : text;
  }
  const date = new Date(text);
  if (Number.isNaN(date.getTime())) return text;
  const p = Object.fromEntries(IST_PARTS.formatToParts(date).map(({ type, value }) => [type, value]));
  const time = seconds ? `${p.hour}:${p.minute}:${p.second}` : `${p.hour}:${p.minute}`;
  return `${p.year}-${p.month}-${p.day} ${time} IST`;
}

/** "HH:mm:ss IST" for a Date (e.g. a "last refreshed" clock). */
export function fmtTimeIST(date) {
  if (!(date instanceof Date) || Number.isNaN(date.getTime())) return "";
  const p = Object.fromEntries(IST_PARTS.formatToParts(date).map(({ type, value }) => [type, value]));
  return `${p.hour}:${p.minute}:${p.second} IST`;
}

export function parseMoney(s) {
  s = String(s || "");
  const cur = (s.match(/(?:INR|USD|GBP|EUR|₹|\$|€|£)/i) || ["INR"])[0].toUpperCase();
  const num = parseFloat(s.replace(/[^\d.]/g, "")) || 0;
  return { cur, num };
}

export function fmtMoney(n) {
  if (n >= 100000) return (n / 100000).toFixed(n % 100000 ? 1 : 0) + "L"; // Indian lakhs
  return Math.round(n).toLocaleString("en-IN");
}

export function toAbsCtc(s) {
  const n = parseFloat(String(s || "").replace(/[^\d.]/g, "")) || 0;
  return n > 0 && n < 1000 ? n * 100000 : n; // treat small numbers as LPA
}
