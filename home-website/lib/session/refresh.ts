import { refreshTokens } from "@/lib/api/identity";
import type { ApiConnection } from "@/lib/api/http";

import { sessionFromTokens, type CustomerSession } from "./cookies";

/*
 * Refreshing the access token (identity's refreshTokens). Identity ROTATES the refresh token: each
 * one works once, and sending a used one again revokes the whole session (reuse detection). So the
 * website must never send a refresh token twice, even when its first answer was lost:
 *
 * - Concurrent requests. A browser often sends several requests at once (a page, its prefetches, a
 *   second tab), all with the same cookie. Refreshes are single-flight per refresh token: only one
 *   call reaches the API, and every request with that token shares its outcome.
 * - A response the browser never got. If the response that carried the new cookie was aborted (a
 *   closed tab, a lost connection), the browser keeps sending the old one. A successful rotation is
 *   therefore remembered (old token -> new session) for at least the new access token's lifetime,
 *   and a request with the old token gets the new session in its cookie; if that one is due for a
 *   refresh itself, it is refreshed in turn (once, the same way).
 * - An answer the website never got. A refresh that timed out or whose connection broke after the
 *   request was sent, and a 200 whose tokens cannot be used, may have rotated the token at identity
 *   all the same. Such a refresh is "lost": the session is dropped (the customer signs in again),
 *   and the old token is never tried again, which would trip reuse detection. Only a refresh that
 *   certainly did not reach identity (no connection, or an error status) is tried again later.
 *
 * Remembered refreshes are keyed by a SHA-256 of the refresh token, never the token itself, and
 * nothing here is logged. This works within one server process. A deployment with several website
 * instances needs sticky sessions or a shared store for this (Follow-ups, with the hosting
 * decision); a short grace period for the previous refresh token is identity's decision (Follow-ups).
 */

/** Refresh when the access token has less than this left, so a page's API calls do not race its expiry. */
export const REFRESH_MARGIN_MS = 60_000;
/** The shortest time a refresh's outcome is remembered (a refreshed one: until its access token expires). */
export const REUSE_WINDOW_MS = 60_000;
/** The most refreshes remembered at once; the oldest go first. */
export const MAX_REMEMBERED_REFRESHES = 10_000;

export type RefreshOutcome =
  | { readonly kind: "refreshed"; readonly session: CustomerSession }
  /** Identity refused the refresh token (401): the session is over. */
  | { readonly kind: "rejected" }
  /** The refresh may have rotated the token without the website getting the new one: drop the session. */
  | { readonly kind: "lost" }
  /** The API certainly did not take the refresh; keep the session and try again on the next request. */
  | { readonly kind: "unavailable" };

interface Flight {
  keepUntil: number;
  readonly outcome: Promise<RefreshOutcome>;
}

const flights = new Map<string, Flight>();

async function fingerprint(refreshToken: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(refreshToken));
  return Buffer.from(digest).toString("base64url");
}

export function needsRefresh(session: CustomerSession, now: number): boolean {
  return session.accessTokenExpiresAt - now < REFRESH_MARGIN_MS;
}

function forgetOld(now: number): void {
  for (const [key, flight] of flights) {
    if (flight.keepUntil < now) flights.delete(key);
  }
  for (const key of flights.keys()) {
    if (flights.size < MAX_REMEMBERED_REFRESHES) break;
    flights.delete(key);
  }
}

async function refreshOnce(connection: ApiConnection, session: CustomerSession, now: number): Promise<RefreshOutcome> {
  const result = await refreshTokens(connection, session.market, { refreshToken: session.refreshToken, deviceId: session.deviceId });
  if (result.ok) {
    const refreshed = sessionFromTokens(result.data, session.market, session.deviceId, now);
    // Identity has rotated the token, but the new one cannot be kept.
    return refreshed === null ? { kind: "lost" } : { kind: "refreshed", session: refreshed };
  }
  if (result.problem.status === 401) return { kind: "rejected" };
  if (result.problem.mayHaveTakenEffect === true) return { kind: "lost" };
  return { kind: "unavailable" };
}

/** Refreshes the session's tokens, at most once per refresh token (see the file comment). */
export async function refreshSession(connection: ApiConnection, session: CustomerSession, now: number): Promise<RefreshOutcome> {
  forgetOld(now);
  const key = await fingerprint(session.refreshToken);
  const existing = flights.get(key);
  if (existing !== undefined) {
    const shared = await existing.outcome;
    // A request with an old token gets the session it was rotated to, refreshed in turn if due.
    if (shared.kind === "refreshed" && needsRefresh(shared.session, now)) return refreshSession(connection, shared.session, now);
    return shared;
  }

  const flight: Flight = { keepUntil: Number.POSITIVE_INFINITY, outcome: refreshOnce(connection, session, now).catch((): RefreshOutcome => ({ kind: "unavailable" })) };
  flights.set(key, flight);
  const settled = await flight.outcome;
  if (settled.kind === "unavailable") {
    // Not remembered: the next request may try again with the same token.
    flights.delete(key);
  } else {
    flight.keepUntil = Math.max(now + REUSE_WINDOW_MS, settled.kind === "refreshed" ? settled.session.accessTokenExpiresAt : 0);
  }
  return settled;
}

/** For tests: forget every remembered refresh. */
export function forgetRefreshes(): void {
  flights.clear();
}
