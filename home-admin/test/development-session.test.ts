import { describe, expect, it } from "vitest";

import {
  decodeDevelopmentSession,
  developmentSignInGate,
  encodeDevelopmentSession,
  parseDevelopmentSignIn,
} from "@/lib/session/development-session";

describe("development sign-in placeholder", () => {
  const open = { developmentBuild: true, flag: "enabled", host: "localhost:3001" } as const;

  it("opens only with a development build, the run-time flag and a loopback host", () => {
    expect(developmentSignInGate(open)).toBe(true);
    expect(developmentSignInGate({ ...open, host: "127.0.0.1:3001" })).toBe(true);
    expect(developmentSignInGate({ ...open, host: "[::1]:3001" })).toBe(true);
    expect(developmentSignInGate({ ...open, host: "LOCALHOST" })).toBe(true);
  });

  it("stays shut in a build that is not a development build", () => {
    expect(developmentSignInGate({ ...open, developmentBuild: false })).toBe(false);
  });

  it("stays shut without the flag, or with any value but \"enabled\"", () => {
    expect(developmentSignInGate({ ...open, flag: undefined })).toBe(false);
    expect(developmentSignInGate({ ...open, flag: "true" })).toBe(false);
    expect(developmentSignInGate({ ...open, flag: "" })).toBe(false);
  });

  it("stays shut for a request addressed to anything but the loopback interface", () => {
    for (const host of [null, "", "admin.example.test", "192.168.1.20:3001", "10.0.0.5", "localhost.example.test", "127.0.0.1.example.test", "localhost:3001@evil.test", "[::2]:3001"]) {
      expect(developmentSignInGate({ ...open, host }), String(host)).toBe(false);
    }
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
