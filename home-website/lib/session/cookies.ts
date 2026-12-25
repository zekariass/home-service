import { isDevelopmentBuild } from "@/lib/runtime/environment";

import { seal, unseal, type SealKeys } from "./seal";

/*
 * The website's session (P1.W1). The browser never sees a token: the refresh token, the short-lived
 * access token, the session ID and the device ID live only in one sealed cookie (AES-256-GCM,
 * lib/session/seal.ts) that is httpOnly, Secure, SameSite=Lax and, outside `next dev`, named with
 * the `__Host-` prefix (no Domain, Path=/, Secure enforced by the browser). The website's server
 * opens it on each request, refreshes the tokens in proxy.ts when the access token is about to
 * expire (identity rotates the refresh token on every use) and calls the API with the access token.
 *
 * `next dev` serves plain http, so there the cookies are not Secure and drop the `__Host-` prefix,
 * which requires Secure. That follows the compile-time build check, never a run-time variable.
 */

const developmentBuild = isDevelopmentBuild();

export const SESSION_COOKIE = developmentBuild ? "hs-session" : "__Host-hs-session";
/** The sign-in in progress: the challenge and the phone it was sent to (sealed, minutes long). */
export const SIGN_IN_COOKIE = developmentBuild ? "hs-sign-in" : "__Host-hs-sign-in";

export const cookieDefaults = {
  httpOnly: true,
  secure: !developmentBuild,
  sameSite: "lax",
  path: "/",
} as const;

/**
 * Deletes a cookie: an empty value that expires now, with the same attributes it was set with.
 * Without Secure, a browser ignores a Set-Cookie for a `__Host-` name (RFC 6265bis), so a plain
 * `cookies.delete(name)` would leave the session in place.
 */
export const expiredCookieOptions = { ...cookieDefaults, maxAge: 0 } as const;

/** A signed-in customer's session, as the website's server holds it. Never sent to the browser. */
export interface CustomerSession {
  readonly sessionId: string;
  readonly accountId: string;
  /** The market of the account (identity: every call names it with X-Market). */
  readonly market: string;
  /** The random device ID identity bound the session to (refreshing from another one revokes it). */
  readonly deviceId: string;
  readonly refreshToken: string;
  /** Epoch milliseconds. */
  readonly refreshTokenExpiresAt: number;
  readonly accessToken: string;
  /** Epoch milliseconds. */
  readonly accessTokenExpiresAt: number;
}

/** The sign-in in progress between "send code" and "verify". */
export interface SignInState {
  readonly challengeId: string;
  /** E.164, to show where the code went and to send a new code. Personal data: sealed, never logged. */
  readonly phoneNumber: string;
  readonly market: string;
  readonly codeLength: number;
  /** Epoch milliseconds. */
  readonly expiresAt: number;
  /** Epoch milliseconds. */
  readonly resendAvailableAt: number;
  /** A local path to return to after sign-in. */
  readonly next: string;
}

const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const MARKET = /^[A-Z]{2}$/;
const DEVICE_ID = /^[A-Za-z0-9._:-]{8,128}$/;
const E164 = /^\+[1-9][0-9]{7,14}$/;
/** Token characters (a JWT, identity's opaque refresh token): nothing JSON has to escape. */
const TOKEN = /^[A-Za-z0-9._~+/=-]+$/;

/**
 * The longest tokens a session holds. With every other field at its longest too, the sealed
 * session stays within MAX_SEALED_LENGTH (lib/session/seal.ts), one browser cookie; test/session-seal
 * checks it. identity's refresh token is at most 256 characters (identity.yaml).
 */
export const REFRESH_TOKEN_MAX_LENGTH = 256;
export const ACCESS_TOKEN_MAX_LENGTH = 2000;

const isString = (value: unknown, max = 128): value is string => typeof value === "string" && value.length > 0 && value.length <= max;
const isTime = (value: unknown): value is number => typeof value === "number" && Number.isSafeInteger(value) && value > 0;

