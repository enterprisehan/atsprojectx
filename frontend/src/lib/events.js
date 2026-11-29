// Minimal event bus so a modal action (add/edit/transfer) can trigger a refresh
// on whichever list page is mounted, without prop-drilling across the router.
import { useEffect } from "react";

const bus = new EventTarget();

export const emit = (name, detail) => bus.dispatchEvent(new CustomEvent(name, { detail }));

export function useRefresh(name, fn) {
  useEffect(() => {
    const handler = (e) => fn(e.detail);
    bus.addEventListener(name, handler);
    return () => bus.removeEventListener(name, handler);
  }, [name, fn]);
}

// Well-known refresh channels.
export const EVT = {
  CANDIDATES: "candidates:changed",
  JOBS: "jobs:changed",
  INTERVIEWS: "interviews:changed",
  ROLES: "roles:changed",
  USERS: "users:changed",
  NOTIFICATIONS: "notifications:changed",
};
