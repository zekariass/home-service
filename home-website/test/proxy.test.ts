import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { openSession, sealSession, sealSignInState, SESSION_COOKIE, SIGN_IN_COOKIE } from "@/lib/session/cookies";
import { sessionKeys } from "@/lib/session/keys";
import { forgetRefreshes } from "@/lib/session/refresh";
import { isAccountPagePath, isPaymentLinkPath, isStaticPath, proxy } from "@/proxy";

import { connectionReset, session, tokens } from "./fixtures";

const KEY = Buffer.alloc(32, 5).toString("base64url");
const ORIGIN = "http://shop.test";

function request(path: string, init: { method?: string; headers?: Record<string, string> } = {}) {
  return new NextRequest(`${ORIGIN}${path}`, { method: init.method ?? "GET", headers: { host: "shop.test", ...init.headers } });
}

beforeEach(() => {
  vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", KEY);
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  forgetRefreshes();
});

describe("CSRF check", () => {
  it("lets a same-origin form post through", async () => {
    const response = await proxy(request("/en/account/settings", { method: "POST", headers: { origin: ORIGIN, "sec-fetch-site": "same-origin" } }));
    expect(response.status).toBe(200);
    expect(response.headers.get("x-middleware-next")).toBe("1");
  });

  it("answers a cross-site post with 403 before anything else", async () => {
    const response = await proxy(request("/en/account/settings", { method: "POST", headers: { origin: "http://evil.test" } }));
    expect(response.status).toBe(403);
  });

  // A server action runs on whatever path it is posted to, a static file's included (security review).
  it.each(["/en", "/icons/x", "/_next/x", "/_next/static/chunks/x.js", "/favicon.ico", "/favicon.icox", "/robots.txt", "/x"])(
    "refuses a post without an Origin to %s",
    async (path) => {
      expect((await proxy(request(path, { method: "POST" }))).status).toBe(403);
    },
  );

  it("refuses every post when a production server has no HOME_WEBSITE_ORIGIN (fail closed)", async () => {
    vi.stubEnv("HOME_WEBSITE_ORIGIN", "");
    const response = await proxy(request("/en/account/settings", { method: "POST", headers: { origin: ORIGIN } }));
    expect(response.status).toBe(403);
  });

  it("serves a static file untouched, and refuses a same-origin post to one", async () => {
    const icon = await proxy(request("/icons/check.svg"));
    expect(icon.headers.get("x-middleware-next")).toBe("1");
    expect(icon.headers.get("location")).toBeNull();
    expect((await proxy(request("/icons/check.svg", { method: "POST", headers: { origin: ORIGIN } }))).status).toBe(405);
    expect(isStaticPath("/favicon.icox")).toBe(false);
    expect(isStaticPath("/en/icons/x")).toBe(false);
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

/** The value of one cookie in a Cookie header. */
function cookieValue(header: string | null, name: string): string | undefined {
  return header
    ?.split(/;\s*/)
    .find((pair) => pair.startsWith(`${name}=`))
    ?.slice(name.length + 1);
}

/** Asserts the response deletes the session cookie with the attributes a __Host- cookie needs. */
function expectSessionDeleted(response: Response) {
  const header = response.headers.get("set-cookie") ?? "";
  expect(SESSION_COOKIE).toBe("__Host-hs-session");
  expect(header).toMatch(/^__Host-hs-session=;/);
  expect(header).toMatch(/;\s*Secure/i);
  expect(header).toMatch(/;\s*Path=\//);
  expect(header).toMatch(/;\s*Max-Age=0/);
  expect(header).toMatch(/;\s*HttpOnly/i);
}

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
  });

  it("hands the refreshed session to this request's render too, in its Cookie header", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify(tokens), { status: 200, headers: { "content-type": "application/json" } })));
    const response = await proxy(request("/en/account", { headers: { cookie: `hs-locale=en; ${SESSION_COOKIE}=${await sealed(10_000)}` } }));
    const sent = cookieValue(response.headers.get("set-cookie")?.split(";")[0] ?? null, SESSION_COOKIE);
    const forwarded = cookieValue(response.headers.get("x-middleware-request-cookie"), SESSION_COOKIE);
    expect(forwarded).toBe(sent);
    const opened = await openSession((await sessionKeys())!, forwarded, Date.now());
    expect(opened?.refreshToken).toBe(tokens.refreshToken);
    expect(opened?.accessToken).toBe(tokens.accessToken);
    expect(cookieValue(response.headers.get("x-middleware-request-cookie"), "hs-locale")).toBe("en");
  });

  it("drops the session when identity refuses the refresh token, with the cookie's own attributes", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ status: 401 }), { status: 401, headers: { "content-type": "application/problem+json" } })));
    expectSessionDeleted(await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=${await sealed(10_000)}` } })));
  });

  it("drops the session when the refresh's answer was lost (the token may have been rotated)", async () => {
    vi.stubGlobal("fetch", vi.fn(async () => connectionReset()()));
    expectSessionDeleted(await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=${await sealed(10_000)}` } })));
  });

  it("drops a cookie that does not open, with the cookie's own attributes", async () => {
    expectSessionDeleted(await proxy(request("/en/account", { headers: { cookie: `${SESSION_COOKIE}=forged` } })));
  });
});

