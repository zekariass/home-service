import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { callApi } from "@/lib/api/http";
import { clientIpFrom, serviceKey, websiteServerConfigurationProblem } from "@/lib/api/service-key";
import type { CustomerSession } from "@/lib/session/cookies";

import { json, session } from "./fixtures";
import { attempt, PAY_IDS } from "./payment-fixtures";

/*
 * The billing calls (lib/api/billing.ts), the website server's credential (lib/api/service-key.ts),
 * what a problem keeps (lib/api/http.ts) and the gateway's return page for the account.
 */

const store = vi.hoisted(() => ({ session: null as CustomerSession | null, fetch: vi.fn<typeof fetch>(), headers: new Headers() }));

vi.mock("next/headers", () => ({ headers: async () => store.headers }));
vi.mock("@/lib/session/server", () => ({
  apiConnection: () => ({ baseUrl: "http://api.test", fetch: store.fetch }),
  getSession: async () => store.session,
  signInPath: (locale: string, next: string) => `/${locale}/sign-in?next=${encodeURIComponent(next)}`,
}));

const { listMyInvoices, INVOICE_STATUSES_TO_PAY } = await import("@/lib/api/billing");
const { GET: returnFromGateway } = await import("@/app/[locale]/account/invoices/[invoiceId]/payments/[attemptId]/return/route");

const caller = { connection: { baseUrl: "http://api.test", fetch: store.fetch }, market: "ET", accessToken: session.accessToken };

beforeEach(() => {
  store.session = session;
  store.fetch.mockReset();
  store.headers = new Headers();
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe("the website server's credential", () => {
  it("takes the configured key only when it is a usable header value", () => {
    expect(serviceKey({ HOME_WEBSITE_SERVICE_KEY: " test-website-service-key-not-a-secret-00001 " })).toBe("test-website-service-key-not-a-secret-00001");
    expect(serviceKey({ HOME_WEBSITE_SERVICE_KEY: "short" })).toBeNull();
    expect(serviceKey({ HOME_WEBSITE_SERVICE_KEY: "contains a space and is long enough" })).toBeNull();
    expect(serviceKey({})).toBeNull();
  });

  it("makes a production server refuse to start without a usable key or the address header, never echoing a value", () => {
    const KEY = "test-website-service-key-not-a-secret-00001";
    expect(websiteServerConfigurationProblem({})).toContain("HOME_WEBSITE_SERVICE_KEY is required");
    const unusable = websiteServerConfigurationProblem({ HOME_WEBSITE_SERVICE_KEY: "bad key value 123456", HOME_WEBSITE_CLIENT_IP_HEADER: "x-real-ip" });
    expect(unusable).toContain("not a usable key");
    expect(unusable).not.toContain("bad key value");
    expect(websiteServerConfigurationProblem({ HOME_WEBSITE_SERVICE_KEY: KEY })).toContain("HOME_WEBSITE_CLIENT_IP_HEADER is required");
    expect(websiteServerConfigurationProblem({ HOME_WEBSITE_SERVICE_KEY: KEY, HOME_WEBSITE_CLIENT_IP_HEADER: "x real ip" })).toContain("not a header name");
    expect(websiteServerConfigurationProblem({ HOME_WEBSITE_SERVICE_KEY: KEY, HOME_WEBSITE_CLIENT_IP_HEADER: "X-Real-IP" })).toBeNull();
  });

  it("reads the customer's address from the configured header only, the last entry of a list, checked as an IP address", () => {
    const env = { HOME_WEBSITE_CLIENT_IP_HEADER: "X-Forwarded-For" };
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "203.0.113.9, 192.0.2.10" }), env)).toBe("192.0.2.10");
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "2001:db8::1" }), env)).toBe("2001:db8::1");
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "192.0.2.10, not-an-address" }), env)).toBeNull();
    expect(clientIpFrom(new Headers({ "x-real-ip": "192.0.2.10" }), env)).toBeNull();
    expect(clientIpFrom(new Headers({ "x-forwarded-for": "192.0.2.10" }), {})).toBeNull();
  });
});

