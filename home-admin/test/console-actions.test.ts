import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { LOCALE_COOKIE } from "@/lib/i18n/locale";
import { MARKET_COOKIE } from "@/lib/market/selection";
import { CrossOriginActionError } from "@/lib/security/server-action";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession } from "@/lib/session/development-session";

// The request the shell's server actions (app/actions.ts) see: next/headers and next/navigation
// are replaced by this fake, so the real same-origin check, session gate and cookie writes run.
const request = vi.hoisted(() => ({
  headers: {} as Record<string, string>,
  cookies: new Map<string, string>(),
  marketsRead: 0,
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
    delete: (name: string) => {
      request.cookies.delete(name);
    },
  }),
}));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw new Redirect(url);
  },
}));

vi.mock("@/lib/market/server", () => ({
  getMarketContext: async () => {
    request.marketsRead += 1;
    return {
      kind: "loaded",
      selected: "ET",
      markets: [
        { code: "ET", name: "Ethiopia", defaultCurrency: { code: "ETB", exponent: 2, name: "Ethiopian Birr" }, languages: [], timeZone: "Africa/Addis_Ababa" },
        { code: "UG", name: "Uganda", defaultCurrency: { code: "UGX", exponent: 0, name: "Ugandan Shilling" }, languages: [], timeZone: "Africa/Kampala" },
      ],
    };
  },
}));

const actions = () => import("@/app/actions");

const OWN = { host: "localhost:3001", origin: "http://localhost:3001" };
const SESSION = encodeDevelopmentSession({ kind: "development-placeholder", displayName: "Test Operator", permissions: ["markets.view"] });

function form(values: Record<string, string>): FormData {
  const data = new FormData();
  for (const [name, value] of Object.entries(values)) data.set(name, value);
  return data;
}

/** Runs `action`; a redirect is its result. */
async function run(action: () => Promise<unknown>): Promise<unknown> {
  try {
    return await action();
  } catch (error) {
    if (error instanceof Redirect) return error;
    throw error;
  }
}

/** Every action of app/actions.ts, called with a valid form. */
const CASES: { name: string; call: (shell: Awaited<ReturnType<typeof actions>>) => Promise<unknown> }[] = [
  { name: "selectMarket", call: (shell) => shell.selectMarket(form({ market: "UG" })) },
  { name: "selectLocale", call: (shell) => shell.selectLocale(form({ locale: "am" })) },
  { name: "signInForDevelopment", call: (shell) => shell.signInForDevelopment({ error: null }, form({ displayName: "Test Operator", permissions: "markets.view" })) },
  { name: "signOut", call: (shell) => shell.signOut() },
];

/** The cookies as an action from the console's own page leaves them, to compare a refused one with. */
const SIGNED_IN = () => new Map([[DEVELOPMENT_SESSION_COOKIE, SESSION]]);

beforeEach(() => {
  vi.stubEnv("NODE_ENV", "development");
  vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", "enabled");
  request.headers = OWN;
  request.cookies = SIGNED_IN();
  request.marketsRead = 0;
});

afterEach(() => {
  vi.unstubAllEnvs();
});

describe("The shell's server actions", () => {
  it("run for a post from the console's own page", async () => {
    const shell = await actions();
    await run(() => shell.selectLocale(form({ locale: "am" })));
    expect(request.cookies.get(LOCALE_COOKIE)).toBe("am");
    await run(() => shell.selectMarket(form({ market: "UG" })));
    expect(request.cookies.get(MARKET_COOKIE)).toBe("UG");
    expect(await run(() => shell.signOut())).toMatchObject({ url: "/sign-in" });
    expect(request.cookies.has(DEVELOPMENT_SESSION_COOKIE)).toBe(false);
  });

  it("run for a post from the configured HOME_ADMIN_ORIGIN", async () => {
    vi.stubEnv("HOME_ADMIN_ORIGIN", "https://admin.ops.test");
    request.headers = { host: "admin.ops.test", origin: "https://admin.ops.test" };
    await run(async () => (await actions()).selectLocale(form({ locale: "am" })));
    expect(request.cookies.get(LOCALE_COOKIE)).toBe("am");
  });

  describe.each([
    ["no Origin", { host: "localhost:3001" }],
    ['the "null" Origin', { host: "localhost:3001", origin: "null" }],
    ["another origin", { host: "localhost:3001", origin: "https://evil.test" }],
    ["another port", { host: "localhost:3001", origin: "http://localhost:3000" }],
  ])("with %s", (_name, values) => {
    it.each(CASES)("$name throws and changes nothing", async ({ call }) => {
      request.headers = values;
      const shell = await actions();
      await expect(call(shell)).rejects.toThrow(CrossOriginActionError);
      expect(request.cookies).toEqual(SIGNED_IN());
      expect(request.marketsRead).toBe(0);
    });
  });

  it("refuse even the console's own page when a production server has no HOME_ADMIN_ORIGIN", async () => {
    vi.stubEnv("NODE_ENV", "production");
    const shell = await actions();
    await expect(shell.selectLocale(form({ locale: "am" }))).rejects.toThrow(CrossOriginActionError);
    expect(request.cookies.has(LOCALE_COOKIE)).toBe(false);
  });
});
