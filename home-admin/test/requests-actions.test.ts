import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { PERMISSIONS } from "@/features/requests/access";
import type { ActionOutcome } from "@/features/requests/outcome";
import { CrossOriginActionError } from "@/lib/security/server-action";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession } from "@/lib/session/development-session";

import { BASE, BUILDER, fakeFetch, form, OFFER_ID, OFFER_PATH, offer, request as requestFixture, REQUEST_ID, REQUEST_PATH } from "./requests-fixtures";

// The request the server actions see (as in test/catalogue-actions.test.ts): next/headers,
// next/navigation and next/cache are replaced by this fake, so the real session gate, context and
// checks run.
const incoming = vi.hoisted(() => ({
  /** The request headers: by default a post from the console's own page (`next dev`, no HOME_ADMIN_ORIGIN). */
  headers: {} as Record<string, string>,
  cookies: new Map<string, string>(),
  refreshed: 0,
  marketsDown: false,
}));

class Redirect extends Error {
  constructor(readonly url: string) {
    super(`redirect to ${url}`);
  }
}

vi.mock("next/headers", () => ({
  headers: async () => new Headers(incoming.headers),
  cookies: async () => ({
    get: (name: string) => (incoming.cookies.has(name) ? { name, value: incoming.cookies.get(name)! } : undefined),
    set: (name: string, value: string) => {
      incoming.cookies.set(name, value);
    },
  }),
}));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw new Redirect(url);
  },
}));

vi.mock("next/cache", () => ({
  refresh: () => {
    incoming.refreshed += 1;
  },
}));