describe("a 409 earlier-payment-awaiting", () => {
  it("keeps each earlier attempt's method and channel, checked, and nothing else", async () => {
    store.fetch.mockImplementation(async () =>
      json(409, {
        type: "urn:home-service:problem:earlier-payment-awaiting",
        detail: "Example detail with +251900000019",
        earlierAttempts: [{ method: "fake-wallet", channel: "SIGNED_IN", phoneNumber: "+251900000019" }, { method: "BAD CODE", channel: "SIGNED_IN" }, { method: "fake-card", channel: "ELSEWHERE" }, { method: "fake-card", channel: "PAYMENT_LINK" }],
      })(),
    );
    const result = await callApi(caller.connection, { operation: "startMyPaymentAttempt", method: "POST", path: "/x", market: "ET", body: {} });
    expect(result.ok).toBe(false);
    if (result.ok) return;
    expect(result.problem.earlierAttempts).toEqual([
      { method: "fake-wallet", channel: "SIGNED_IN" },
      { method: "fake-card", channel: "PAYMENT_LINK" },
    ]);
    expect(JSON.stringify(result.problem)).not.toContain("+251900000019");
  });

  it("is not read from any other problem", async () => {
    store.fetch.mockImplementation(async () => json(409, { type: "urn:home-service:problem:payment-in-progress", earlierAttempts: [{ method: "fake-wallet", channel: "SIGNED_IN" }] })());
    const result = await callApi(caller.connection, { operation: "startMyPaymentAttempt", method: "POST", path: "/x", market: "ET", body: {} });
    expect(!result.ok && result.problem.earlierAttempts).toBeUndefined();
  });
});

describe("listing invoices", () => {
  it("asks for the statuses still to pay, one status parameter each (billing.yaml InvoiceStatusFilter)", async () => {
    store.fetch.mockImplementation(async () => json(200, { items: [] })());
    await listMyInvoices(caller, { statuses: INVOICE_STATUSES_TO_PAY, cursor: "next-page" });
    const url = new URL(String(store.fetch.mock.calls[0]![0]));
    expect(url.pathname).toBe("/api/v1/invoices");
    expect(url.searchParams.getAll("status")).toEqual(["ISSUED", "DUE", "OVERDUE", "PARTLY_PAID"]);
    expect(url.searchParams.get("cursor")).toBe("next-page");
  });
});

describe("coming back from the gateway's page", () => {
  const params = (values: { locale: string; invoiceId: string; attemptId: string }) => ({ params: Promise.resolve(values) });
  const ids = { locale: "en", invoiceId: PAY_IDS.invoice, attemptId: PAY_IDS.attempt };
  const target = `/en/account/invoices/${PAY_IDS.invoice}/payments/${PAY_IDS.attempt}`;

  it("asks for a verify call, then shows the waiting screen with 303, dropping the gateway's query", async () => {
    store.fetch.mockImplementation(async () => json(200, { attempt, checkoutState: "IN_PROGRESS" })());
    const response = await returnFromGateway(new Request(`https://www.shop.test${target}/return?tx=example-gateway-value`), params(ids));
    expect(response.status).toBe(303);
    expect(response.headers.get("location")).toBe(target);
    expect(response.headers.get("cache-control")).toContain("no-store");
    expect(response.headers.get("referrer-policy")).toBe("no-referrer");
    const [url, init] = store.fetch.mock.calls[0]!;
    expect(String(url)).toBe(`http://api.test/api/v1/payment-attempts/${PAY_IDS.attempt}/return`);
    expect(init!.method).toBe("POST");
  });

  it("shows the waiting screen even when the API did not answer", async () => {
    store.fetch.mockImplementation(async () => json(503, {})());
    const response = await returnFromGateway(new Request(`https://www.shop.test${target}/return`), params(ids));
    expect(response.headers.get("location")).toBe(target);
  });

  it("sends a signed-out customer to sign-in first, back to the waiting screen", async () => {
    store.session = null;
    const response = await returnFromGateway(new Request(`https://www.shop.test${target}/return`), params(ids));
    expect(response.headers.get("location")).toBe(`/en/sign-in?next=${encodeURIComponent(target)}`);
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("answers 404 to anything but a locale and two IDs", async () => {
    const response = await returnFromGateway(new Request("https://www.shop.test/x"), params({ ...ids, attemptId: "../../admin" }));
    expect(response.status).toBe(404);
    expect(store.fetch).not.toHaveBeenCalled();
  });
});
