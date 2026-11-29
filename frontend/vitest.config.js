import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";

// Separate from vite.config.js (which is production/dev-server config) so
// test-only settings (jsdom, setup file) never leak into the real build.
export default defineConfig({
  plugins: [react()],
  test: {
    environment: "jsdom",
    globals: true,
    setupFiles: ["./src/test/setup.js"],
    testTimeout: 15000,
  },
});
