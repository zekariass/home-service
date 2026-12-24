import { describe, expect, it } from "vitest";

import {
  decodeDevelopmentSession,
  encodeDevelopmentSession,
  isDevelopmentSignInEnabled,
  parseDevelopmentSignIn,
} from "@/lib/session/development-session";

describe("development sign-in placeholder", () => {
  it("is enabled only in next dev, never in a production build or tests", () => {
    expect(isDevelopmentSignInEnabled("development")).toBe(true);
    expect(isDevelopmentSignInEnabled("production")).toBe(false);
    expect(isDevelopmentSignInEnabled("test")).toBe(false);
    expect(isDevelopmentSignInEnabled(undefined)).toBe(false);
  });

  it("accepts a name and permission codes in the identity module's format", () => {
    expect(parseDevelopmentSignIn("  Test Admin ", "markets.view, billing.view-payments  markets.view")).toEqual({
      ok: true,
      session: { kind: "development-placeholder", displayName: "Test Admin", permissions: ["billing.view-payments", "markets.view"] },
    });
  });

  it("rejects an empty name and a malformed permission", () => {
    expect(parseDevelopmentSignIn(" ", "")).toEqual({ ok: false, error: { kind: "name" } });
    expect(parseDevelopmentSignIn("Test Admin", "Billing")).toEqual({ ok: false, error: { kind: "permission", code: "Billing" } });
  });

  it("round-trips through its cookie value and treats anything else as no session", () => {
    const parsed = parseDevelopmentSignIn("Test Admin", "markets.view");
    if (!parsed.ok) throw new Error("expected a session");
    expect(decodeDevelopmentSession(encodeDevelopmentSession(parsed.session))).toEqual(parsed.session);
    expect(decodeDevelopmentSession(undefined)).toBeNull();
    expect(decodeDevelopmentSession("not-base64-json")).toBeNull();
    expect(decodeDevelopmentSession(Buffer.from(JSON.stringify({ n: "x", p: ["Not A Permission"] })).toString("base64url"))).toBeNull();
  });
});
