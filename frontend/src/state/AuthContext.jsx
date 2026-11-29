import { createContext, useCallback, useContext, useEffect, useMemo, useState } from "react";
import { api, setUnauthorizedHandler } from "../lib/api.js";
import { storage } from "../lib/storage.js";

const AuthContext = createContext(null);
export const useAuth = () => useContext(AuthContext);

// Auth Service's canonical built-in role names (the userType it stores and puts in the JWT).
const MGMT_ROLES = ["SYSTEM_ADMIN", "HR_MANAGER", "MANAGEMENT"];

// Auth Service returns bare JSON bodies; the legacy API wrapped them in the
// { status, message, data } envelope. Accept either.
const unwrap = (r) =>
  r && typeof r === "object" && "status" in r && "data" in r ? r.data : r;

// Flattens /users/me into the shape the app reads. Auth Service returns
// { user: {...}, role, roleLabel, permissions, modules }; the legacy API
// returned one flat object with role_label. /users/me says `id`; the legacy
// login payload said `user_id` — keep both so callers of either keep working.
export const normalizeMe = (raw) => {
  const { user: account = {}, ...me } = unwrap(raw) || {};
  const flat = { ...account, ...me };
  return {
    ...flat,
    user_id: flat.user_id ?? flat.id,
    user_type: flat.user_type ?? flat.userType,
    role_label: flat.role_label ?? flat.roleLabel,
  };
};

// Login payload: legacy { user_id } or Auth Service { userId }.
const normalizeLogin = (raw) => {
  const d = unwrap(raw) || {};
  return { user_id: d.user_id ?? d.userId, username: d.username, name: d.name, email: d.email };
};

export function AuthProvider({ children }) {
  const [user, setUser] = useState(null);
  // The session is an HttpOnly cookie that JS cannot read, so "am I logged in?"
  // is answered by the server, not by a value in localStorage. Until that first
  // /users/me settles we must not decide the user is logged out — otherwise a
  // refresh would bounce an authenticated user to /login.
  const [booting, setBooting] = useState(true);

  useEffect(() => {
    // A 401 from the API clears the session; RequireAuth then redirects to login.
    setUnauthorizedHandler(() => setUser(null));
    storage.purgeLegacyTokens(); // discard tokens left by a pre-cookie build
    (async () => {
      try {
        const me = await api.get("/users/me"); // succeeds only if the cookie is valid
        setUser(normalizeMe(me));
      } catch {
        setUser(null);
      } finally {
        setBooting(false);
      }
    })();
  }, []);

  // Role-agnostic login (RBAC): the server resolves the role from the account
  // and sets the auth cookie on the response — nothing to store client-side.
  const login = useCallback(async (username, password) => {
    const r = await api.post("/auth/login", { username, password });
    const me = await api.get("/users/me"); // role, role_label, permissions, modules
    const merged = { ...normalizeLogin(r), ...normalizeMe(me) };
    setUser(merged);
    return merged;
  }, []);

  // The cookie is HttpOnly, so only the server can expire it.
  const logout = useCallback(async () => {
    setUser(null);
    try { await api.post("/auth/logout", {}); } catch { /* already gone — nothing to do */ }
  }, []);

  // Refresh /users/me (e.g. after an admin edits my own role) so nav updates live.
  const refreshMe = useCallback(async () => {
    const me = await api.get("/users/me");
    const merged = normalizeMe(me);
    setUser((prev) => ({ ...prev, ...merged }));
    return merged;
  }, []);

  const value = useMemo(() => {
    const role = user?.role || user?.user_type || null;
    return {
      user,
      booting,
      isAuthed: !!user,
      role,
      roleLabel: user?.role_label || user?.user_type || "",
      isManagement: MGMT_ROLES.includes(role),
      modules: user?.modules || [],
      has: (perm) => (user?.permissions || []).includes(perm),
      login,
      logout,
      refreshMe,
    };
  }, [user, booting, login, logout, refreshMe]);

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
