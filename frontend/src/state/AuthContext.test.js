import { describe, expect, it } from "vitest";
import { normalizeMe } from "./AuthContext.jsx";

describe("normalizeMe", () => {
  it("flattens the bare Auth Service /users/me body", () => {
    const me = normalizeMe({
      user: { id: 1, username: "admin", name: "Admin", email: "admin@x.io", userType: "MANAGEMENT" },
      role: "MANAGEMENT",
      roleLabel: "Management",
      permissions: ["candidate.view", "bulk.manage"],
      modules: ["dashboard", "candidates"],
    });

    expect(me).toMatchObject({
      user_id: 1,
      id: 1,
      username: "admin",
      name: "Admin",
      email: "admin@x.io",
      user_type: "MANAGEMENT",
      role: "MANAGEMENT",
      role_label: "Management",
      permissions: ["candidate.view", "bulk.manage"],
      modules: ["dashboard", "candidates"],
    });
    expect(me.user).toBeUndefined();
  });

  it("still accepts the legacy enveloped, flat body", () => {
    const me = normalizeMe({
      status: "success",
      message: null,
      data: { id: 7, name: "Rec", role: "RECRUITER", role_label: "Recruiter", permissions: ["candidate.view"] },
    });

    expect(me).toMatchObject({ user_id: 7, name: "Rec", role: "RECRUITER", role_label: "Recruiter" });
  });
});
