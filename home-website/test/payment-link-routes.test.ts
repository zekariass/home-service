import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { json } from "./fixtures";
import { attempt, PAY_IDS } from "./payment-fixtures";

/*
 * Opening a payment link and coming back from the gateway (app/pay/[slug]/route.ts,
 * app/pay/return/[attemptId]/route.ts): where the token goes, which cookie carries it, and that
 * opening the link changes nothing (link-preview bots fetch it too).
 */

const store = vi.hoisted(() => ({ headers: new Headers() }));
vi.mock("next/headers", () => ({ headers: async () => store.headers, cookies: async () => ({ get: () => undefined }) }));

const exchange = await import("@/app/pay/[slug]/route");
const links = await import("@/lib/api/payment-links");
const { isTokenFingerprint, tokenFingerprint } = await import("@/features/payment-link/token");
const returned = await import("@/app/pay/return/[attemptId]/route");

const ORIGIN = "https://www.shop.test";
const TOKEN = "pl_EXAMPLEexampleEXAMPLEexampleEXAMPLEexample0";
const COOKIE = "__Secure-hs-pay-link";
const fetch = vi.fn<typeof globalThis.fetch>();

function request(path: string, headers: Record<string, string> = {}) {
  return new NextRequest(`${ORIGIN}${path}`, { headers: { host: "www.shop.test", ...headers } });
}

const params = <T>(value: T) => ({ params: Promise.resolve(value) });

/** The Set-Cookie header's attributes, lower-cased, by name. */
function cookieOf(response: Response): { value: string; attributes: Map<string, string> } {
  const header = response.headers.get("set-cookie") ?? "";
  const [pair, ...rest] = header.split(/;\s*/);
  const [name, value] = pair!.split("=");
  expect(name).toBe(COOKIE);
  return { value: value ?? "", attributes: new Map(rest.map((part) => [part.split("=")[0]!.toLowerCase(), part.split("=")[1] ?? ""])) };
}

beforeEach(() => {
  fetch.mockReset();
  vi.stubGlobal("fetch", fetch);
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
  store.headers = new Headers({ host: "www.shop.test" });
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("opening a payment link, GET /pay/<token>", () => {
  it("moves the token into an HttpOnly, Secure, SameSite=Lax cookie for /pay and answers 303 to a page without it", async () => {
    const response = await exchange.GET(request(`/pay/${TOKEN}`, { "accept-language": "am-ET,am;q=0.9" }), params({ slug: TOKEN }));
    expect(response.status).toBe(303);
    expect(response.headers.get("location")).toBe("/pay/am/checkout");
    expect(response.headers.get("location")).not.toContain(TOKEN);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(response.headers.get("referrer-policy")).toBe("no-referrer");
    const cookie = cookieOf(response);
    expect(cookie.value).toBe(TOKEN);
    expect(cookie.attributes.get("path")).toBe("/pay");
    expect(cookie.attributes.has("httponly")).toBe(true);
    expect(cookie.attributes.has("secure")).toBe(true);
    expect(cookie.attributes.get("samesite")).toBe("lax");
    // A session cookie: it ends with the browser session; the API checks the link's own expiry.
    expect(cookie.attributes.has("max-age")).toBe(false);
    expect(cookie.attributes.has("expires")).toBe(false);
  });

  it("calls no API operation and logs nothing, so a link-preview bot changes nothing", async () => {
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => {}));
    await exchange.GET(request(`/pay/${TOKEN}`), params({ slug: TOKEN }));
    expect(fetch).not.toHaveBeenCalled();
    for (const spy of spies) expect(spy).not.toHaveBeenCalled();
  });

  it("uses the remembered language first", async () => {
    const response = await exchange.GET(request(`/pay/${TOKEN}`, { cookie: "hs-locale=en", "accept-language": "am" }), params({ slug: TOKEN }));
    expect(response.headers.get("location")).toBe("/pay/en/checkout");
  });

  it("clears the cookie and says the link isn't valid for anything that is not a token", async () => {
    for (const slug of ["short", `${TOKEN}!`, "x".repeat(129)]) {
      const response = await exchange.GET(request(`/pay/${encodeURIComponent(slug)}`), params({ slug }));
      expect(response.status).toBe(303);
      expect(response.headers.get("location")).toBe("/pay/en/checkout?link=invalid");
      const cookie = cookieOf(response);
      expect(cookie.value).toBe("");
      expect(cookie.attributes.get("max-age")).toBe("0");
    }
  });

  it("sends /pay/en and /pay/am to that language's checkout and leaves the cookie alone", async () => {
    const response = await exchange.GET(request("/pay/am"), params({ slug: "am" }));
    expect(response.headers.get("location")).toBe("/pay/am/checkout");
    expect(response.headers.get("set-cookie")).toBeNull();
  });
});

