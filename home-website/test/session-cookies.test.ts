import { describe, expect, it } from "vitest";

import {
  cookieDefaults,
  expiredCookieOptions,
  isLocalPath,
  openSignInState,
  parseCustomerSession,
  parseSignInState,
  sealSignInState,
  SESSION_COOKIE,
  sessionFromTokens,
  SIGN_IN_COOKIE,
} from "@/lib/session/cookies";
import { importSealKeys } from "@/lib/session/seal";

import { NOW, session, tokens } from "./fixtures";

describe("session cookie", () => {
  it("is httpOnly, Secure, SameSite=Lax and __Host- outside development", () => {
    expect(cookieDefaults).toMatchObject({ httpOnly: true, secure: true, sameSite: "lax", path: "/" });
    expect(SESSION_COOKIE).toBe("__Host-hs-session");
    expect(SIGN_IN_COOKIE).toBe("__Host-hs-sign-in");
  });

  it("is deleted with the attributes it was set with (a __Host- cookie needs Secure and Path=/)", () => {
    expect(expiredCookieOptions).toEqual({ ...cookieDefaults, maxAge: 0 });
    expect(expiredCookieOptions).toMatchObject({ secure: true, path: "/" });
  });

  it("parses only well-formed sessions", () => {
    expect(parseCustomerSession(session)).toEqual(session);
    expect(parseCustomerSession({ ...session, market: "et" })).toBeNull();
    expect(parseCustomerSession({ ...session, sessionId: "x" })).toBeNull();
    expect(parseCustomerSession({ ...session, accessTokenExpiresAt: "soon" })).toBeNull();
    expect(parseCustomerSession(null)).toBeNull();
    expect(parseCustomerSession({ ...session, accessToken: 'eyJ.with"quote' })).toBeNull();
    expect(parseCustomerSession({ ...session, refreshToken: "r".repeat(257) })).toBeNull();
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

  it("opens the sign-in state only until it expires", async () => {
    const keys = await importSealKeys([Buffer.alloc(32, 7)]);
    const state = {
      challengeId: "01941f6c-7c00-7a3e-9b1d-5f2c8e4a6b10",
      phoneNumber: "+251900000001",
      market: "ET",
      codeLength: 6,
      expiresAt: NOW + 300_000,
      resendAvailableAt: NOW + 60_000,
      next: "/en/account",
    };
    const sealed = await sealSignInState(keys, state);
    expect(await openSignInState(keys, sealed, NOW)).toEqual(state);
    expect(await openSignInState(keys, sealed, state.expiresAt - 1)).toEqual(state);
    expect(await openSignInState(keys, sealed, state.expiresAt)).toBeNull();
    expect(await openSignInState(keys, sealed, state.expiresAt + 60_000)).toBeNull();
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
