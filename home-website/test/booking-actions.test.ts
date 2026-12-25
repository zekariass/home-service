import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { CustomerSession } from "@/lib/session/cookies";

import { acceptance, completedVisit, IDS, offer, requestUnderReview } from "./booking-fixtures";
import { json, session } from "./fixtures";

/*
 * The request, offer and visit actions with the API faked: what they send, what they answer and
 * where they redirect. `redirect` throws, as Next.js's does.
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

const { acceptOffer, rejectOffer, replyToClarification, withdrawRequest } = await import("@/features/requests/actions");
const { confirmVisitCompletion, rateVisit } = await import("@/features/orders/actions");
const { IDLE_ACCEPT_FORM, IDLE_BOOKING_FORM } = await import("@/features/requests/outcome");
const { IDLE_RATING_FORM } = await import("@/features/orders/rating");
const { CrossOriginActionError } = await import("@/lib/security/server-action");

const ORIGIN = "https://www.shop.test";
const KEY = "0195c0de-0000-7000-8000-00000000abcf";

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

function sent(index = 0) {
  const [url, init] = store.fetch.mock.calls[index]!;
  const headers = new Headers(init!.headers);
  return { url: String(url), method: init!.method, headers, body: init!.body === undefined ? undefined : JSON.parse(String(init!.body)) };
}

beforeEach(() => {
  store.session = session;
  store.fetch.mockReset();
  store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test" });
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.restoreAllMocks();
});

describe("accepting an offer", () => {
  const values = { locale: "en", offerId: IDS.offer, offerVersion: "2" };

  it("sends the version shown, with the session's token and market, and no Idempotency-Key (natural idempotency)", async () => {
    store.fetch.mockImplementation(async () => json(201, acceptance)());
    const state = await acceptOffer(IDLE_ACCEPT_FORM, form(values));
    expect(state.acceptance).toEqual(acceptance);
    const request = sent();
    expect(request).toMatchObject({ url: `http://api.test/api/v1/offers/${IDS.offer}/acceptance`, method: "POST" });
    expect(request.body).toEqual({ offerVersion: 2 });
    expect(request.headers.get("authorization")).toBe(`Bearer ${session.accessToken}`);
    expect(request.headers.get("x-market")).toBe("ET");
    expect(request.headers.has("idempotency-key")).toBe(false);
  });

  it("shows the same acceptance when it was already accepted (200)", async () => {
    store.fetch.mockImplementation(async () => json(200, acceptance)());
    expect((await acceptOffer(IDLE_ACCEPT_FORM, form(values))).acceptance?.agreement.reference).toBe("OR-EXAMPLE1");
  });

  it.each([
    ["a version that can no longer be accepted", 409, "urn:home-service:problem:booking-state-conflict", {}, "stateChanged", null],
    ["a staff change racing it", 409, "urn:home-service:problem:concurrent-change", {}, "concurrentChange", null],
    ["a market not ready for acceptances", 503, "urn:home-service:problem:booking-unavailable", { "retry-after": "120" }, "unavailable", 2],
  ])("tells the customer about %s", async (_name, status, type, headers, error, minutes) => {
    store.fetch.mockImplementation(async () => json(status, { type, status }, headers)());
    expect(await acceptOffer(IDLE_ACCEPT_FORM, form(values))).toMatchObject({ error, minutes, acceptance: null, reference: "0b7c2d3e-example-correlation" });
  });

  it("calls nothing for a version or an ID that is not one", async () => {
    expect((await acceptOffer(IDLE_ACCEPT_FORM, form({ ...values, offerVersion: "0" }))).error).toBe("generic");
    expect((await acceptOffer(IDLE_ACCEPT_FORM, form({ ...values, offerId: "../admin" }))).error).toBe("generic");
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("refuses a post from another origin before calling booking", async () => {
    store.headers = new Headers({ origin: "https://evil.test", host: "www.shop.test" });
    await expect(acceptOffer(IDLE_ACCEPT_FORM, form(values))).rejects.toBeInstanceOf(CrossOriginActionError);
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("sends to sign-in when the session has ended", async () => {
    store.session = null;
    expect(await redirectOf(acceptOffer(IDLE_ACCEPT_FORM, form(values)))).toBe(`/en/sign-in?next=${encodeURIComponent(`/en/account/offers/${IDS.offer}`)}`);
  });
});

describe("rejecting an offer", () => {
  it("sends the version and the reason, then shows the offer with a confirmation", async () => {
    store.fetch.mockImplementation(async () => json(200, offer)());
    const url = await redirectOf(rejectOffer(IDLE_BOOKING_FORM, form({ locale: "am", offerId: IDS.offer, offerVersion: "2", reason: " The time does not suit us. " })));
    expect(url).toBe(`/am/account/offers/${IDS.offer}?status=rejected`);
    expect(sent()).toMatchObject({ url: `http://api.test/api/v1/offers/${IDS.offer}/rejection`, body: { offerVersion: 2, reason: "The time does not suit us." } });
  });

  it("leaves out an empty reason, and refuses a NUL without calling booking", async () => {
    store.fetch.mockImplementation(async () => json(200, offer)());
    await redirectOf(rejectOffer(IDLE_BOOKING_FORM, form({ locale: "en", offerId: IDS.offer, offerVersion: "2", reason: "" })));
    expect(sent().body).toEqual({ offerVersion: 2 });
    store.fetch.mockClear();
    expect(await rejectOffer(IDLE_BOOKING_FORM, form({ locale: "en", offerId: IDS.offer, offerVersion: "2", reason: "x\u0000" }))).toMatchObject({ error: "invalid", fieldError: "invalid", text: "x\u0000" });
    expect(store.fetch).not.toHaveBeenCalled();
  });
});

describe("withdrawing a request and answering a clarification", () => {
  it("withdraws with the lock version read and the optional reason", async () => {
    store.fetch.mockImplementation(async () => json(200, { ...requestUnderReview, status: "WITHDRAWN" })());
    const url = await redirectOf(withdrawRequest(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "2", reason: "No longer needed." })));
    expect(url).toBe(`/en/account/requests/${IDS.request}?status=withdrawn`);
    expect(sent()).toMatchObject({ url: `http://api.test/api/v1/requests/${IDS.request}/withdrawal`, method: "POST", body: { lockVersion: 2, reason: "No longer needed." } });
  });

  it("shows a change made meanwhile and keeps what the customer typed", async () => {
    store.fetch.mockImplementation(async () => json(409, { type: "urn:home-service:problem:concurrent-change", status: 409 })());
    expect(await withdrawRequest(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "2", reason: "Example" }))).toMatchObject({ error: "concurrentChange", text: "Example" });
  });

  it("sends the reply, and needs one", async () => {
    store.fetch.mockImplementation(async () => json(200, requestUnderReview)());
    expect(await replyToClarification(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "3", message: "  " }))).toMatchObject({ fieldError: "required" });
    expect(store.fetch).not.toHaveBeenCalled();
    const url = await redirectOf(replyToClarification(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "3", message: "Two bathrooms." })));
    expect(url).toBe(`/en/account/requests/${IDS.request}?status=replied`);
    expect(sent()).toMatchObject({ url: `http://api.test/api/v1/requests/${IDS.request}/clarification-response`, body: { lockVersion: 3, message: "Two bathrooms." } });
  });
});

describe("visits", () => {
  it("confirms the completion with an empty post", async () => {
    store.fetch.mockImplementation(async () => json(200, completedVisit)());
    const url = await redirectOf(confirmVisitCompletion(IDLE_BOOKING_FORM, form({ locale: "en", occurrenceId: IDS.pastVisit })));
    expect(url).toBe(`/en/account/visits/${IDS.pastVisit}?status=confirmed`);
    expect(sent()).toMatchObject({ url: `http://api.test/api/v1/visits/${IDS.pastVisit}/completion-confirmation`, method: "POST" });
  });

  it("rates with the page's Idempotency-Key, only the visit's aspects, and never logs the feedback", async () => {
    const logged = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => {}));
    store.fetch.mockImplementationOnce(async () => json(200, completedVisit)()).mockImplementationOnce(async () => json(201, { id: KEY, occurrenceId: IDS.pastVisit, overall: 5, aspects: [], submittedAt: completedVisit.completedAt })());
    const url = await redirectOf(
      rateVisit(IDLE_RATING_FORM, form({ locale: "en", occurrenceId: IDS.pastVisit, idempotencyKey: KEY, overall: "5", "aspect.quality": "4", "aspect.injected": "1", feedback: "Example private feedback" })),
    );
    expect(url).toBe(`/en/account/visits/${IDS.pastVisit}?status=rated`);
    expect(sent(0)).toMatchObject({ url: `http://api.test/api/v1/visits/${IDS.pastVisit}`, method: "GET" });
    const rating = sent(1);
    expect(rating).toMatchObject({ url: `http://api.test/api/v1/visits/${IDS.pastVisit}/rating`, method: "POST", body: { overall: 5, aspects: [{ code: "quality", score: 4 }], feedback: "Example private feedback" } });
    expect(rating.headers.get("idempotency-key")).toBe(KEY);
    for (const spy of logged) expect(JSON.stringify(spy.mock.calls)).not.toContain("Example private feedback");
  });

  it("asks for an overall score without calling the rating", async () => {
    store.fetch.mockImplementationOnce(async () => json(200, completedVisit)());
    expect(await rateVisit(IDLE_RATING_FORM, form({ locale: "en", occurrenceId: IDS.pastVisit, idempotencyKey: KEY }))).toMatchObject({ error: "invalid", fieldErrors: { overall: "overallRequired" }, idempotencyKey: KEY });
    expect(store.fetch).toHaveBeenCalledTimes(1);
  });

  it("refuses a missing or malformed key", async () => {
    expect((await rateVisit(IDLE_RATING_FORM, form({ locale: "en", occurrenceId: IDS.pastVisit, idempotencyKey: "short", overall: "5" }))).error).toBe("generic");
    expect(store.fetch).not.toHaveBeenCalled();
  });
});

describe("no personal text reaches a log", () => {
  const SECRET = "Example private text 0911";
  const spies = () => (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => {}));
  const expectNotLogged = (logged: ReturnType<typeof spies>) => {
    for (const spy of logged) expect(JSON.stringify(spy.mock.calls)).not.toContain(SECRET);
  };

  it.each([
    ["a reply", () => replyToClarification(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "3", message: SECRET }))],
    ["a withdrawal reason", () => withdrawRequest(IDLE_BOOKING_FORM, form({ locale: "en", requestId: IDS.request, lockVersion: "2", reason: SECRET }))],
    ["a rejection reason", () => rejectOffer(IDLE_BOOKING_FORM, form({ locale: "en", offerId: IDS.offer, offerVersion: "2", reason: SECRET }))],
  ])("%s, whether the API answers or fails", async (_name, run) => {
    const logged = spies();
    for (const answer of [json(500, { status: 500 }), json(409, { type: "urn:home-service:problem:booking-state-conflict", status: 409 })]) {
      store.fetch.mockReset();
      store.fetch.mockImplementation(async () => answer());
      const state = await run();
      expect(state).toMatchObject({ text: SECRET });
    }
    store.fetch.mockReset();
    store.fetch.mockImplementation(async () => {
      throw Object.assign(new TypeError("fetch failed"), { cause: Object.assign(new Error("other side closed"), { code: "UND_ERR_SOCKET" }) });
    });
    expect((await run()).error).toBe("unknownOutcome");
    expect(logged.some((spy) => spy.mock.calls.length > 0)).toBe(true);
    expectNotLogged(logged);
  });

  it("rating feedback, when the rating is refused or fails", async () => {
    const logged = spies();
    for (const answer of [json(422, { type: "urn:home-service:problem:idempotency-key-reused", status: 422 }), json(502, { status: 502 })]) {
      store.fetch.mockReset();
      store.fetch.mockImplementationOnce(async () => json(200, completedVisit)()).mockImplementationOnce(async () => answer());
      const state = await rateVisit(IDLE_RATING_FORM, form({ locale: "en", occurrenceId: IDS.pastVisit, idempotencyKey: KEY, overall: "4", feedback: SECRET }));
      expect(state.inputs.feedback).toBe(SECRET);
    }
    expect(logged.some((spy) => spy.mock.calls.length > 0)).toBe(true);
    expectNotLogged(logged);
  });
});
