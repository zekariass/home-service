import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { CustomerSession } from "@/lib/session/cookies";

import { connectionRefused, connectionReset, json, session } from "./fixtures";
import { attempt, PAY_IDS } from "./payment-fixtures";

/*
 * Paying an invoice from the account (features/payments/actions.ts) with the API faked: what is
 * sent, which Idempotency-Key, where the customer goes, and what is never logged. `redirect`
 * throws, as Next.js's does.
 */

const store = vi.hoisted(() => ({
  session: null as CustomerSession | null,
  fetch: vi.fn<typeof fetch>(),
  headers: new Headers(),
}));

vi.mock("next/headers", () => ({ headers: async () => store.headers }));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw Object.assign(new Error(`redirect ${url}`), { url });
  },
}));

vi.mock("@/lib/session/server", () => ({
  apiConnection: () => ({ baseUrl: "http://api.test", fetch: store.fetch }),
  getSession: async () => store.session,
  requireSession: async () => store.session,
  signInPath: (locale: string, next: string) => `/${locale}/sign-in?next=${encodeURIComponent(next)}`,
}));

const { startInvoicePayment } = await import("@/features/payments/actions");
const { IDLE_PAY_FORM } = await import("@/features/payments/model");
const { CrossOriginActionError } = await import("@/lib/security/server-action");

const ORIGIN = "https://www.shop.test";
const KEY = "0195c0de-0000-7000-8000-00000000abcf";
const PHONE = "0900 000 019";
const E164 = "+251900000019";
const GATEWAY = "https://checkout.example.test/pay/example-session-secret";
const SERVICE_KEY = "test-website-service-key-not-a-secret-00001";
const URN = (name: string) => `urn:home-service:problem:${name}`;
const attemptPage = `/en/account/invoices/${PAY_IDS.invoice}/payments/${PAY_IDS.attempt}`;

