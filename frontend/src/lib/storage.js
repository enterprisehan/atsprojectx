// Client-side persistence — UI preferences only.
//
// The auth token deliberately does NOT live here. It is an HttpOnly cookie set
// by the backend on login, so JavaScript (including any injected by an XSS)
// cannot read it. The signed-in user is held in React state and re-hydrated
// from GET /users/me on page load.
const THEME_KEY = "hanats_theme";

// Written by the backend as a readable cookie at login; echoed back in the
// X-CSRF-Token header on unsafe requests (double-submit CSRF defence).
// Must match Auth Service's CookieService.CSRF_COOKIE.
const CSRF_COOKIE = "auth_csrf";

export function csrfToken() {
  const match = document.cookie.match(new RegExp(`(?:^|;\\s*)${CSRF_COOKIE}=([^;]*)`));
  return match ? decodeURIComponent(match[1]) : null;
}

export const storage = {
  get theme() { return localStorage.getItem(THEME_KEY) || "light"; },
  setTheme(t) { localStorage.setItem(THEME_KEY, t); },
  // Clears any token left behind by a build that predates cookie auth.
  purgeLegacyTokens() {
    localStorage.removeItem("hanats_token");
    localStorage.removeItem("hanats_user");
  },
};

export { CSRF_COOKIE };