vi.mock("@/lib/market/server", () => ({
  getMarketContext: async () =>
    incoming.marketsDown
      ? { kind: "failed", result: { ok: false, status: 503, correlationId: null } }
      : {
          kind: "loaded",
          selected: "ET",
          markets: [{ code: "ET", name: "Ethiopia", defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" }, languages: [], timeZone: "Africa/Addis_Ababa" }],
        },
}));

const actions = () => import("@/app/(console)/requests/actions");

const ALL = Object.values(PERMISSIONS);
const lock = { requestId: REQUEST_ID, lockVersion: "4" };
const offerLock = { requestId: REQUEST_ID, offerId: OFFER_ID, lockVersion: "7", offerVersion: "1" };

/** Every action, the permission it needs beyond booking.view-requests, a valid form and the call it makes. */
const CASES: { name: string; needs: string; form: () => FormData; call: string }[] = [
  { name: "startReviewAction", needs: PERMISSIONS.manageRequests, form: () => form(lock), call: `POST ${REQUEST_PATH}/review` },
  { name: "requestClarificationAction", needs: PERMISSIONS.manageRequests, form: () => form({ ...lock, message: "Which floor? (test)" }), call: `POST ${REQUEST_PATH}/clarification-request` },
  { name: "declineRequestAction", needs: PERMISSIONS.manageRequests, form: () => form({ ...lock, reason: "Outside coverage (test)" }), call: `POST ${REQUEST_PATH}/decline` },
  { name: "createOfferAction", needs: PERMISSIONS.manageOffers, form: () => form({ ...BUILDER, requestId: REQUEST_ID }), call: `POST ${REQUEST_PATH}/offers` },
  { name: "updateOfferDraftAction", needs: PERMISSIONS.manageOffers, form: () => form({ ...BUILDER, ...offerLock }), call: `PUT ${OFFER_PATH}/draft` },
  { name: "reviseOfferAction", needs: PERMISSIONS.manageOffers, form: () => form({ requestId: REQUEST_ID, offerId: OFFER_ID, lockVersion: "7" }), call: `POST ${OFFER_PATH}/revisions` },
  { name: "sendOfferAction", needs: PERMISSIONS.manageOffers, form: () => form(offerLock), call: `POST ${OFFER_PATH}/sending` },
  { name: "withdrawOfferAction", needs: PERMISSIONS.manageOffers, form: () => form({ ...offerLock, which: "sent", reason: "Duplicate (test)" }), call: `POST ${OFFER_PATH}/withdrawal` },
];

function signIn(permissions: readonly string[]) {
  incoming.cookies.set(DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession({ kind: "development-placeholder", displayName: "Test Operator", permissions }));
}

type Action = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

async function call(name: string, data: FormData): Promise<ActionOutcome | Redirect> {
  const action = (await actions())[name as keyof Awaited<ReturnType<typeof actions>>] as Action;
  try {
    return await action({ status: "idle" }, data);
  } catch (error) {
    if (error instanceof Redirect) return error;
    throw error;
  }
}

/** A fake API answering every state change with `status` and `body`, recording the calls. */
function api(status: number, body: unknown) {
  const fake = fakeFetch([
    { method: "POST", path: /./, status, body },
    { method: "PUT", path: /./, status, body },
  ]);
  vi.stubGlobal("fetch", fake.fetch);
  return fake.calls;
}

beforeEach(() => {
  vi.stubEnv("NODE_ENV", "development");
  vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", "enabled");
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", BASE);
  incoming.headers = { host: "localhost:3001", origin: "http://localhost:3001" };
  incoming.cookies.clear();
  incoming.refreshed = 0;
  incoming.marketsDown = false;
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

describe("Request and offer server actions", () => {
  // H-5: a post that does not come from the console's own page runs nothing, whatever the session.
  const FOREIGN: [string, Record<string, string>][] = [
    ["no Origin", { host: "localhost:3001" }],
    ['the "null" Origin', { host: "localhost:3001", origin: "null" }],
    ["another origin", { host: "localhost:3001", origin: "https://evil.test" }],
    ["another port", { host: "localhost:3001", origin: "http://localhost:3000" }],
  ];
  describe.each(FOREIGN)("with %s", (_name, values) => {
    it.each(CASES)("$name throws and calls nothing", async ({ name, form: data }) => {
      const calls = api(200, requestFixture());
      signIn(ALL);
      incoming.headers = values;
      await expect(call(name, data())).rejects.toThrow(CrossOriginActionError);
      expect(calls).toHaveLength(0);
      expect(incoming.refreshed).toBe(0);
    });
  });

  it.each(CASES)("$name without its permission is refused as forbidden and sends nothing", async ({ name, needs, form: data }) => {
    const calls = api(200, requestFixture());
    signIn(ALL.filter((code) => code !== needs));
    expect(await call(name, data())).toMatchObject({ status: "failed", kind: "forbidden" });
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name without booking.view-requests is refused, even with its manage permission", async ({ name, form: data }) => {
    const calls = api(200, requestFixture());
    signIn(ALL.filter((code) => code !== PERMISSIONS.viewRequests));
    expect(await call(name, data())).toMatchObject({ status: "failed", kind: "forbidden" });
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name with its permission calls its operation in the market", async ({ name, form: data, call: expected }) => {
    const calls = api(200, name.includes("Offer") ? offer() : requestFixture());
    signIn(ALL);
    expect(await call(name, data())).toMatchObject({ status: "done" });
    expect(calls).toHaveLength(1);
    expect(`${calls[0]!.method} ${new URL(calls[0]!.url).pathname}`).toBe(expected);
    expect(calls[0]!.headers["X-Market"]).toBe("ET");
    expect(incoming.refreshed).toBe(1);
  });

  it.each(CASES)("$name without a session redirects to the sign-in page", async ({ name, form: data }) => {
    const calls = api(200, requestFixture());
    const result = await call(name, data());
    expect(result).toBeInstanceOf(Redirect);
    expect((result as Redirect).url).toBe("/sign-in");
    expect(calls).toHaveLength(0);
  });

  it("refuses a form rendered for another market, sending nothing", async () => {
    const calls = api(200, requestFixture());
    signIn(ALL);
    for (const { name, form: data } of CASES) {
      const other = data();
      other.set("market", "UG");
      expect(await call(name, other), name).toMatchObject({ status: "failed", kind: "marketChanged" });
      other.delete("market");
      expect(await call(name, other), name).toMatchObject({ kind: "marketChanged" });
    }
    expect(calls).toHaveLength(0);
  });

  it("refuses as unavailable when the markets cannot be read", async () => {
    const calls = api(200, requestFixture());
    signIn(ALL);
    incoming.marketsDown = true;
    expect(await call("startReviewAction", form(lock))).toMatchObject({ status: "failed", kind: "unavailable" });
    expect(calls).toHaveLength(0);
  });

  it("renders the page again after a conflict, not after a refusal it can correct", async () => {
    signIn(ALL);
    for (const type of ["concurrent-change", "booking-state-conflict"]) {
      api(409, { type: `urn:home-service:problem:${type}`, status: 409 });
      await call("sendOfferAction", form(offerLock));
    }
    expect(incoming.refreshed).toBe(2);
    api(422, { type: "urn:home-service:problem:invalid-input", status: 422, errors: [{ pointer: "/schedule/startTime", code: "too_soon" }] });
    expect(await call("updateOfferDraftAction", form({ ...BUILDER, ...offerLock }))).toMatchObject({ kind: "invalidInput", errors: [{ pointer: "/schedule/startTime", code: "too_soon" }] });
    api(503, { type: "urn:home-service:problem:booking-unavailable", status: 503 });
    expect(await call("createOfferAction", form({ ...BUILDER, requestId: REQUEST_ID }))).toMatchObject({ kind: "notReady" });
    expect(incoming.refreshed).toBe(2);
  });

  it("sends nothing for a form the console refuses itself", async () => {
    const calls = api(200, requestFixture());
    signIn(ALL);
    expect(await call("declineRequestAction", form(lock))).toMatchObject({ kind: "invalidForm", errors: [{ pointer: "/reason", code: "required" }] });
    expect(calls).toHaveLength(0);
    expect(incoming.refreshed).toBe(0);
  });
});
