import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { sealSession, SESSION_COOKIE } from "@/lib/session/cookies";
import { sessionKeys } from "@/lib/session/keys";
import { forgetRefreshes } from "@/lib/session/refresh";
import { isSameOriginRequest, proxy } from "@/proxy";

import { session, tokens } from "./fixtures";

const KEY = Buffer.alloc(32, 5).toString("base64url");

function request(path: string, init: { method?: string; headers?: Record<string, string> } = {}) {
  return new NextRequest(`http://shop.test${path}`, { method: init.method ?? "GET", headers: { host: "shop.test", ...init.headers } });
}

beforeEach(() => {
  vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", KEY);
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  forgetRefreshes();
});

describe("CSRF check", () => {
  it("accepts a same-origin form post", () => {
    expect(isSameOriginRequest(request("/en", { headers: { origin: "http://shop.test", "sec-fetch-site": "same-origin" } }), undefined)).toBe(true);
  });

  it.each([
    ["another site's origin", { origin: "http://evil.test" }],
    ["no origin", {}],
    ['the "null" origin', { origin: "null" }],
    ["a cross-site fetch", { origin: "http://shop.test", "sec-fetch-site": "cross-site" }],
  ])("refuses %s", (_name, headers) => {
    expect(isSameOriginRequest(request("/en", { headers }), undefined)).toBe(false);
  });

  it("accepts only the configured origin when one is set", () => {
    const post = request("/en", { headers: { origin: "https://www.shop.test" } });
    expect(isSameOriginRequest(post, "https://www.shop.test/")).toBe(true);
    expect(isSameOriginRequest(request("/en", { headers: { origin: "http://shop.test" } }), "https://www.shop.test")).toBe(false);
  });

  it("answers a cross-site post with 403 before anything else", async () => {
    const response = await proxy(request("/en/account/settings", { method: "POST", headers: { origin: "http://evil.test" } }));
    expect(response.status).toBe(403);
  });
});

describe("language in the path", () => {
  it("redirects a path without a language to the remembered one", async () => {
    const response = await proxy(request("/account?x=1", { headers: { cookie: "hs-locale=am" } }));
    expect(response.status).toBe(307);
    expect(response.headers.get("location")).toBe("http://shop.test/am/account?x=1");
  });

  it("falls back to the browser's language, then English", async () => {
    expect((await proxy(request("/", { headers: { "accept-language": "am-ET,am;q=0.9,en;q=0.5" } }))).headers.get("location")).toBe("http://shop.test/am");
    expect((await proxy(request("/", { headers: { "accept-language": "fr" } }))).headers.get("location")).toBe("http://shop.test/en");
  });

  it("remembers the language of a page the visitor opens, not of a prefetch", async () => {
    const opened = await proxy(request("/am", { headers: { "sec-fetch-dest": "document" } }));
    expect(opened.cookies.get("hs-locale")?.value).toBe("am");
    const prefetched = await proxy(request("/am", { headers: { "sec-fetch-dest": "empty" } }));
    expect(prefetched.cookies.get("hs-locale")).toBeUndefined();
  });
});

describe("session refresh", () => {
  async function sealed(expiresInMs: number) {
    const keys = await sessionKeys();
    return sealSession(keys!, { ...session, accessTokenExpiresAt: Date.now() + expiresInMs, refreshTokenExpiresAt: Date.now() + 86_400_000 });
  }

  it("leaves a fresh session alone", async () => {
    const fetch = vi.fn();
    vi.stubGlobal("fetch", fetch);
    const response = await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=${await sealed(600_000)}` } }));
    expect(fetch).not.toHaveBeenCalled();
    expect(response.cookies.get(SESSION_COOKIE)).toBeUndefined();
  });

  it("refreshes an expiring session and sends the new sealed cookie, httpOnly, with no token in clear", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify(tokens), { status: 200, headers: { "content-type": "application/json" } })));
    const response = await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=${await sealed(10_000)}` } }));
    const cookie = response.headers.get("set-cookie") ?? "";
    expect(cookie).toContain(`${SESSION_COOKIE}=`);
    expect(cookie.toLowerCase()).toContain("httponly");
    expect(cookie.toLowerCase()).toContain("samesite=lax");
    expect(cookie).not.toContain(tokens.refreshToken);
    expect(cookie).not.toContain(tokens.accessToken);
    // The page rendered for this request reads the new session too.
    expect(response.headers.get("x-middleware-request-cookie") ?? response.headers.get("x-middleware-override-headers")).toBeTruthy();
  });

  it("drops the session when identity refuses the refresh token", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ status: 401 }), { status: 401, headers: { "content-type": "application/problem+json" } })));
    const response = await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=${await sealed(10_000)}` } }));
    expect(response.headers.get("set-cookie")).toMatch(new RegExp(`${SESSION_COOKIE}=;`));
  });

  it("drops a cookie that does not open", async () => {
    const response = await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=forged` } }));
    expect(response.headers.get("set-cookie")).toMatch(new RegExp(`${SESSION_COOKIE}=;`));
  });
});
