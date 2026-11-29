// @vitest-environment node
// (vite.config.js pulls in esbuild, which refuses to load under jsdom.)
import { describe, it, expect } from "vitest";
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";
import config from "../../vite.config.js";

// The API Gateway is the only backend entry point: the dev proxy sends every
// /api request to it and nowhere else.
const proxy = config.server.proxy;

describe("Vite dev proxy — API Gateway only", () => {
  it("has exactly one rule, /api", () => {
    expect(Object.keys(proxy)).toEqual(["/api"]);
  });

  it("sends /api to the API Gateway on :8080, keeping the browser Host header", () => {
    expect(proxy["/api"]).toEqual({ target: "http://localhost:8080", changeOrigin: false });
  });

  it("never targets a service port or the legacy backend directly", () => {
    for (const rule of Object.values(proxy)) {
      expect(rule.target).not.toMatch(/:(808[1-9]|8090|8000)\b/);
    }
  });
});

// Source files only; tests may mention ports in their fixtures.
function sourceFiles(dir) {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return name === "__tests__" || name === "test" ? [] : sourceFiles(path);
    return /\.(js|jsx)$/.test(name) && !/\.test\./.test(name) ? [path] : [];
  });
}

describe("frontend API calls", () => {
  const files = sourceFiles(join(__dirname, ".."));

  it("never address a backend host or port directly", () => {
    for (const file of files) {
      const text = readFileSync(file, "utf8");
      expect(text, file).not.toMatch(/https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?/);
      expect(text, file).not.toMatch(/:(808[0-9]|8090|8000)\/api/);
    }
  });

  it("use the relative /api/v1 base by default", () => {
    const api = readFileSync(join(__dirname, "api.js"), "utf8");
    expect(api).toMatch(/const BASE = import\.meta\.env\.VITE_API_BASE \|\| "\/api\/v1";/);
  });
});
