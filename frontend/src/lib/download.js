// Binary helpers: résumé/CSV downloads and file→base64 (for uploads).
// These bypass the JSON wrapper but still authenticate the same way: the
// HttpOnly session cookie, sent automatically with credentials: "same-origin".
import { apiBase, authFetchOptions, tryRefresh } from "./api.js";

// Downloads bypass the JSON client, so they need their own one-shot renewal:
// without it, a download attempted after the access token expired would fail
// with a misleading "not found" instead of quietly refreshing.
async function fetchWithRefresh(url) {
  let res = await fetch(url, authFetchOptions("GET"));
  if (res.status === 401 && (await tryRefresh())) {
    res = await fetch(url, authFetchOptions("GET"));
  }
  return res;
}

export function fileToBase64(file) {
  return new Promise((resolve, reject) => {
    const r = new FileReader();
    r.onload = () => resolve(String(r.result).split(",")[1]);
    r.onerror = reject;
    r.readAsDataURL(file);
  });
}

function saveBlob(blob, name) {
  const url = URL.createObjectURL(blob);
  const a = document.createElement("a");
  a.href = url;
  a.download = name;
  a.click();
  URL.revokeObjectURL(url);
}

export async function downloadResume(id) {
  const res = await fetchWithRefresh(`${apiBase}/candidates/${id}/resume`);
  if (!res.ok) throw new Error("No résumé on file");
  const blob = await res.blob();
  const cd = res.headers.get("Content-Disposition") || "";
  const name = (cd.match(/filename="?([^"]+)"?/) || [])[1] || `resume_${id}`;
  saveBlob(blob, name);
}

// Returns { rows, missing } so the caller can confirm what was exported rather
// than leaving the user to open the file to find out whether their filters or
// selection were honoured. `rows` is null when the server did not say (an older
// build, or the header blocked cross-origin); `missing` lists selected ids that
// no longer exist.
export async function downloadCsv(path, filename) {
  const res = await fetchWithRefresh(apiBase + path);
  if (!res.ok) {
    // The export refuses rather than truncating when too many rows match, and
    // that reason is worth surfacing instead of a flat "Export failed".
    let detail = "";
    try { detail = (await res.clone().json())?.message || ""; } catch { /* not JSON */ }
    throw new Error(detail || "Export failed");
  }
  saveBlob(await res.blob(), filename);
  const raw = res.headers.get("X-Total-Rows");
  const missing = (res.headers.get("X-Missing-Ids") || "").split(",").filter(Boolean);
  return { rows: raw === null ? null : Number(raw), missing };
}
