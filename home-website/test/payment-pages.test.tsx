import { AppRouterContext, type AppRouterInstance } from "next/dist/shared/lib/app-router-context.shared-runtime";
import { isValidElement, type ReactElement, type ReactNode } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { connectionReset, json, NOW, session } from "./fixtures";
import { ethiopia } from "./market-fixtures";
import { attempt, methods, PAY_IDS } from "./payment-fixtures";

/*
 * The two waiting pages as routes, with the API faked: the payment link's attempt page
 * (app/pay/[slug]/attempts/[attemptId]/page.tsx) and the account's
 * (app/[locale]/account/invoices/[invoiceId]/payments/[attemptId]/page.tsx). What the page does
 * before and after its API call, which the view tests cannot see: the link's fingerprint check, and
 * a read that fails for a moment.
 */

const TOKEN = "pl_EXAMPLEexampleEXAMPLEexampleEXAMPLEexample0";
const OTHER_TOKEN = "pl_OTHERotherOTHERotherOTHERotherOTHERother000";
const COOKIE = "__Secure-hs-pay-link";

const store = vi.hoisted(() => ({ fetch: vi.fn<typeof fetch>(), cookies: new Map<string, string>() }));

vi.mock("next/headers", () => ({
  headers: async () => new Headers({ host: "www.shop.test" }),
  cookies: async () => ({ get: (name: string) => (store.cookies.has(name) ? { name, value: store.cookies.get(name)! } : undefined) }),
}));
vi.mock("next/navigation", async (importOriginal) => ({
  ...(await importOriginal<typeof import("next/navigation")>()),
  notFound: () => {
    throw new Error("notFound");
  },
  redirect: (url: string) => {
    throw new Error(`redirect ${url}`);
  },
}));
vi.mock("@/lib/market/server", () => ({ activeMarkets: async () => [ethiopia] }));
vi.mock("@/lib/i18n/server", () => ({ pageLocale: async () => "en" }));
vi.mock("@/features/requests/display", () => ({
  requestTime: async () => NOW,
  displayContext: async () => ({ display: { calendar: "GREGORIAN", showLocalTime: false }, timeZone: "Africa/Addis_Ababa" }),
}));
vi.mock("@/features/account/access", () => ({
  accountAccess: async () => ({ kind: "ready", session, caller: { connection: { baseUrl: "http://api.test", fetch: store.fetch }, market: "ET", accessToken: session.accessToken } }),
}));
vi.mock("@/lib/api/billing", async (importOriginal) => ({ ...(await importOriginal<typeof import("@/lib/api/billing")>()), paymentMethodsOf: async () => methods }));

const { default: LinkAttemptPage } = await import("@/app/pay/[slug]/attempts/[attemptId]/page");
const { default: AccountAttemptPage } = await import("@/app/[locale]/account/invoices/[invoiceId]/payments/[attemptId]/page");
const { tokenFingerprint } = await import("@/features/payment-link/token");
const { retryReadSeconds } = await import("@/features/payments/AttemptView");

const router = { back: () => {}, forward: () => {}, refresh: () => {}, push: () => {}, replace: () => {}, prefetch: () => {} } as unknown as AppRouterInstance;
const html = (node: ReactNode) => renderToStaticMarkup(<AppRouterContext.Provider value={router}>{node}</AppRouterContext.Provider>);
const text = (markup: string) => markup.replace(/<[^>]+>/g, " ").replace(/&#x27;/g, "'").replace(/\s+/g, " ");

const progress = { attempt, checkoutState: "IN_PROGRESS", pollAfterSeconds: 5 };

async function linkPage(query: Record<string, string>): Promise<string> {
  const page = await LinkAttemptPage({ params: Promise.resolve({ slug: "en", attemptId: PAY_IDS.attempt }), searchParams: Promise.resolve(query) } as never);
  return html(page);
}

/** The account page renders its content inside <Suspense>: render the content's own component. */
async function accountPage(): Promise<string> {
  const outer = (await AccountAttemptPage({ params: Promise.resolve({ locale: "en", invoiceId: PAY_IDS.invoice, attemptId: PAY_IDS.attempt }), searchParams: Promise.resolve({}) } as never)) as ReactElement<{ children: ReactNode }>;
  const inner = outer.props.children;
  if (!isValidElement(inner) || typeof inner.type !== "function") throw new Error("expected the page's content component");
  return html(await (inner.type as (props: unknown) => Promise<ReactNode>)(inner.props));
}

beforeEach(() => {
  store.fetch.mockReset();
  vi.stubGlobal("fetch", store.fetch);
  store.cookies = new Map([[COOKIE, TOKEN]]);
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", "http://api.test");
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("the payment link's attempt page", () => {
  it("shows the attempt when the page is for the browser's link", async () => {
    store.fetch.mockImplementation(async () => json(200, progress)());
    const shown = text(await linkPage({ link: tokenFingerprint(TOKEN) }));
    expect(shown).toContain("Check your phone and approve the payment");
    expect(store.fetch).toHaveBeenCalledTimes(1);
  });

  it("reads nothing, and says so, when the page is for another link of this browser", async () => {
    store.fetch.mockImplementation(async () => json(200, progress)());
    const shown = text(await linkPage({ link: tokenFingerprint(OTHER_TOKEN) }));
    expect(shown).toContain("This page is for a different payment link");
    expect(shown).not.toContain("Check your phone and approve the payment");
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it.each([
    ["a 503", json(503, { type: "about:blank" }, { "retry-after": "20" }), "20"],
    ["a 429", json(429, { type: "about:blank" }, { "retry-after": "30" }), "30"],
    ["a lost read", connectionReset(), "10"],
  ])("keeps the waiting screen, refreshing itself, after %s", async (_name, answer, seconds) => {
    store.fetch.mockImplementation(async () => answer());
    const markup = await linkPage({ link: tokenFingerprint(TOKEN) });
    expect(text(markup)).toContain("We couldn't check your payment just now");
    expect(markup).toContain(`<noscript><meta http-equiv="refresh" content="${seconds}"></noscript>`);
    expect(markup).toMatch(/role="status" aria-live="polite"/);
    expect(text(markup)).not.toContain("Something went wrong");
  });
});

describe("the account's attempt page", () => {
  it("shows the attempt", async () => {
    store.fetch.mockImplementation(async () => json(200, progress)());
    expect(text(await accountPage())).toContain("Check your phone and approve the payment");
  });

  it.each([
    ["a 502", json(502, {}), "10"],
    ["a 429", json(429, { type: "about:blank" }, { "retry-after": "45" }), "45"],
    ["a lost read", connectionReset(), "10"],
  ])("keeps the waiting screen, refreshing itself, after %s", async (_name, answer, seconds) => {
    store.fetch.mockImplementation(async () => answer());
    const markup = await accountPage();
    expect(text(markup)).toContain("We couldn't check your payment just now");
    expect(markup).toContain(`<noscript><meta http-equiv="refresh" content="${seconds}"></noscript>`);
    expect(markup).toMatch(/role="status" aria-live="polite"/);
  });
});

describe("how long a waiting page waits after a failed read (retryReadSeconds)", () => {
  it.each([
    [null, 10],
    [0, 5],
    [4, 5],
    [5, 5],
    [20, 20],
    [60, 60],
    [61, 60],
    [3600, 60],
  ])("Retry-After %s gives %s s", (retryAfter, seconds) => {
    expect(retryReadSeconds(retryAfter)).toBe(seconds);
  });
});