export function parseCustomerSession(raw: unknown): CustomerSession | null {
  if (typeof raw !== "object" || raw === null) return null;
  const value = raw as Record<string, unknown>;
  if (
    !isString(value.sessionId) ||
    !UUID.test(value.sessionId) ||
    !isString(value.accountId) ||
    !UUID.test(value.accountId) ||
    !isString(value.market) ||
    !MARKET.test(value.market) ||
    !isString(value.deviceId) ||
    !DEVICE_ID.test(value.deviceId) ||
    !isString(value.refreshToken, REFRESH_TOKEN_MAX_LENGTH) ||
    !TOKEN.test(value.refreshToken) ||
    !isTime(value.refreshTokenExpiresAt) ||
    !isString(value.accessToken, ACCESS_TOKEN_MAX_LENGTH) ||
    !TOKEN.test(value.accessToken) ||
    !isTime(value.accessTokenExpiresAt)
  ) {
    return null;
  }
  return {
    sessionId: value.sessionId,
    accountId: value.accountId,
    market: value.market,
    deviceId: value.deviceId,
    refreshToken: value.refreshToken,
    refreshTokenExpiresAt: value.refreshTokenExpiresAt,
    accessToken: value.accessToken,
    accessTokenExpiresAt: value.accessTokenExpiresAt,
  };
}

export function parseSignInState(raw: unknown): SignInState | null {
  if (typeof raw !== "object" || raw === null) return null;
  const value = raw as Record<string, unknown>;
  if (
    !isString(value.challengeId) ||
    !UUID.test(value.challengeId) ||
    !isString(value.phoneNumber, 16) ||
    !E164.test(value.phoneNumber) ||
    !isString(value.market) ||
    !MARKET.test(value.market) ||
    typeof value.codeLength !== "number" ||
    !Number.isInteger(value.codeLength) ||
    value.codeLength < 4 ||
    value.codeLength > 10 ||
    !isTime(value.expiresAt) ||
    !isTime(value.resendAvailableAt) ||
    !isString(value.next, 300) ||
    !isLocalPath(value.next)
  ) {
    return null;
  }
  return {
    challengeId: value.challengeId,
    phoneNumber: value.phoneNumber,
    market: value.market,
    codeLength: value.codeLength,
    expiresAt: value.expiresAt,
    resendAvailableAt: value.resendAvailableAt,
    next: value.next,
  };
}

/**
 * A path on this website, safe to redirect to: it starts with one "/", is not protocol-relative
 * ("//host" or "/\host"), has no scheme, and holds only ordinary URL characters.
 */
export function isLocalPath(value: string): boolean {
  return /^\/(?![/\\])[A-Za-z0-9\-._~/%?=&]*$/.test(value) && value.length <= 300;
}

/** The session, or null when the cookie is missing, tampered with, sealed with another key or expired. */
export async function openSession(keys: SealKeys, value: string | undefined, now: number): Promise<CustomerSession | null> {
  const session = parseCustomerSession(await unseal(keys, "session", value));
  return session !== null && session.refreshTokenExpiresAt > now ? session : null;
}

export function sealSession(keys: SealKeys, session: CustomerSession): Promise<string> {
  return seal(keys, "session", session);
}

export async function openSignInState(keys: SealKeys, value: string | undefined, now: number): Promise<SignInState | null> {
  const state = parseSignInState(await unseal(keys, "sign-in", value));
  return state !== null && state.expiresAt > now ? state : null;
}

export function sealSignInState(keys: SealKeys, state: SignInState): Promise<string> {
  return seal(keys, "sign-in", state);
}

/** Seconds the session cookie lives: until the refresh token expires. */
export function sessionCookieMaxAge(session: CustomerSession, now: number): number {
  return Math.max(0, Math.floor((session.refreshTokenExpiresAt - now) / 1000));
}

export interface SessionTokens {
  readonly accessToken: string;
  readonly expiresIn: number;
  readonly refreshToken: string;
  readonly refreshTokenExpiresAt: string;
  readonly sessionId: string;
  readonly accountId: string;
}

/** The session from identity's SessionTokens (sign-in or refresh), or null if they are unusable. */
export function sessionFromTokens(tokens: SessionTokens, market: string, deviceId: string, now: number): CustomerSession | null {
  const refreshTokenExpiresAt = Date.parse(tokens.refreshTokenExpiresAt);
  if (!Number.isFinite(refreshTokenExpiresAt) || !Number.isFinite(tokens.expiresIn) || tokens.expiresIn < 1) return null;
  return parseCustomerSession({
    sessionId: tokens.sessionId,
    accountId: tokens.accountId,
    market,
    deviceId,
    refreshToken: tokens.refreshToken,
    refreshTokenExpiresAt,
    accessToken: tokens.accessToken,
    accessTokenExpiresAt: now + Math.floor(tokens.expiresIn) * 1000,
  });
}
