import { afterEach, describe, expect, it } from "vitest";

import { forgetRefreshes, needsRefresh, refreshSession, REFRESH_MARGIN_MS } from "@/lib/session/refresh";

import { fakeFetch, json, NOW, session, tokens } from "./fixtures";

afterEach(() => forgetRefreshes());

describe("token refresh", () => {
  it("refreshes only when the access token is about to expire", () => {
    expect(needsRefresh(session, session.accessTokenExpiresAt - REFRESH_MARGIN_MS - 1)).toBe(false);
    expect(needsRefresh(session, session.accessTokenExpiresAt - REFRESH_MARGIN_MS + 1)).toBe(true);
  });

  it("sends the refresh token and device ID with the market, and keeps the rotated token", async () => {
    const { fetch, calls } = fakeFetch(json(200, tokens));
    const outcome = await refreshSession({ baseUrl: "http://api.test", fetch }, session, NOW);
    expect(outcome).toEqual({ kind: "refreshed", session: expect.objectContaining({ refreshToken: tokens.refreshToken, accessToken: tokens.accessToken }) });
    expect(calls).toHaveLength(1);
    expect(calls[0]!.url).toBe("http://api.test/api/v1/auth/tokens/refresh");
    expect(calls[0]!.headers.get("x-market")).toBe("ET");
    expect(await calls[0]!.json()).toEqual({ refreshToken: session.refreshToken, deviceId: session.deviceId });
  });

  it("makes one call for concurrent and repeated refreshes of the same token (no reuse, which would revoke the session)", async () => {
    const { fetch, calls } = fakeFetch(json(200, tokens));
    const connection = { baseUrl: "http://api.test", fetch };
    const outcomes = await Promise.all([refreshSession(connection, session, NOW), refreshSession(connection, session, NOW), refreshSession(connection, session, NOW)]);
    const later = await refreshSession(connection, session, NOW + 5_000);
    expect(calls).toHaveLength(1);
    for (const outcome of [...outcomes, later]) expect(outcome.kind).toBe("refreshed");
  });

  it("ends the session when identity refuses the refresh token", async () => {
    const { fetch } = fakeFetch(json(401, { status: 401, title: "Unauthorized" }));
    expect(await refreshSession({ baseUrl: "http://api.test", fetch }, session, NOW)).toEqual({ kind: "rejected" });
  });

  it("keeps the session and tries again later when the API is unavailable", async () => {
    const { fetch, calls } = fakeFetch(json(503, { status: 503, title: "Unavailable" }), json(200, tokens));
    const connection = { baseUrl: "http://api.test", fetch };
    expect(await refreshSession(connection, session, NOW)).toEqual({ kind: "unavailable" });
    expect((await refreshSession(connection, session, NOW)).kind).toBe("refreshed");
    expect(calls).toHaveLength(2);
  });
});