describe("payment-link checkout (P1.D3)", () => {
  const TOKEN = "pl_EXAMPLEexampleEXAMPLEexampleEXAMPLEexample0";

  it("passes /pay/… through with no language redirect, no session refresh and no cookie set", async () => {
    const fetch = vi.fn<typeof globalThis.fetch>();
    vi.stubGlobal("fetch", fetch);
    for (const path of [`/pay/${TOKEN}`, "/pay/en/checkout", "/pay/return/0195c0de-0000-7000-8000-00000000a771"]) {
      const response = await proxy(request(path, { headers: { cookie: `${SESSION_COOKIE}=not-a-sealed-session` } }));
      expect(response.headers.get("x-middleware-next")).toBe("1");
      expect(response.headers.get("location")).toBeNull();
      expect(response.headers.get("set-cookie")).toBeNull();
    }
    expect(fetch).not.toHaveBeenCalled();
  });

  it("still refuses a cross-site post to the link checkout", async () => {
    const response = await proxy(request("/pay/en/checkout", { method: "POST", headers: { origin: "http://evil.test" } }));
    expect(response.status).toBe(403);
  });

  it("matches /pay/… only, not /pay or a page that starts with pay", () => {
    expect(isPaymentLinkPath("/pay/en/checkout")).toBe(true);
    expect(isPaymentLinkPath("/pay")).toBe(false);
    expect(isPaymentLinkPath("/payments")).toBe(false);
    expect(isPaymentLinkPath("/en/account/invoices")).toBe(false);
  });
});

describe("the account without a session", () => {
  const PAY = "/en/account/invoices/0195c0de-0000-7000-8000-00000000a601/pay";
  const SIGN_IN = `http://shop.test/en/sign-in?next=${encodeURIComponent(PAY)}`;

  async function sealed(expiresInMs: number) {
    const keys = await sessionKeys();
    return sealSession(keys!, { ...session, accessTokenExpiresAt: Date.now() + expiresInMs, refreshTokenExpiresAt: Date.now() + 86_400_000 });
  }

  // Without JavaScript a redirect thrown while the page renders never happens (the page has begun
  // with a 200): the proxy answers with a real one.
  it("redirects a GET of an account page without a session to sign-in, returning to the page", async () => {
    for (const method of ["GET", "HEAD"]) {
      const response = await proxy(request(PAY, { method }));
      expect(response.status).toBe(307);
      expect(response.headers.get("location")).toBe(SIGN_IN);
    }
    expect((await proxy(request("/am/account"))).headers.get("location")).toBe(`http://shop.test/am/sign-in?next=${encodeURIComponent("/am/account")}`);
  });

  it("returns to the path alone, never the query", async () => {
    const response = await proxy(request(`${PAY}?method=fake-wallet&next=//evil.test`));
    expect(response.headers.get("location")).toBe(SIGN_IN);
  });

  it("lets an account page with a session through", async () => {
    vi.stubGlobal("fetch", vi.fn());
    const response = await proxy(request(PAY, { headers: { cookie: `${SESSION_COOKIE}=${await sealed(600_000)}` } }));
    expect(response.headers.get("x-middleware-next")).toBe("1");
    expect(response.headers.get("location")).toBeNull();
  });

  it("redirects, and drops the cookie, when the session does not open or its refresh is refused", async () => {
    const forged = await proxy(request(PAY, { headers: { cookie: `${SESSION_COOKIE}=forged` } }));
    expect(forged.headers.get("location")).toBe(SIGN_IN);
    expectSessionDeleted(forged);
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ status: 401 }), { status: 401, headers: { "content-type": "application/problem+json" } })));
    const refused = await proxy(request(PAY, { headers: { cookie: `${SESSION_COOKIE}=${await sealed(10_000)}` } }));
    expect(refused.headers.get("location")).toBe(SIGN_IN);
    expectSessionDeleted(refused);
  });

  it("redirects when sessions are not configured, as the page does (sign-in then says so), whatever cookie the browser sends", async () => {
    const cookie = `${SESSION_COOKIE}=${await sealed(600_000)}`;
    vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", "");
    expect((await proxy(request(PAY))).headers.get("location")).toBe(SIGN_IN);
    // A cookie sealed while keys were configured opens nothing now: still not signed in.
    const withCookie = await proxy(request(PAY, { headers: { cookie } }));
    expect(withCookie.status).toBe(307);
    expect(withCookie.headers.get("location")).toBe(SIGN_IN);
  });

  it("leaves posts, the gateway's return route and the other pages alone", async () => {
    const post = await proxy(request(PAY, { method: "POST", headers: { origin: ORIGIN } }));
    expect(post.headers.get("x-middleware-next")).toBe("1");
    for (const path of ["/en/account/invoices/0195c0de-0000-7000-8000-00000000a601/payments/0195c0de-0000-7000-8000-00000000a801/return", "/en", "/en/sign-in", "/en/accounts"]) {
      const response = await proxy(request(path));
      expect(response.headers.get("location")).toBeNull();
    }
  });

  it("matches the account's pages only", () => {
    expect(isAccountPagePath("/en/account")).toBe(true);
    expect(isAccountPagePath("/am/account/settings")).toBe(true);
    expect(isAccountPagePath("/en/account/invoices/x/payments/y")).toBe(true);
    expect(isAccountPagePath("/en/account/invoices/x/payments/y/return")).toBe(false);
    expect(isAccountPagePath("/fr/account")).toBe(false);
    expect(isAccountPagePath("/en/accounts")).toBe(false);
    expect(isAccountPagePath("/account")).toBe(false);
  });
});