const values = {
  locale: "en",
  invoiceId: PAY_IDS.invoice,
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
  store.session = session;
  store.fetch.mockReset();
  store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test", "x-real-ip": "192.0.2.10" });
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe("starting a payment", () => {
  it("sends the shown amount, the number in E.164 and the page's key, then shows the waiting screen", async () => {
    store.fetch.mockImplementation(async () => json(201, { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 })());
    expect(await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form(values)))).toBe(attemptPage);
    const request = sent();
    expect(request).toMatchObject({ url: `http://api.test/api/v1/invoices/${PAY_IDS.invoice}/payment-attempts`, method: "POST" });
    expect(request.body).toEqual({ method: "fake-wallet", expectedAmount: { amount: "8370.00", currency: "ETB" }, phoneNumber: E164, acknowledgeEarlierAttemptAwaiting: false });
    expect(request.headers.get("idempotency-key")).toBe(KEY);
    expect(request.headers.get("authorization")).toBe(`Bearer ${session.accessToken}`);
    expect(request.headers.get("x-market")).toBe("ET");
  });

  it("sends the website's service key and the customer's address only when configured", async () => {
    store.fetch.mockImplementation(async () => json(201, { attempt, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form(values)));
    expect(sent().headers.has("x-service-key")).toBe(false);
    expect(sent().headers.has("x-client-ip")).toBe(false);

    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    vi.stubEnv("HOME_WEBSITE_CLIENT_IP_HEADER", "x-real-ip");
    await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form(values)));
    expect(sent(1).headers.get("x-service-key")).toBe(SERVICE_KEY);
    expect(sent(1).headers.get("x-client-ip")).toBe("192.0.2.10");
  });

  it("shows this website's waiting screen for a redirect method too, never a redirect to the gateway (CSP form-action 'self')", async () => {
    const redirectAttempt = { ...attempt, method: "fake-card", customerAction: "REDIRECT", checkoutUrl: GATEWAY, phoneNumberMasked: undefined };
    store.fetch.mockImplementation(async () => json(201, { attempt: redirectAttempt, checkoutState: "IN_PROGRESS" })());
    expect(await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form({ ...values, method: "fake-card" })))).toBe(attemptPage);
    expect(sent().body).not.toHaveProperty("phoneNumber");
  });

  it("reads the checkout again with a notice when the amount changed", async () => {
    store.fetch.mockImplementation(async () => json(409, { type: URN("payment-amount-changed") })());
    expect(await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form(values)))).toBe(`/en/account/invoices/${PAY_IDS.invoice}/pay?notice=amountChanged`);
  });

  it.each([
    ["a lost answer", connectionReset()],
    ["a server error", json(500, { type: "about:blank" })],
    ["a gateway timeout", json(504, {})],
  ])("keeps the request and its key after %s, and never says nothing happened", async (_name, answer) => {
    store.fetch.mockImplementation(async () => answer());
    const state = await startInvoicePayment(IDLE_PAY_FORM, form(values));
    expect(state).toMatchObject({ error: "unknownOutcome", locked: true, idempotencyKey: KEY });
  });

  it("keeps the key after 503 payment-gateway-unavailable, with Retry-After", async () => {
    store.fetch.mockImplementation(async () => json(503, { type: URN("payment-gateway-unavailable") }, { "retry-after": "20" })());
    const state = await startInvoicePayment(IDLE_PAY_FORM, form(values));
    expect(state).toMatchObject({ error: "gatewayUnavailable", locked: true, idempotencyKey: KEY, retryAfterSeconds: 20 });
  });

  it.each([
    ["429", json(429, { type: URN("rate-limited") }, { "retry-after": "60" })],
    ["a refused connection", connectionRefused()],
    ["403", json(403, { type: "about:blank" })],
    ["409 concurrent-change", json(409, { type: URN("concurrent-change") })],
  ])("after a lost answer, keeps the same locked request and key when the retry gets %s", async (_name, answer) => {
    store.fetch.mockImplementationOnce(async () => connectionReset()());
    const lost = await startInvoicePayment(IDLE_PAY_FORM, form(values));
    expect(lost).toMatchObject({ error: "unknownOutcome", locked: true, uncertain: true, idempotencyKey: KEY });
    store.fetch.mockImplementationOnce(async () => answer());
    const retried = await startInvoicePayment(lost, form(values));
    expect(retried).toMatchObject({ locked: true, uncertain: true, idempotencyKey: KEY });
    expect(retried.error).not.toBe("generic");
  });

  it("keeps the doubt across a post without JavaScript, through the locked form's hidden field", async () => {
    store.fetch.mockImplementation(async () => connectionRefused()());
    expect(await startInvoicePayment(IDLE_PAY_FORM, form({ ...values, uncertain: "1" }))).toMatchObject({ error: "unknownOutcome", locked: true, uncertain: true, idempotencyKey: KEY });
  });

  it("warns before a second request, then resends the same request acknowledged with the same key", async () => {
    store.fetch.mockImplementationOnce(async () => json(409, { type: URN("earlier-payment-awaiting"), earlierAttempts: [{ method: "fake-wallet", channel: "PAYMENT_LINK" }] })());
    const warned = await startInvoicePayment(IDLE_PAY_FORM, form(values));
    expect(warned).toMatchObject({ error: "earlierAwaiting", locked: true, acknowledged: true, idempotencyKey: KEY, earlierAttempts: [{ method: "fake-wallet", channel: "PAYMENT_LINK" }] });

    store.fetch.mockImplementationOnce(async () => json(201, { attempt, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startInvoicePayment(warned, form({ ...values, acknowledge: "true", idempotencyKey: warned.idempotencyKey! })));
    expect(sent(1).headers.get("idempotency-key")).toBe(KEY);
    expect(sent(1).body).toEqual({ ...sent(0).body, acknowledgeEarlierAttemptAwaiting: true });
  });

  it("shows the field to correct, with a new key, after a refused number", async () => {
    store.fetch.mockImplementation(async () => json(422, { type: URN("invalid-input"), errors: [{ pointer: "/phoneNumber", code: "phone_number_limit_reached" }] })());
    const state = await startInvoicePayment(IDLE_PAY_FORM, form(values));
    expect(state).toMatchObject({ error: "invalid", fieldErrors: { phone: "phoneLimitReached" }, locked: false });
    expect(state.idempotencyKey).not.toBe(KEY);
  });

  it("asks for a usable number before calling the API", async () => {
    const state = await startInvoicePayment(IDLE_PAY_FORM, form({ ...values, phone: "12" }));
    expect(state).toMatchObject({ error: "invalid", fieldErrors: { phone: "phoneInvalid" }, idempotencyKey: KEY });
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("refuses a form whose amount was changed, without calling the API", async () => {
    const state = await startInvoicePayment(IDLE_PAY_FORM, form({ ...values, expectedAmount: "1.00e3" }));
    expect(state.error).toBe("generic");
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("sends a signed-out customer to sign-in, back to the checkout", async () => {
    store.session = null;
    expect(await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form(values)))).toBe(`/en/sign-in?next=${encodeURIComponent(`/en/account/invoices/${PAY_IDS.invoice}/pay`)}`);
  });

  it("refuses a post from another origin", async () => {
    store.headers = new Headers({ origin: "https://evil.example.test", host: "www.shop.test" });
    await expect(startInvoicePayment(IDLE_PAY_FORM, form(values))).rejects.toBeInstanceOf(CrossOriginActionError);
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("never logs the phone number, the gateway's URL or the service key, even when the API fails", async () => {
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    const logged = spies();
    store.fetch.mockImplementationOnce(async () => json(500, { type: "about:blank", detail: `echo ${E164}` })());
    await startInvoicePayment(IDLE_PAY_FORM, form(values));
    store.fetch.mockImplementationOnce(async () => json(201, { attempt: { ...attempt, customerAction: "REDIRECT", checkoutUrl: GATEWAY }, checkoutState: "IN_PROGRESS" })());
    await redirectOf(startInvoicePayment(IDLE_PAY_FORM, form({ ...values, method: "fake-card" })));
    expect(logged.some((spy) => spy.mock.calls.length > 0)).toBe(true);
    const output = JSON.stringify(logged.map((spy) => spy.mock.calls));
    for (const secret of [E164, PHONE, "900000019", GATEWAY, "example-session-secret", SERVICE_KEY, "192.0.2.10"]) expect(output).not.toContain(secret);
  });
});
