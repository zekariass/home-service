import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { PERMISSIONS } from "@/features/catalogue/access";
import { MADE_VERSIONS_COOKIE, madeVersionIds } from "@/features/catalogue/made-versions";
import { planAttempt, retryOwed, type ActionOutcome, type Attempt } from "@/features/catalogue/outcome";
import { CrossOriginActionError } from "@/lib/security/server-action";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession } from "@/lib/session/development-session";

import { BASE, content, fakeFetch, FINGERPRINT, PRICE_BOOK_PATH, SERVICE_CODE, SUBMISSION_ID, V2_ID, version } from "./catalogue-fixtures";

// The request the server actions see (as in test/session.test.tsx): next/headers, next/navigation
// and next/cache are replaced by this fake, so the real session gate, context and checks run.
const request = vi.hoisted(() => ({
  /** The request headers: by default a post from the console's own page (`next dev`, no HOME_ADMIN_ORIGIN). */
  headers: {} as Record<string, string>,
  cookies: new Map<string, string>(),
  refreshed: 0,
  fetch: null as null | typeof globalThis.fetch,
  /** Whether GET /markets fails, so the screen's context is not ready (an outage). */
  marketsDown: false,
}));

class Redirect extends Error {
  constructor(readonly url: string) {
    super(`redirect to ${url}`);
  }
}