describe("sign-in's redirects", () => {
  async function sealed() {
    const keys = await sessionKeys();
    return sealSession(keys!, { ...session, accessTokenExpiresAt: Date.now() + 600_000, refreshTokenExpiresAt: Date.now() + 86_400_000 });
  }
  async function signInCookie(expiresInMs = 600_000) {
    const keys = await sessionKeys();
    const now = Date.now();
    return sealSignInState(keys!, { challengeId: "0195c0de-0000-7000-8000-00000000a901", phoneNumber: "+251900000019", market: "ET", codeLength: 6, expiresAt: now + expiresInMs, resendAvailableAt: now + 60_000, next: "/en/account" });
  }

  it("sends a signed-in visitor on from the phone step, to `next` as the page checks it", async () => {
    const cookie = `${SESSION_COOKIE}=${await sealed()}`;
    const to = async (query: string) => (await proxy(request(`/en/sign-in${query}`, { headers: { cookie } }))).headers.get("location");
    expect(await to(`?next=${encodeURIComponent("/en/account/invoices")}`)).toBe("http://shop.test/en/account/invoices");
    expect(await to("")).toBe("http://shop.test/en/account");
    expect(await to(`?next=${encodeURIComponent("//evil.test/x")}`)).toBe("http://shop.test/en/account");
    expect(await to(`?next=${encodeURIComponent("https://evil.test/")}`)).toBe("http://shop.test/en/account");
    expect(await to(`?next=${encodeURIComponent("/en/sign-in/code")}`)).toBe("http://shop.test/en/account");
    expect(await to("?next=%2Fen%2Forders&next=%2Fen%2Faccount%2Fsettings")).toBe("http://shop.test/en/account");
  });

  it("leaves the phone step to a visitor without a session", async () => {
    const response = await proxy(request("/en/sign-in?next=%2Fen%2Faccount"));
    expect(response.headers.get("x-middleware-next")).toBe("1");
  });

  it("sends the code step to the account with a session, and back to the phone step without a sign-in in progress", async () => {
    const signedIn = await proxy(request("/en/sign-in/code", { headers: { cookie: `${SESSION_COOKIE}=${await sealed()}; ${SIGN_IN_COOKIE}=${await signInCookie()}` } }));
    expect(signedIn.status).toBe(307);
    expect(signedIn.headers.get("location")).toBe("http://shop.test/en/account");
    for (const cookie of ["", `${SIGN_IN_COOKIE}=forged`, `${SIGN_IN_COOKIE}=${await signInCookie(-1_000)}`]) {
      const response = await proxy(request("/am/sign-in/code", { headers: { cookie } }));
      expect(response.status).toBe(307);
      expect(response.headers.get("location")).toBe("http://shop.test/am/sign-in?expired=1");
    }
  });

  it("deletes a sign-in cookie that does not open on the way back to the phone step, with the cookie's own attributes", async () => {
    for (const cookie of [`${SIGN_IN_COOKIE}=forged`, `${SIGN_IN_COOKIE}=${await signInCookie(-1_000)}`]) {
      const response = await proxy(request("/en/sign-in/code", { headers: { cookie } }));
      expect(response.headers.get("location")).toBe("http://shop.test/en/sign-in?expired=1");
      const deleted = response.headers.getSetCookie().find((line) => line.startsWith(`${SIGN_IN_COOKIE}=;`));
      expect(deleted).toBeDefined();
      expect(deleted).toMatch(/;\s*Path=\//);
      expect(deleted).toMatch(/;\s*Max-Age=0/);
      expect(deleted).toMatch(/;\s*HttpOnly/i);
    }
    // No cookie, nothing to delete.
    expect((await proxy(request("/en/sign-in/code"))).headers.getSetCookie()).toEqual([]);
    // Not configured: cookies are not read, and so not deleted.
    vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", "");
    expect((await proxy(request("/en/sign-in/code", { headers: { cookie: `${SIGN_IN_COOKIE}=forged` } }))).headers.getSetCookie()).toEqual([]);
  });

  it("sends the refreshed session's cookie with its redirect, whether the refresh rotated it or was refused", async () => {
    const keys = await sessionKeys();
    const expiring = `${SESSION_COOKIE}=${await sealSession(keys!, { ...session, accessTokenExpiresAt: Date.now() + 10_000, refreshTokenExpiresAt: Date.now() + 86_400_000 })}`;
    // Rotated: the phone step sends the signed-in visitor on, carrying the new sealed session.
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify(tokens), { status: 200, headers: { "content-type": "application/json" } })));
    const rotated = await proxy(request("/en/sign-in?next=%2Fen%2Faccount%2Finvoices", { headers: { cookie: expiring } }));
    expect(rotated.status).toBe(307);
    expect(rotated.headers.get("location")).toBe("http://shop.test/en/account/invoices");
    const sent = rotated.headers.getSetCookie().find((line) => line.startsWith(`${SESSION_COOKIE}=`) && !line.startsWith(`${SESSION_COOKIE}=;`));
    const opened = await openSession(keys!, sent?.split(";")[0]?.slice(SESSION_COOKIE.length + 1), Date.now());
    expect(opened?.refreshToken).toBe(tokens.refreshToken);
    expect(sent).not.toContain(tokens.refreshToken);
    forgetRefreshes();
    // Refused: no longer signed in, so the code step goes back to the phone step, deleting the session.
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ status: 401 }), { status: 401, headers: { "content-type": "application/problem+json" } })));
    const refused = await proxy(request("/en/sign-in/code", { headers: { cookie: expiring } }));
    expect(refused.status).toBe(307);
    expect(refused.headers.get("location")).toBe("http://shop.test/en/sign-in?expired=1");
    expectSessionDeleted(refused);
  });

  it("leaves the code step to a sign-in in progress, and the locked page and posts alone", async () => {
    const cookie = `${SIGN_IN_COOKIE}=${await signInCookie()}`;
    expect((await proxy(request("/en/sign-in/code", { headers: { cookie } }))).headers.get("x-middleware-next")).toBe("1");
    expect((await proxy(request("/en/sign-in/locked"))).headers.get("x-middleware-next")).toBe("1");
    // With a session too: the locked page is not one sign-in sends on.
    const locked = await proxy(request("/en/sign-in/locked?minutes=10", { headers: { cookie: `${SESSION_COOKIE}=${await sealed()}` } }));
    expect(locked.headers.get("x-middleware-next")).toBe("1");
    expect(locked.headers.get("location")).toBeNull();
    expect((await proxy(request("/en/sign-in/code", { method: "POST", headers: { origin: ORIGIN } }))).headers.get("x-middleware-next")).toBe("1");
  });

  it("does not open the sign-in step when sessions are not configured (the page sends to the phone step)", async () => {
    const cookie = `${SIGN_IN_COOKIE}=${await signInCookie()}`;
    vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", "");
    expect((await proxy(request("/en/sign-in/code", { headers: { cookie } }))).headers.get("location")).toBe("http://shop.test/en/sign-in?expired=1");
  });
});
