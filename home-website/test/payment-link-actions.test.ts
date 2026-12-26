import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { connectionReset, json } from "./fixtures";
import { attempt, PAY_IDS } from "./payment-fixtures";

/*
 * Paying through a payment link (features/payment-link/actions.ts) with the API faked: the token
 * comes from the link's cookie and goes in the body only, the Idempotency-Key policy is the
 * signed-in checkout's, and neither the token nor the phone number is ever logged. `redirect`
 * throws, as Next.js's does.
 */

const TOKEN = "pl_EXAMPLEexampleEXAMPLEexampleEXAMPLEexample0";
const COOKIE = "__Secure-hs-pay-link";

const store = vi.hoisted(() => ({
  fetch: vi.fn<typeof fetch>(),
  headers: new Headers(),
  cookies: new Map<string, string>(),
}));

vi.mock("next/headers", () => ({
  headers: async () => store.headers,
  cookies: async () => ({ get: (name: string) => (store.cookies.has(name) ? { name, value: store.cookies.get(name)! } : undefined) }),
}));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw Object.assign(new Error(`redirect ${url}`), { url });
  },
}));

const { startLinkPayment } = await import("@/features/payment-link/actions");
const { tokenFingerprint } = await import("@/features/payment-link/token");
const { IDLE_PAY_FORM } = await import("@/features/payments/model");
const { CrossOriginActionError } = await import("@/lib/security/server-action");

const ORIGIN = "https://www.shop.test";
const KEY = "0195c0de-0000-7000-8000-00000000abd1";
const PHONE = "0900 000 019";
const E164 = "+251900000019";
const GATEWAY = "https://checkout.example.test/pay/example-session-secret";
const SERVICE_KEY = "test-website-service-key-not-a-secret-00001";
const URN = (name: string) => `urn:home-service:problem:${name}`;
const checkoutPage = "/pay/en/checkout";
const FINGERPRINT = tokenFingerprint(TOKEN);
const attemptPage = `/pay/en/attempts/${PAY_IDS.attempt}?link=${FINGERPRINT}`;

const values = {
  locale: "en",
  market: "ET",
  link: FINGERPRINT,
  method: "fake-wallet",
  phone: PHONE,
  expectedAmount: "8370.00",
  expectedCurrency: "ETB",
  phoneMethods: "fake-wallet",
  idempotencyKey: KEY,
};

function form(entries: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries(entries)) data.set(name, value);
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

function sent(index = 0) {
  const [url, init] = store.fetch.mock.calls[index]!;
  return { url: String(url), method: init!.method, headers: new Headers(init!.headers), body: init!.body === undefined ? undefined : JSON.parse(String(init!.body)) };
}

const spies = () => (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => {}));

