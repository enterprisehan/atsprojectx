// Salvage interview Q&A JSON from a possibly-truncated / fenced / prose-wrapped
// AI response. Ported 1:1 from the legacy parseQAJson.
export function parseQAJson(raw) {
  if (!raw) return null;
  let s = String(raw).trim().replace(/^```(?:json)?/i, "").replace(/```$/, "").trim();
  const a = s.indexOf("[");
  if (a === -1) return null;
  s = s.slice(a);
  const b = s.lastIndexOf("]");
  if (b !== -1) {
    try { const t = JSON.parse(s.slice(0, b + 1)); if (Array.isArray(t) && t.length) return t; } catch { /* fall through */ }
  }
  const objs = [];
  let depth = 0, start = -1, inStr = false, escd = false;
  for (let i = 0; i < s.length; i++) {
    const c = s[i];
    if (inStr) { if (escd) escd = false; else if (c === "\\") escd = true; else if (c === '"') inStr = false; continue; }
    if (c === '"') { inStr = true; continue; }
    if (c === "{") { if (depth === 0) start = i; depth++; }
    else if (c === "}") { depth--; if (depth === 0 && start !== -1) { try { objs.push(JSON.parse(s.slice(start, i + 1))); } catch { /* skip */ } start = -1; } }
  }
  return objs.length ? objs : null;
}
