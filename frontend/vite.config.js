import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// The Spring Boot API Gateway (services/api-gateway) is the only backend entry
// point. In development every /api request goes to it, and the gateway routes
// it to the owning Java service, to the legacy backend for the few legacy APIs
// it supports, or answers a JSON 404 (ENDPOINT_NOT_MIGRATED). The frontend
// itself only ever uses same-origin relative URLs (/api/v1/...), never a
// service port.
//
// VITE_GATEWAY_TARGET overrides the gateway address (default :8080).
const GATEWAY_TARGET = process.env.VITE_GATEWAY_TARGET || "http://localhost:8080";

export default defineConfig({
  plugins: [react()],

  // Root-relative, not "./": the app is always served from the domain root.
  base: "/",

  server: {
    host: true,
    port: 5173,

    proxy: {
      // Keep the browser's Host header (changeOrigin: false); the gateway
      // forwards it unchanged. The request still carries
      // Origin: http://localhost:5173 — if Host were rewritten, Spring would
      // treat every call as cross-origin and reject it against its CORS
      // allow-list ("Invalid CORS request", 403). In production the gateway
      // serves the built app itself, so the origin is the gateway's.
      "/api": {
        target: GATEWAY_TARGET,
        changeOrigin: false,
      },
    },
  },
});
