import { describe, expect, it } from "vitest";

import { cookieDefaults, isLocalPath, parseCustomerSession, parseSignInState, SESSION_COOKIE, sessionFromTokens, SIGN_IN_COOKIE } from "@/lib/session/cookies";

import { NOW, session, tokens } from "./fixtures";

describe("session cookie", () => {
  it("is httpOnly, Secure, SameSite=Lax and __Host- outside development", () => {
    expect(cookieDefaults).toMatchObject({ httpOnly: true, secure: true, sameSite: "lax", path: "/" });
    expect(SESSION_COOKIE).toBe("__Host-hs-session");
    expect(SIGN_IN_COOKIE).toBe("__Host-hs-sign-in");
  });

  it("parses only well-formed sessions", () => {
    expect(parseCustomerSession(session)).toEqual(session);
    expect(parseCustomerSession({ ...session, market: "et" })).toBeNull();
    expect(parseCustomerSession({ ...session, sessionId: "x" })).toBeNull();
    expect(parseCustomerSession({ ...session, accessTokenExpiresAt: "soon" })).toBeNull();
    expect(parseCustomerSession(null)).toBeNull();
  });

  it("builds the session from identity's tokens", () => {
    const built = sessionFromTokens(tokens, "ET", session.deviceId, NOW);
    expect(built).toEqual({
      ...session,
      refreshToken: tokens.refreshToken,
      refreshTokenExpiresAt: Date.parse(tokens.refreshTokenExpiresAt),
      accessToken: tokens.accessToken,
      accessTokenExpiresAt: NOW + 600_000,
    });
    expect(sessionFromTokens({ ...tokens, refreshTokenExpiresAt: "never" }, "ET", session.deviceId, NOW)).toBeNull();
  });

  it("parses the sign-in state, with a local return path only", () => {
    const state = {
      challengeId: "01941f6c-7c00-7a3e-9b1d-5f2c8e4a6b10",
      phoneNumber: "+251900000001",
      market: "ET",
      codeLength: 6,
      expiresAt: NOW + 300_000,
      resendAvailableAt: NOW + 60_000,
      next: "/en/account",
    };
    expect(parseSignInState(state)).toEqual(state);
    expect(parseSignInState({ ...state, next: "https://example.com/" })).toBeNull();
    expect(parseSignInState({ ...state, phoneNumber: "0900000001" })).toBeNull();
    expect(parseSignInState({ ...state, codeLength: 3 })).toBeNull();
  });
});

describe("isLocalPath", () => {
  it.each(["/en/account", "/am/account/addresses?status=saved", "/"])("accepts %s", (path) => {
    expect(isLocalPath(path)).toBe(true);
  });

  it.each(["//evil.example", "/\\evil.example", "https://evil.example", "javascript:alert(1)", "en/account", "/en/<script>", ""])("refuses %s", (path) => {
    expect(isLocalPath(path)).toBe(false);
  });
});