vi.mock("next/headers", () => ({
  headers: async () => new Headers(request.headers),
  cookies: async () => ({
    get: (name: string) => (request.cookies.has(name) ? { name, value: request.cookies.get(name)! } : undefined),
    set: (name: string, value: string) => {
      request.cookies.set(name, value);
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
    request.refreshed += 1;
  },
}));

vi.mock("@/lib/market/server", () => ({
  getMarketContext: async () =>
    request.marketsDown
      ? { kind: "failed", result: { ok: false, status: 503, correlationId: null } }
      : {
    kind: "loaded",
    selected: "ET",
    markets: [{ code: "ET", name: "Ethiopia", defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" }, languages: [], timeZone: "Africa/Addis_Ababa" }],
        },
}));

const actions = () => import("@/app/(console)/catalogue/actions");

const ALL = Object.values(PERMISSIONS);
const KEY = "3f1c2a9e-0000-4000-8000-000000000001";
const STAFF = "Test Maker";

function signIn(permissions: readonly string[]) {
  request.cookies.set(DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession({ kind: "development-placeholder", displayName: STAFF, permissions }));
}

function fields(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries({ market: "ET", idempotencyKey: KEY, serviceCode: SERVICE_CODE, ...values })) data.set(name, value);
  return data;
}

const versionFields = { versionId: V2_ID, lockVersion: "3" };

/** Every action, the permission it needs beyond the view permissions, and a valid form for it. */
const CASES: { name: string; needs: string; form: FormData }[] = [
  { name: "savePriceBookDraftAction", needs: PERMISSIONS.managePriceBooks, form: fields({ ...versionFields, content: JSON.stringify(content("350.00", "650.00")) }) },
  { name: "submitPriceBookVersionAction", needs: PERMISSIONS.managePriceBooks, form: fields(versionFields) },
  { name: "withdrawPriceBookVersionAction", needs: PERMISSIONS.managePriceBooks, form: fields(versionFields) },
  { name: "discardPriceBookDraftAction", needs: PERMISSIONS.managePriceBooks, form: fields(versionFields) },
  { name: "cancelPriceBookVersionAction", needs: PERMISSIONS.managePriceBooks, form: fields({ ...versionFields, reason: "Launch moved (illustrative)" }) },
  {
    name: "decidePriceBookVersionAction",
    needs: PERMISSIONS.approvePriceBooks,
    form: fields({ versionId: V2_ID, decision: "APPROVE", reviewedSubmission: SUBMISSION_ID, reviewedTestRun: FINGERPRINT }),
  },
  { name: "saveFormDraftAction", needs: PERMISSIONS.manageForms, form: fields({ ...versionFields, definition: JSON.stringify({ questions: [], ui: {} }) }) },
  { name: "publishFormVersionAction", needs: PERMISSIONS.publishForms, form: fields(versionFields) },
  { name: "discardFormDraftAction", needs: PERMISSIONS.manageForms, form: fields(versionFields) },
];

type Action = (previous: ActionOutcome, formData: FormData) => Promise<ActionOutcome>;

async function call(name: string, form: FormData): Promise<ActionOutcome | Redirect> {
  const action = (await actions())[name as keyof Awaited<ReturnType<typeof actions>>] as Action;
  try {
    return await action({ status: "idle" }, form);
  } catch (error) {
    if (error instanceof Redirect) return error;
    throw error;
  }
}

/** A fake API answering every request with `status` and `body`, recording the calls. */
function api(status: number, body: unknown) {
  const fake = fakeFetch([{ method: "POST", path: /./, status, body }, { method: "PUT", path: /./, status, body }]);
  vi.stubGlobal("fetch", fake.fetch);
  return fake.calls;
}

const made = () => madeVersionIds(request.cookies.get(MADE_VERSIONS_COOKIE), `development:${STAFF}`);

beforeEach(() => {
  vi.stubEnv("NODE_ENV", "development");
  vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", "enabled");
  vi.stubEnv("HOME_SERVICE_API_BASE_URL", BASE);
  request.headers = { host: "localhost:3001", origin: "http://localhost:3001" };
  request.cookies.clear();
  request.refreshed = 0;
  request.marketsDown = false;
});

afterEach(() => {
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

describe("Catalogue server actions", () => {
  // H-5: a post that does not come from the console's own page runs nothing, whatever the session.
  const FOREIGN: [string, Record<string, string>][] = [
    ["no Origin", { host: "localhost:3001" }],
    ['the "null" Origin', { host: "localhost:3001", origin: "null" }],
    ["another origin", { host: "localhost:3001", origin: "https://evil.test" }],
    ["another port", { host: "localhost:3001", origin: "http://localhost:3000" }],
  ];
  describe.each(FOREIGN)("with %s", (_name, values) => {
    it.each(CASES)("$name throws and calls nothing", async ({ name, form }) => {
      const calls = api(200, version());
      signIn(ALL);
      request.headers = values;
      await expect(call(name, form)).rejects.toThrow(CrossOriginActionError);
      expect(calls).toHaveLength(0);
      expect(request.refreshed).toBe(0);
    });
  });

  it.each(CASES)("$name without its permission is refused as forbidden and sends nothing", async ({ name, needs, form }) => {
    const calls = api(200, version());
    signIn(ALL.filter((code) => code !== needs));
    expect(await call(name, form)).toMatchObject({ status: "failed", kind: "forbidden" });
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name with its permission reaches the API", async ({ name, form }) => {
    const calls = api(409, { type: "urn:home-service:problem:config-version-state-conflict", status: 409 });
    signIn(ALL);
    expect(await call(name, form)).toMatchObject({ status: "failed", kind: "stateConflict" });
    expect(calls).toHaveLength(1);
  });

  it.each(CASES)("$name without a session redirects to the sign-in page", async ({ name, form }) => {
    const calls = api(200, version());
    const result = await call(name, form);
    expect(result).toBeInstanceOf(Redirect);
    expect((result as Redirect).url).toBe("/sign-in");
    expect(calls).toHaveLength(0);
  });

  it("decides only with pricing.approve-price-books and pricing.view-price-books", async () => {
    const decide = CASES.find((entry) => entry.name === "decidePriceBookVersionAction")!;
    const calls = api(200, version({ status: "PUBLISHED" }));
    signIn([PERMISSIONS.viewPriceBooks, PERMISSIONS.managePriceBooks]);
    expect(await call(decide.name, decide.form)).toMatchObject({ kind: "forbidden" });
    signIn([PERMISSIONS.approvePriceBooks]);
    expect(await call(decide.name, decide.form)).toMatchObject({ kind: "forbidden" });
    expect(calls).toHaveLength(0);
    signIn([PERMISSIONS.viewPriceBooks, PERMISSIONS.approvePriceBooks]);
    expect(await call(decide.name, decide.form)).toMatchObject({ status: "done" });
    expect(calls).toHaveLength(1);
  });

  it("refuses a form rendered for another market, sending nothing", async () => {
    const calls = api(200, version());
    signIn(ALL);
    for (const { name, form } of CASES) {
      const other = new FormData();
      for (const [field, value] of form.entries()) other.set(field, value);
      other.set("market", "UG");
      expect(await call(name, other), name).toMatchObject({ status: "failed", kind: "marketChanged", retryable: false });
      other.delete("market");
      expect(await call(name, other), name).toMatchObject({ kind: "marketChanged" });
    }
    expect(calls).toHaveLength(0);
  });

  it("remembers the version as made by this staff member after a done create, update or submit", async () => {
    signIn(ALL);
    api(201, version());
    const created = await call("savePriceBookDraftAction", fields({ versionId: "", lockVersion: "", content: JSON.stringify(content("350.00", "650.00")) }));
    expect((created as Redirect).url).toBe(`/catalogue/${SERVICE_CODE}/price-book/${V2_ID}`);
    expect(made()).toEqual([V2_ID]);

    for (const name of ["savePriceBookDraftAction", "submitPriceBookVersionAction"]) {
      request.cookies.clear();
      signIn(ALL);
      api(200, version());
      expect(await call(name, CASES.find((entry) => entry.name === name)!.form), name).toMatchObject({ status: "done" });
      expect(made(), name).toEqual([V2_ID]);
    }
  });

  it("does not remember the version after a failed attempt or another action", async () => {
    signIn(ALL);
    for (const name of ["savePriceBookDraftAction", "submitPriceBookVersionAction"]) {
      api(503, { type: "about:blank", status: 503 });
      expect(await call(name, CASES.find((entry) => entry.name === name)!.form)).toMatchObject({ status: "failed", kind: "unavailable" });
    }
    api(200, version());
    expect(await call("withdrawPriceBookVersionAction", CASES[2].form)).toMatchObject({ status: "done" });
    expect(request.cookies.has(MADE_VERSIONS_COOKIE)).toBe(false);
  });

  it("renders the page again after a done action and after the version changed under the staff member", async () => {
    signIn(ALL);
    api(200, version());
    await call("withdrawPriceBookVersionAction", CASES[2].form);
    expect(request.refreshed).toBe(1);
    for (const type of ["concurrent-change", "config-version-state-conflict"]) {
      api(409, { type: `urn:home-service:problem:${type}`, status: 409 });
      await call("withdrawPriceBookVersionAction", CASES[2].form);
    }
    expect(request.refreshed).toBe(3);
    api(503, { status: 503 });
    await call("withdrawPriceBookVersionAction", CASES[2].form);
    expect(request.refreshed).toBe(3);
  });

  it("sends the request to the market's API with the action's key", async () => {
    signIn(ALL);
    const calls = api(200, version());
    await call("withdrawPriceBookVersionAction", CASES[2].form);
    expect(calls[0]).toMatchObject({ method: "POST", headers: { "X-Market": "ET", "Idempotency-Key": KEY } });
    expect(calls[0].url).toBe(`${BASE}${PRICE_BOOK_PATH}/${V2_ID}/withdrawal`);
  });

  it("keeps an owed retry owed when the console itself cannot reach the API", async () => {
    const decide = CASES.find((entry) => entry.name === "decidePriceBookVersionAction")!;
    const stored: Attempt = { key: KEY, fields: [...decide.form.entries()].filter(([name]) => name !== "idempotencyKey") as [string, string][] };
    const replay = () => {
      const data = new FormData();
      for (const [name, value] of stored.fields) data.set(name, value);
      data.set("idempotencyKey", stored.key);
      return data;
    };
    signIn(ALL);
    // The approval gets a 503: its outcome is unknown, so the form freezes.
    const calls = api(503, { type: "about:blank", status: 503 });
    const first = (await call(decide.name, replay())) as ActionOutcome;
    expect(retryOwed(stored, first)).toBe(true);
    // The retry meets an outage before the API: the console refuses it itself, as unavailable.
    request.marketsDown = true;
    const second = (await call(decide.name, replay())) as ActionOutcome;
    expect(second).toMatchObject({ status: "failed", kind: "unavailable", retryable: true, attempt: KEY });
    expect(calls).toHaveLength(1);
    // Still owed: the next try repeats the stored APPROVE with the same key, not the edited REJECT.
    const edited: Attempt["fields"] = stored.fields.map(([name, value]) => [name, name === "decision" ? "REJECT" : value]);
    expect(planAttempt(stored, second, edited, () => "new-key-0000000000000002")).toBe(stored);
  });

  it("names no attempt in a refusal that is final", async () => {
    signIn(ALL.filter((code) => code !== PERMISSIONS.managePriceBooks));
    api(200, version());
    expect(await call("withdrawPriceBookVersionAction", CASES[2].form)).toMatchObject({ kind: "forbidden", attempt: null, retryable: false });
  });
});
