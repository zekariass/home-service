import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { PERMISSIONS } from "@/features/contacts/access";
import type { ActionOutcome } from "@/features/contacts/outcome";
import { CrossOriginActionError } from "@/lib/security/server-action";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession } from "@/lib/session/development-session";

import { contact, REQUEST_ID, STAFF_ID, task, TASK_ID } from "./contacts-fixtures";
import { BASE, fakeFetch, form } from "./requests-fixtures";

// The request the server actions see (as in test/requests-actions.test.ts): next/headers,
// next/navigation and next/cache are replaced by this fake, so the real session gate, context and
// checks run.
const incoming = vi.hoisted(() => ({
  headers: {} as Record<string, string>,
  cookies: new Map<string, string>(),
  refreshed: 0,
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
  getMarketContext: async () => ({
    kind: "loaded",
    selected: "ET",
    markets: [{ code: "ET", name: "Ethiopia", defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" }, languages: [], timeZone: "Africa/Addis_Ababa" }],
  }),
}));

const actions = () => import("@/app/(console)/follow-up-tasks/actions");

const KEY = "6f1c2a9e-0b7d-4c3e-9a51-2f8e7d6c5b4a";
const ALL = Object.values(PERMISSIONS);
const NOTE = { recordType: "booking.request", recordId: REQUEST_ID, channel: "NOTE", summary: "Internal note (test)", occurredAt: "2027-01-09T01:00", idempotencyKey: KEY };

const CASES: { name: string; form: () => FormData; call: string }[] = [
  { name: "logContactAction", form: () => form(NOTE), call: "POST /api/v1/admin/contacts" },
  { name: "completeTaskAction", form: () => form({ taskId: TASK_ID, lockVersion: "3" }), call: `POST /api/v1/admin/follow-up-tasks/${TASK_ID}/completion` },
  { name: "reassignTaskAction", form: () => form({ taskId: TASK_ID, lockVersion: "3", ownerId: STAFF_ID }), call: `POST /api/v1/admin/follow-up-tasks/${TASK_ID}/owner` },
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

function api(status: number, body: unknown) {
  const fake = fakeFetch([{ method: "POST", path: /./, status, body }]);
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
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllEnvs();
  vi.unstubAllGlobals();
});

describe("Contact and task server actions", () => {
  it.each(CASES)("$name from another origin throws and calls nothing", async ({ name, form: data }) => {
    const calls = api(200, task());
    signIn(ALL);
    incoming.headers = { host: "localhost:3001", origin: "https://evil.test" };
    await expect(call(name, data())).rejects.toThrow(CrossOriginActionError);
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name without communications.record-contacts is refused and sends nothing", async ({ name, form: data }) => {
    const calls = api(200, task());
    signIn(ALL.filter((code) => code !== PERMISSIONS.recordContacts));
    expect(await call(name, data())).toMatchObject({ status: "failed", kind: "forbidden" });
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name without communications.view-contacts is refused, even with record-contacts", async ({ name, form: data }) => {
    const calls = api(200, task());
    signIn(ALL.filter((code) => code !== PERMISSIONS.viewContacts));
    expect(await call(name, data())).toMatchObject({ status: "failed", kind: "forbidden" });
    expect(calls).toHaveLength(0);
  });

  it.each(CASES)("$name with its permissions calls its operation in the market", async ({ name, form: data, call: expected }) => {
    const calls = api(200, name === "logContactAction" ? contact() : task());
    signIn(ALL);
    vi.useFakeTimers({ toFake: ["Date"] });
    vi.setSystemTime(Date.parse("2027-01-08T22:30:00Z"));
    expect(await call(name, data())).toMatchObject({ status: "done" });
    expect(`${calls[0]!.method} ${new URL(calls[0]!.url).pathname}`).toBe(expected);
    expect(calls[0]!.headers["X-Market"]).toBe("ET");
    expect(incoming.refreshed).toBe(1);
  });

  it.each(CASES)("$name without a session redirects to the sign-in page", async ({ name, form: data }) => {
    const calls = api(200, task());
    expect(await call(name, data())).toBeInstanceOf(Redirect);
    expect(calls).toHaveLength(0);
  });

  it("refuses a form rendered for another market", async () => {
    const calls = api(200, task());
    signIn(ALL);
    for (const { name, form: data } of CASES) {
      const other = data();
      other.set("market", "UG");
      expect(await call(name, other), name).toMatchObject({ status: "failed", kind: "marketChanged" });
    }
    expect(calls).toHaveLength(0);
  });

  it("fills in 'tomorrow at 09:00' in the market's time zone when the contact is logged", async () => {
    const calls = api(201, contact());
    signIn(ALL);
    vi.useFakeTimers({ toFake: ["Date"] });
    // 22:30 UTC on 8 January is already 9 January in Addis Ababa: tomorrow there is 10 January.
    vi.setSystemTime(Date.parse("2027-01-08T22:30:00Z"));
    expect(await call("logContactAction", form({ ...NOTE, followUp: "tomorrow", nextAction: "Call back (test)" }))).toMatchObject({ status: "done" });
    expect(calls[0]!.headers["Idempotency-Key"]).toBe(KEY);
    expect(calls[0]!.body).toMatchObject({ followUp: { nextAction: "Call back (test)", dueAt: "2027-01-10T06:00:00Z" } });
  });

  it("renders the page again after a task conflict, not after a refusal the staff member can correct", async () => {
    signIn(ALL);
    api(409, { type: "urn:home-service:problem:follow-up-task-state-conflict", status: 409 });
    expect(await call("completeTaskAction", form({ taskId: TASK_ID, lockVersion: "3" }))).toMatchObject({ kind: "taskStateConflict" });
    expect(incoming.refreshed).toBe(1);
    api(422, { type: "urn:home-service:problem:invalid-input", status: 422, errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] });
    expect(await call("reassignTaskAction", form({ taskId: TASK_ID, lockVersion: "3", ownerId: STAFF_ID }))).toMatchObject({ kind: "invalidInput", errors: [{ pointer: "/ownerId", code: "owner_not_eligible" }] });
    expect(incoming.refreshed).toBe(1);
  });
});
