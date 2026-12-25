import { afterEach, describe, expect, it } from "vitest";

import { forgetRefreshes, needsRefresh, refreshSession, REFRESH_MARGIN_MS, REUSE_WINDOW_MS } from "@/lib/session/refresh";

import { connectionRefused, connectionReset, fakeFetch, json, NOW, session, tokens } from "./fixtures";

afterEach(() => forgetRefreshes());

const API = "http://api.test";

describe("token refresh", () => {
  it("refreshes only when the access token is about to expire", () => {
    expect(needsRefresh(session, session.accessTokenExpiresAt - REFRESH_MARGIN_MS - 1)).toBe(false);
    expect(needsRefresh(session, session.accessTokenExpiresAt - REFRESH_MARGIN_MS + 1)).toBe(true);
  });

  it("sends the refresh token and device ID with the market, and keeps the rotated token", async () => {
    const { fetch, calls } = fakeFetch(json(200, tokens));
    const outcome = await refreshSession({ baseUrl: API, fetch }, session, NOW);
    expect(outcome).toEqual({ kind: "refreshed", session: expect.objectContaining({ refreshToken: tokens.refreshToken, accessToken: tokens.accessToken }) });
    expect(calls).toHaveLength(1);
    expect(calls[0]!.url).toBe("http://api.test/api/v1/auth/tokens/refresh");
    expect(calls[0]!.headers.get("x-market")).toBe("ET");
    expect(await calls[0]!.json()).toEqual({ refreshToken: session.refreshToken, deviceId: session.deviceId });
  });

  it("makes one call for concurrent and repeated refreshes of the same token (no reuse, which would revoke the session)", async () => {
    const { fetch, calls } = fakeFetch(json(200, tokens));
    const connection = { baseUrl: API, fetch };
    const outcomes = await Promise.all([refreshSession(connection, session, NOW), refreshSession(connection, session, NOW), refreshSession(connection, session, NOW)]);
    const later = await refreshSession(connection, session, NOW + 5_000);
    expect(calls).toHaveLength(1);
    for (const outcome of [...outcomes, later]) expect(outcome.kind).toBe("refreshed");
  });

  it("gives a browser that still sends the old token the rotated session for the new access token's lifetime", async () => {
    const { fetch, calls } = fakeFetch(json(200, tokens));
    const connection = { baseUrl: API, fetch };
    await refreshSession(connection, session, NOW);
    // The new access token lives tokens.expiresIn seconds (600 s): longer than REUSE_WINDOW_MS.
    const late = NOW + tokens.expiresIn * 1000 - REFRESH_MARGIN_MS - 1_000;
    expect(late - NOW).toBeGreaterThan(REUSE_WINDOW_MS);
    const outcome = await refreshSession(connection, session, late);
    expect(outcome).toEqual({ kind: "refreshed", session: expect.objectContaining({ refreshToken: tokens.refreshToken }) });
    expect(calls).toHaveLength(1);
  });

  it("refreshes the rotated session in turn (once) when a request with the old token comes after it is due", async () => {
    const second = { ...tokens, accessToken: "eyJ.example-third-access-token.signature", refreshToken: "hsrt_example-third-refresh-token" };
    const { fetch, calls } = fakeFetch(json(200, tokens), json(200, second));
    const connection = { baseUrl: API, fetch };
    await refreshSession(connection, session, NOW);
    const due = NOW + tokens.expiresIn * 1000 - REFRESH_MARGIN_MS + 1_000;
    const outcomes = await Promise.all([refreshSession(connection, session, due), refreshSession(connection, session, due)]);
    for (const outcome of outcomes) expect(outcome).toEqual({ kind: "refreshed", session: expect.objectContaining({ refreshToken: second.refreshToken }) });
    expect(calls).toHaveLength(2);
    expect(await calls[1]!.json()).toEqual({ refreshToken: tokens.refreshToken, deviceId: session.deviceId });
  });

  it("ends the session when identity refuses the refresh token", async () => {
    const { fetch } = fakeFetch(json(401, { status: 401, title: "Unauthorized" }));
    expect(await refreshSession({ baseUrl: API, fetch }, session, NOW)).toEqual({ kind: "rejected" });
  });

  it("keeps the session and tries again later when the API answered with an error", async () => {
    const { fetch, calls } = fakeFetch(json(503, { status: 503, title: "Unavailable" }), json(200, tokens));
    const connection = { baseUrl: API, fetch };
    expect(await refreshSession(connection, session, NOW)).toEqual({ kind: "unavailable" });
    expect((await refreshSession(connection, session, NOW)).kind).toBe("refreshed");
    expect(calls).toHaveLength(2);
  });

  it("tries again later when the API could not be reached at all", async () => {
    const { fetch, calls } = fakeFetch(connectionRefused(), json(200, tokens));
    const connection = { baseUrl: API, fetch };
    expect(await refreshSession(connection, session, NOW)).toEqual({ kind: "unavailable" });
    expect((await refreshSession(connection, session, NOW)).kind).toBe("refreshed");
    expect(calls).toHaveLength(2);
  });

  it.each([
    ["the connection broke after the request was sent", connectionReset()],
    ["identity answered 200 with tokens that cannot be kept", json(200, { ...tokens, refreshToken: "" })],
    ["identity answered 200 with an unreadable body", () => new Response("<html>", { status: 200 })],
  ])("drops the session and never resends the token when %s", async (_name, answer) => {
    const { fetch, calls } = fakeFetch(answer, json(200, tokens));
    const connection = { baseUrl: API, fetch };
    expect(await refreshSession(connection, session, NOW)).toEqual({ kind: "lost" });
    expect(await refreshSession(connection, session, NOW + 1_000)).toEqual({ kind: "lost" });
    expect(calls).toHaveLength(1);
  });

  it("drops the session when the refresh times out, and does not resend the token", async () => {
    const calls: Request[] = [];
    const hanging = ((input: RequestInfo | URL, init?: RequestInit) => {
      calls.push(new Request(input, init));
      return new Promise<Response>((_resolve, reject) => init?.signal?.addEventListener("abort", () => reject(init.signal!.reason)));
    }) as typeof globalThis.fetch;
    const connection = { baseUrl: API, fetch: hanging, timeoutMs: 20 };
    expect(await refreshSession(connection, session, NOW)).toEqual({ kind: "lost" });
    expect(await refreshSession(connection, session, NOW + 1_000)).toEqual({ kind: "lost" });
    expect(calls).toHaveLength(1);
  });
});
