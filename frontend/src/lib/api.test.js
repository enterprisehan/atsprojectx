import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { api, authFetchOptions } from "./api.js";

// Auth Service (CookieService.CSRF_COOKIE) issues the double-submit token as
// the readable `auth_csrf` cookie; CsrfFilter expects it back in X-CSRF-Token.

function clearCookies() {
  for (const c of document.cookie.split(";")) {
    const name = c.split("=")[0].trim();
    if (name) document.cookie = `${name}=; expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/`;
  }
}

describe("CSRF header", () => {
  beforeEach(clearCookies);
  afterEach(() => {
    clearCookies();
    vi.unstubAllGlobals();
  });

  it.each(["POST", "PUT", "PATCH", "DELETE"])(
    "sends the auth_csrf cookie value as X-CSRF-Token on %s",
    (method) => {
      document.cookie = "auth_csrf=tok-123; path=/";
      expect(authFetchOptions(method).headers["X-CSRF-Token"]).toBe("tok-123");
    }
  );

  it("does not read the legacy ats_csrf cookie", () => {
    document.cookie = "ats_csrf=legacy; path=/";
    expect(authFetchOptions("POST").headers).not.toHaveProperty("X-CSRF-Token");
  });

  it("picks auth_csrf out of several cookies", () => {
    document.cookie = "theme=dark; path=/";
    document.cookie = "auth_csrf=tok-456; path=/";
    document.cookie = "other=1; path=/";
    expect(authFetchOptions("DELETE").headers["X-CSRF-Token"]).toBe("tok-456");
  });

  it.each(["GET", "HEAD", "OPTIONS"])("never adds X-CSRF-Token on %s", (method) => {
    document.cookie = "auth_csrf=tok-123; path=/";
    const opts = authFetchOptions(method);
    expect(opts.headers).not.toHaveProperty("X-CSRF-Token");
    expect(opts.credentials).toBe("same-origin");
  });

  it("api.post sends the header on the wire", async () => {
    document.cookie = "auth_csrf=wire-tok; path=/";
    const fetchMock = vi.fn().mockResolvedValue(
      new Response(JSON.stringify({ ok: true }), { status: 200 })
    );
    vi.stubGlobal("fetch", fetchMock);

    await api.post("/roles", { name: "x" });

    const [, init] = fetchMock.mock.calls[0];
    expect(init.method).toBe("POST");
    expect(init.headers["X-CSRF-Token"]).toBe("wire-tok");
  });
});
