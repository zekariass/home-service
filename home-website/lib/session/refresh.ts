import { refreshTokens } from "@/lib/api/identity";
import type { ApiConnection } from "@/lib/api/http";

import { sessionFromTokens, type CustomerSession } from "./cookies";

/*
 * Refreshing the access token (identity's refreshTokens). Identity ROTATES the refresh token: each
 * one works once, and sending a used one again revokes the whole session (reuse detection). A
 * browser often sends several requests at once (a page, its prefetches, a second tab), all with the
 * same cookie; if each refreshed on its own, the second would reuse the token and sign the customer
 * out. So refreshes are single-flight per refresh token: concurrent and repeated refreshes of the
 * same token within REUSE_WINDOW_MS share the first one's outcome, and only one call reaches the API.
 *
 * This works within one server process. A deployment with several website instances needs sticky
 * sessions or a shared store for this (Follow-ups, with the hosting decision).
 */

/** Refresh when the access token has less than this left, so a page's API calls do not race its expiry. */
export const REFRESH_MARGIN_MS = 60_000;
/** How long a refresh's outcome is shared with requests that still carry the old cookie. */
export const REUSE_WINDOW_MS = 60_000;

export type RefreshOutcome =
  | { readonly kind: "refreshed"; readonly session: CustomerSession }
  /** Identity refused the refresh token (401): the session is over. */
  | { readonly kind: "rejected" }
  /** The API could not answer; keep the session and try again on the next request. */
  | { readonly kind: "unavailable" };

interface Flight {
  readonly startedAt: number;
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

/** Refreshes the session's tokens, at most once per refresh token (see the file comment). */
export async function refreshSession(connection: ApiConnection, session: CustomerSession, now: number): Promise<RefreshOutcome> {
  for (const [key, flight] of flights) {
    if (now - flight.startedAt > REUSE_WINDOW_MS) flights.delete(key);
  }
  const key = await fingerprint(session.refreshToken);
  const existing = flights.get(key);
  if (existing !== undefined) return existing.outcome;

  const outcome = (async (): Promise<RefreshOutcome> => {
    const result = await refreshTokens(connection, session.market, { refreshToken: session.refreshToken, deviceId: session.deviceId });
    if (result.ok) {
      const refreshed = sessionFromTokens(result.data, session.market, session.deviceId, now);
      return refreshed === null ? { kind: "unavailable" } : { kind: "refreshed", session: refreshed };
    }
    if (result.problem.status === 401) return { kind: "rejected" };
    return { kind: "unavailable" };
  })();
  flights.set(key, { startedAt: now, outcome });
  const settled = await outcome;
  // An unavailable API is not remembered: the next request may try again with the same token.
  if (settled.kind === "unavailable") flights.delete(key);
  return settled;
}

/** For tests: forget every remembered refresh. */
export function forgetRefreshes(): void {
  flights.clear();
}
