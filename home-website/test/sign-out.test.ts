import { NextResponse } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { sealSession, SESSION_COOKIE, SIGN_IN_COOKIE } from "@/lib/session/cookies";
import { importSealKeys } from "@/lib/session/seal";

import { connectionRefused, session } from "./fixtures";

/*
 * Sign-out and "sign in again" with the real session helpers (lib/session/server.ts): only the
 * request (next/headers) and the API are faked. What a browser gets is the Set-Cookie header, so
 * that is what these check, as a production build writes it.
 */

const KEY = Buffer.alloc(32, 9);
const ORIGIN = "https://www.shop.test";

const request = vi.hoisted(() => ({
  cookies: new Map<string, string>(),
  headers: new Headers(),
  response: null as unknown as { cookies: { set: (...args: never[]) => unknown }; headers: Headers },
  cookieReads: 0,
}));

vi.mock("next/headers", () => ({
  cookies: async () => {
    request.cookieReads += 1;
    return {
      get: (name: string) => (request.cookies.has(name) ? { name, value: request.cookies.get(name)! } : undefined),
      set: (...args: never[]) => request.response.cookies.set(...args),
    };
  },
  headers: async () => request.headers,
}));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw Object.assign(new Error(`redirect ${url}`), { url });
  },
}));

vi.mock("next/cache", () => ({ io: async () => undefined }));
vi.mock("@/lib/market/server", () => ({ activeMarkets: async () => [] }));

const { signInAgain, signOut } = await import("@/app/actions");
const { getSession, getSignInState, sessionsConfigured } = await import("@/lib/session/server");
const { CrossOriginActionError } = await import("@/lib/security/server-action");

function form(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
}

async function redirectOf(promise: Promise<unknown>): Promise<string> {
  try {
    await promise;
  } catch (error) {
    if (error instanceof Error && "url" in error) return String(error.url);
    throw error;
  }
  throw new Error("expected a redirect");
}

/** The Set-Cookie line for one cookie name. */
function setCookie(name: string): string | undefined {
  return request.response.headers.getSetCookie().find((line) => line.startsWith(`${name}=`));
}

/** A deletion a browser applies to a __Host- cookie: empty, expired, Secure and Path=/. */
function expectDeleted(name: string) {
  expect(name.startsWith("__Host-")).toBe(true);
  const line = setCookie(name);
  expect(line, `Set-Cookie for ${name}`).toBeDefined();
  expect(line).toMatch(new RegExp(`^${name}=;`));
  expect(line).toMatch(/;\s*Max-Age=0/);
  expect(line).toMatch(/;\s*Secure/i);
  expect(line).toMatch(/;\s*Path=\//);
}

const fetch = vi.fn<typeof globalThis.fetch>();

beforeEach(async () => {
  vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", KEY.toString("base64url"));
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
  vi.stubGlobal("fetch", fetch);
  fetch.mockReset();
  request.cookies = new Map();
  request.headers = new Headers({ origin: ORIGIN, host: "www.shop.test" });
  request.response = NextResponse.next();
  request.cookieReads = 0;
  const sealed = await sealSession(await importSealKeys([KEY]), { ...session, refreshTokenExpiresAt: Date.now() + 86_400_000, accessTokenExpiresAt: Date.now() + 600_000 });
  request.cookies.set(SESSION_COOKIE, sealed);
  request.cookies.set(SIGN_IN_COOKIE, "pending-sign-in");
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

describe("sign-out", () => {
  it("revokes the session at identity, deletes both cookies and goes to the home page", async () => {
    fetch.mockResolvedValue(new Response(null, { status: 204 }));
    expect(await redirectOf(signOut(form({ locale: "am" })))).toBe("/am");
    expect(fetch).toHaveBeenCalledTimes(1);
    const [url, init] = fetch.mock.calls[0]!;
    expect(String(url)).toBe("http://api.test/api/v1/auth/sessions/current");
    expect(init?.method).toBe("DELETE");
    expect(new Headers(init?.headers).get("authorization")).toBe(`Bearer ${session.accessToken}`);
    expect(new Headers(init?.headers).get("x-market")).toBe("ET");
    expectDeleted(SESSION_COOKIE);
    expectDeleted(SIGN_IN_COOKIE);
  });

  it("deletes both cookies even when identity cannot be reached", async () => {
    fetch.mockImplementation(async () => connectionRefused()());
    expect(await redirectOf(signOut(form({ locale: "en" })))).toBe("/en");
    expect(fetch).toHaveBeenCalledTimes(1);
    expectDeleted(SESSION_COOKIE);
    expectDeleted(SIGN_IN_COOKIE);
  });

  it("deletes the session cookie for sign-in again, and returns to the page afterwards", async () => {
    expect(await redirectOf(signInAgain(form({ locale: "en", returnTo: "/en/account/addresses" })))).toBe("/en/sign-in?next=%2Fen%2Faccount%2Faddresses");
    expectDeleted(SESSION_COOKIE);
  });

  it.each([
    ["another origin", { origin: "https://evil.test", host: "www.shop.test" }],
    ["no Origin", { host: "www.shop.test" }],
  ])("is refused, with nothing revoked or deleted, for a request from %s", async (_name, values) => {
    request.headers = new Headers(values);
    await expect(signOut(form({ locale: "en" }))).rejects.toBeInstanceOf(CrossOriginActionError);
    expect(fetch).not.toHaveBeenCalled();
    expect(request.response.headers.getSetCookie()).toEqual([]);
  });
});

describe("session helpers", () => {
  // Reading the request first makes every caller per-request; a build without keys must never
  // prerender "signed out" (the account's redirect to sign-in) or "sign-in not set up".
  it("read the request's cookies even when no keys are configured", async () => {
    vi.stubEnv("HOME_WEBSITE_SESSION_KEYS", "");
    expect(await getSession()).toBeNull();
    expect(await getSignInState()).toBeNull();
    expect(await sessionsConfigured()).toBe(false);
    expect(request.cookieReads).toBe(3);
  });
});