beforeEach(() => {
  store.fetch.mockReset();
  vi.stubGlobal("fetch", store.fetch);
  store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test", "x-real-ip": "192.0.2.10" });
  store.cookies = new Map([[COOKIE, TOKEN]]);
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("paying through a payment link", () => {
  it("sends the token from the cookie in the body, the number in E.164 and the page's key, then shows the waiting screen", async () => {
    store.fetch.mockImplementation(async () => json(201, { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 })());
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)))).toBe(attemptPage);
    const request = sent();
    expect(request).toMatchObject({ url: "http://api.test/api/v1/payment-links/attempts", method: "POST" });
    expect(request.url).not.toContain(TOKEN);
    expect(request.body).toEqual({ token: TOKEN, method: "fake-wallet", expectedAmount: { amount: "8370.00", currency: "ETB" }, phoneNumber: E164, acknowledgeEarlierAttemptAwaiting: false });
    expect(request.headers.get("idempotency-key")).toBe(KEY);
    // No session and no market header: the link names its market.
    expect(request.headers.has("authorization")).toBe(false);
    expect(request.headers.has("x-market")).toBe(false);
  });

  it("never takes the token from the form", async () => {
    store.fetch.mockImplementation(async () => json(201, { attempt, checkoutState: "IN_PROGRESS" })());
    const other = "pl_OTHERotherOTHERotherOTHERotherOTHERother000";
    await redirectOf(startLinkPayment(IDLE_PAY_FORM, form({ ...values, token: other })));
    expect(sent().body.token).toBe(TOKEN);
  });

  it("sends the website's service key and the customer's address when configured", async () => {
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    vi.stubEnv("HOME_WEBSITE_CLIENT_IP_HEADER", "x-real-ip");
    store.fetch.mockImplementation(async () => json(201, { attempt, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)));
    expect(sent().headers.get("x-service-key")).toBe(SERVICE_KEY);
    expect(sent().headers.get("x-client-ip")).toBe("192.0.2.10");
  });

  it("shows this website's waiting screen for a redirect method too, never a redirect to the gateway (CSP form-action 'self')", async () => {
    const redirectAttempt = { ...attempt, method: "fake-card", customerAction: "REDIRECT", checkoutUrl: GATEWAY, phoneNumberMasked: undefined };
    store.fetch.mockImplementation(async () => json(201, { attempt: redirectAttempt, checkoutState: "IN_PROGRESS" })());
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form({ ...values, method: "fake-card" })))).toBe(attemptPage);
    expect(sent().body).not.toHaveProperty("phoneNumber");
  });

  it("sends the customer back to the checkout, calling nothing, when the link's cookie is gone", async () => {
    store.cookies = new Map();
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)))).toBe(checkoutPage);
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it.each([
    ["expired or revoked", json(410, { type: URN("payment-link-expired") })],
    ["unknown", json(404, { type: "about:blank" })],
  ])("shows the checkout, which says why, when the link is %s", async (_name, answer) => {
    store.fetch.mockImplementation(async () => answer());
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)))).toBe(checkoutPage);
  });

  it.each([
    ["for another link of this browser", { link: tokenFingerprint("pl_OTHERotherOTHERotherOTHERotherOTHERother000") }],
    ["without the link's fingerprint", { link: "" }],
  ])("never pays from a page %s: shows the current link's checkout, calling nothing", async (_name, change) => {
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form({ ...values, ...change })))).toBe("/pay/en/checkout?link=changed");
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("says a payment may already be pending when the link expired after a lost answer", async () => {
    store.fetch.mockImplementationOnce(async () => connectionReset()());
    const lost = await startLinkPayment(IDLE_PAY_FORM, form(values));
    expect(lost).toMatchObject({ error: "unknownOutcome", uncertain: true, idempotencyKey: KEY });
    store.fetch.mockImplementationOnce(async () => json(410, { type: URN("payment-link-expired") })());
    expect(await redirectOf(startLinkPayment(lost, form(values)))).toBe("/pay/en/checkout?link=expiredPending");
    // The same after a post without JavaScript, from the locked form's hidden field.
    store.fetch.mockImplementationOnce(async () => json(410, { type: URN("payment-link-expired") })());
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form({ ...values, uncertain: "1" })))).toBe("/pay/en/checkout?link=expiredPending");
  });

  it("reads a 400 (a malformed body) as an error with its reference, not as a link that isn't valid", async () => {
    store.fetch.mockImplementation(async () => json(400, { type: "about:blank" }, { "x-correlation-id": "0b7c2d3e-example-correlation" })());
    expect(await startLinkPayment(IDLE_PAY_FORM, form(values))).toMatchObject({ error: "generic", locked: false });
  });

  it("keeps the same locked request and key when the retry after a lost answer gets 429", async () => {
    store.fetch.mockImplementationOnce(async () => connectionReset()());
    const lost = await startLinkPayment(IDLE_PAY_FORM, form(values));
    store.fetch.mockImplementationOnce(async () => json(429, { type: URN("rate-limited") }, { "retry-after": "60" })());
    expect(await startLinkPayment(lost, form(values))).toMatchObject({ error: "tooManyRequests", locked: true, uncertain: true, idempotencyKey: KEY });
  });

  it("reads the checkout again with a notice when the amount changed", async () => {
    store.fetch.mockImplementation(async () => json(409, { type: URN("payment-amount-changed") })());
    expect(await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)))).toBe("/pay/en/checkout?notice=amountChanged");
  });

  it.each([
    ["a lost answer", connectionReset()],
    ["a server error", json(500, { type: "about:blank" })],
    ["a gateway timeout", json(504, {})],
  ])("keeps the request and its key after %s", async (_name, answer) => {
    store.fetch.mockImplementation(async () => answer());
    expect(await startLinkPayment(IDLE_PAY_FORM, form(values))).toMatchObject({ error: "unknownOutcome", locked: true, idempotencyKey: KEY });
  });

  it("keeps the key after 503 payment-gateway-unavailable, with Retry-After", async () => {
    store.fetch.mockImplementation(async () => json(503, { type: URN("payment-gateway-unavailable") }, { "retry-after": "20" })());
    expect(await startLinkPayment(IDLE_PAY_FORM, form(values))).toMatchObject({ error: "gatewayUnavailable", locked: true, idempotencyKey: KEY, retryAfterSeconds: 20 });
  });

  it("says to wait after 429, with a new key", async () => {
    store.fetch.mockImplementation(async () => json(429, { type: URN("rate-limited") }, { "retry-after": "120" })());
    const state = await startLinkPayment(IDLE_PAY_FORM, form(values));
    expect(state).toMatchObject({ error: "tooManyRequests", retryAfterSeconds: 120, locked: false });
    expect(state.idempotencyKey).not.toBe(KEY);
  });

  it("warns before a second request, then resends the same request acknowledged with the same key", async () => {
    store.fetch.mockImplementationOnce(async () => json(409, { type: URN("earlier-payment-awaiting"), earlierAttempts: [{ method: "fake-wallet", channel: "SIGNED_IN" }] })());
    const warned = await startLinkPayment(IDLE_PAY_FORM, form(values));
    expect(warned).toMatchObject({ error: "earlierAwaiting", locked: true, acknowledged: true, idempotencyKey: KEY });

    store.fetch.mockImplementationOnce(async () => json(201, { attempt, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startLinkPayment(warned, form({ ...values, acknowledge: "true", idempotencyKey: warned.idempotencyKey! })));
    expect(sent(1).headers.get("idempotency-key")).toBe(KEY);
    expect(sent(1).body).toEqual({ ...sent(0).body, acknowledgeEarlierAttemptAwaiting: true });
  });

  it("asks for a usable number before calling the API", async () => {
    const state = await startLinkPayment(IDLE_PAY_FORM, form({ ...values, phone: "12" }));
    expect(state).toMatchObject({ error: "invalid", fieldErrors: { phone: "phoneInvalid" }, idempotencyKey: KEY });
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("refuses a post from another origin", async () => {
    store.headers = new Headers({ origin: "https://evil.example.test", host: "www.shop.test" });
    await expect(startLinkPayment(IDLE_PAY_FORM, form(values))).rejects.toBeInstanceOf(CrossOriginActionError);
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("never logs the token, the phone number, the gateway's URL or the service key, even when the API fails", async () => {
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    const logged = spies();
    store.fetch.mockImplementationOnce(async () => json(500, { type: "about:blank", detail: `echo ${TOKEN} ${E164}` })());
    await startLinkPayment(IDLE_PAY_FORM, form(values));
    store.fetch.mockImplementationOnce(async () => json(410, { type: URN("payment-link-expired"), detail: `echo ${TOKEN}` })());
    await redirectOf(startLinkPayment(IDLE_PAY_FORM, form(values)));
    store.fetch.mockImplementationOnce(async () => json(201, { attempt: { ...attempt, customerAction: "REDIRECT", checkoutUrl: GATEWAY }, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startLinkPayment(IDLE_PAY_FORM, form({ ...values, method: "fake-card" })));
    expect(logged.some((spy) => spy.mock.calls.length > 0)).toBe(true);
    const output = JSON.stringify(logged.map((spy) => spy.mock.calls));
    for (const secret of [TOKEN, E164, PHONE, "900000019", GATEWAY, "example-session-secret", SERVICE_KEY, "192.0.2.10"]) expect(output).not.toContain(secret);
  });
});