describe("coming back from the gateway, GET /pay/return/<attemptId>", () => {
  const path = `/pay/return/${PAY_IDS.attempt}`;

  it("records the return with the token in the POST body only, then shows the waiting screen", async () => {
    fetch.mockImplementation(async () => json(200, { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 })());
    const response = await returned.GET(request(`${path}?gatewayRef=example`, { cookie: `${COOKIE}=${TOKEN}; hs-locale=am` }), params({ attemptId: PAY_IDS.attempt }));
    expect(response.status).toBe(303);
    // The gateway's query is dropped.
    // The page names the link by its token's fingerprint, never the token.
    expect(response.headers.get("location")).toBe(`/pay/am/attempts/${PAY_IDS.attempt}?link=${tokenFingerprint(TOKEN)}`);
    expect(response.headers.get("location")).not.toContain(TOKEN);
    expect(response.headers.get("cache-control")).toBe("no-store");
    expect(response.headers.get("referrer-policy")).toBe("no-referrer");
    expect(fetch).toHaveBeenCalledTimes(1);
    const [url, init] = fetch.mock.calls[0]!;
    expect(String(url)).toBe(`http://api.test/api/v1/payment-links/attempts/${PAY_IDS.attempt}/return`);
    expect(String(url)).not.toContain(TOKEN);
    expect(init!.method).toBe("POST");
    expect(JSON.parse(String(init!.body))).toEqual({ token: TOKEN });
    expect(new Headers(init!.headers).has("x-market")).toBe(false);
  });

  it("still shows the waiting screen when the API does not answer, which reads the attempt as it is", async () => {
    fetch.mockImplementation(async () => json(503, { type: "about:blank", status: 503 }, { "retry-after": "5" })());
    const response = await returned.GET(request(path, { cookie: `${COOKIE}=${TOKEN}` }), params({ attemptId: PAY_IDS.attempt }));
    expect(response.headers.get("location")).toBe(`/pay/en/attempts/${PAY_IDS.attempt}?link=${tokenFingerprint(TOKEN)}`);
  });

  it("calls nothing without the link's cookie, and refuses an attempt ID that is not one", async () => {
    const withoutCookie = await returned.GET(request(path), params({ attemptId: PAY_IDS.attempt }));
    expect(withoutCookie.headers.get("location")).toBe(`/pay/en/attempts/${PAY_IDS.attempt}`);
    const bad = await returned.GET(request("/pay/return/not-an-id", { cookie: `${COOKIE}=${TOKEN}` }), params({ attemptId: "not-an-id" }));
    expect(bad.headers.get("location")).toBe("/pay/en/checkout?link=invalid");
    expect(fetch).not.toHaveBeenCalled();
  });
});

describe("the payment-link operations (lib/api/payment-links.ts)", () => {
  const connection = { baseUrl: "http://api.test", fetch };

  it("send the token in a POST body to a path without it, with no market header", async () => {
    fetch.mockImplementation(async () => json(200, {})());
    await links.getPaymentLinkCheckout(connection, TOKEN);
    await links.getPaymentLinkAttempt(connection, TOKEN, PAY_IDS.attempt);
    const calls = fetch.mock.calls.map(([url, init]) => ({ url: String(url), method: init!.method, body: JSON.parse(String(init!.body)), headers: new Headers(init!.headers) }));
    expect(calls.map((call) => call.url)).toEqual(["http://api.test/api/v1/payment-links/checkout", `http://api.test/api/v1/payment-links/attempts/${PAY_IDS.attempt}/status`]);
    for (const call of calls) {
      expect(call.method).toBe("POST");
      expect(call.body).toEqual({ token: TOKEN });
      expect(call.headers.has("x-market")).toBe(false);
    }
  });

  it("refuse anything that is not a token before calling, without echoing it", async () => {
    await expect(links.getPaymentLinkCheckout(connection, "short")).rejects.toThrow(/^Not a payment-link token$/);
    expect(links.isPaymentLinkToken(TOKEN)).toBe(true);
    expect(links.isPaymentLinkToken(`${TOKEN}=`)).toBe(false);
    expect(links.isPaymentLinkToken("a".repeat(42))).toBe(false);
    expect(fetch).not.toHaveBeenCalled();
  });
});

describe("the token's fingerprint (features/payment-link/token.ts)", () => {
  it("is short, stable, different for another token, and does not contain the token", () => {
    const fingerprint = tokenFingerprint(TOKEN);
    expect(isTokenFingerprint(fingerprint)).toBe(true);
    expect(fingerprint).toHaveLength(11);
    expect(tokenFingerprint(TOKEN)).toBe(fingerprint);
    expect(tokenFingerprint(`${TOKEN.slice(0, -1)}1`)).not.toBe(fingerprint);
    expect(TOKEN).not.toContain(fingerprint);
    expect(isTokenFingerprint(TOKEN)).toBe(false);
  });
});
