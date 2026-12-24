import { renderToStaticMarkup } from "react-dom/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { NavigationEntry } from "@/lib/navigation/entry";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession, type DevelopmentSession } from "@/lib/session/development-session";

// The request the server modules see: next/headers and next/navigation are replaced by this fake,
// so the real gate, session reads and page guards run as they do in a request.
const request = vi.hoisted(() => ({
  host: null as string | null,
  cookies: new Map<string, string>(),
  registry: [] as NavigationEntry[],
}));

class Redirect extends Error {
  constructor(readonly url: string) {
    super(`redirect to ${url}`);
  }
}

vi.mock("next/headers", () => ({
  headers: async () => new Headers(request.host === null ? {} : { host: request.host }),
  cookies: async () => ({
    get: (name: string) => (request.cookies.has(name) ? { name, value: request.cookies.get(name)! } : undefined),
  }),
}));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw new Redirect(url);
  },
}));

vi.mock("@/lib/navigation/registry", () => ({
  get navigationRegistry() {
    return request.registry;
  },
}));

// The Markets page's data: no API configured, so the page renders its configuration state.
vi.mock("@/lib/market/server", () => ({
  apiForSelectedMarket: async () => null,
  getMarketContext: async () => ({ kind: "unconfigured" }),
}));

const markets: NavigationEntry = { id: "markets", href: "/markets", namespace: "adminMarkets", labelKey: "navigation.label", permission: null, icon: "globe" };
const guarded: NavigationEntry = { ...markets, permission: "markets.manage" };
const refunds: NavigationEntry = { id: "refunds", href: "/refunds", namespace: "adminMarkets", labelKey: "navigation.label", permission: "billing.refund", icon: "globe" };

const tester: DevelopmentSession = { kind: "development-placeholder", displayName: "Test Admin", permissions: ["billing.refund"] };

function signIn(session: DevelopmentSession = tester) {
  request.cookies.set(DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession(session));
}

/** Runs `action` and returns where it redirected to, or null if it did not redirect. */
async function redirectOf(action: () => unknown): Promise<string | null> {
  try {
    await action();
    return null;
  } catch (error) {
    if (error instanceof Redirect) return error.url;
    throw error;
  }
}

beforeEach(() => {
  // A `next dev` server started with .env.development, asked on localhost: the gate is open.
  vi.stubEnv("NODE_ENV", "development");
  vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", "enabled");
  request.host = "localhost:3001";
  request.cookies.clear();
  request.registry = [markets];
});

afterEach(() => {
  vi.unstubAllEnvs();
});

async function session() {
  return import("@/lib/session/session");
}

describe("the development sign-in gate, as requests see it", () => {
  it("is open for next dev with the flag on localhost", async () => {
    expect(await (await session()).isDevelopmentSignInAllowed()).toBe(true);
  });

  it("is shut in a production build even with the flag set", async () => {
    vi.stubEnv("NODE_ENV", "production");
    expect(await (await session()).isDevelopmentSignInAllowed()).toBe(false);
  });

  it("is shut without HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled", async () => {
    vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", undefined);
    expect(await (await session()).isDevelopmentSignInAllowed()).toBe(false);
    vi.stubEnv("HOME_ADMIN_DEVELOPMENT_SIGN_IN", "yes");
    expect(await (await session()).isDevelopmentSignInAllowed()).toBe(false);
  });

  it("is shut for a request to a network address or another host name", async () => {
    for (const host of ["192.168.1.20:3001", "admin.example.test", null]) {
      request.host = host;
      expect(await (await session()).isDevelopmentSignInAllowed(), String(host)).toBe(false);
    }
  });
});

describe("getStaffSession", () => {
  it("reads the placeholder's cookie when the gate is open", async () => {
    signIn();
    expect(await (await session()).getStaffSession()).toEqual(tester);
  });

  it("is null without a cookie, or with a malformed one", async () => {
    expect(await (await session()).getStaffSession()).toBeNull();
    request.cookies.set(DEVELOPMENT_SESSION_COOKIE, "tampered");
    expect(await (await session()).getStaffSession()).toBeNull();
  });

  it("ignores a valid cookie when the gate is shut", async () => {
    signIn();
    vi.stubEnv("NODE_ENV", "production");
    expect(await (await session()).getStaffSession()).toBeNull();
    vi.stubEnv("NODE_ENV", "development");
    request.host = "192.168.1.20:3001";
    expect(await (await session()).getStaffSession()).toBeNull();
  });
});

describe("requireStaffSession", () => {
  it("returns the session when there is one", async () => {
    signIn();
    expect(await (await session()).requireStaffSession()).toEqual(tester);
  });

  it("redirects to the sign-in page when there is none", async () => {
    const { requireStaffSession } = await session();
    expect(await redirectOf(requireStaffSession)).toBe("/sign-in");
  });
});

describe("requireNavigationAccess", () => {
  it("lets the staff member through to an entry that needs no permission or one they hold", async () => {
    request.registry = [markets, refunds];
    const { requireNavigationAccess } = await session();
    expect(await redirectOf(() => requireNavigationAccess(tester, "ET", "markets"))).toBeNull();
    expect(await redirectOf(() => requireNavigationAccess(tester, "ET", "refunds"))).toBeNull();
  });

  it("sends them to the start page when they lack the entry's permission", async () => {
    request.registry = [markets, refunds];
    const { requireNavigationAccess } = await session();
    expect(await redirectOf(() => requireNavigationAccess({ ...tester, permissions: [] }, "ET", "refunds"))).toBe("/");
  });

  it("fails loudly for an id that is not in the registry", async () => {
    const { requireNavigationAccess } = await session();
    expect(() => requireNavigationAccess(tester, "ET", "no-such-entry")).toThrow(/No navigation entry/);
  });
});

describe("pages check access themselves", () => {
  async function marketsPage() {
    return (await import("@/app/(console)/markets/page")).default;
  }

  it("Markets sends a visitor without a session to the sign-in page", async () => {
    expect(await redirectOf(await marketsPage())).toBe("/sign-in");
  });

  it("Markets sends a staff member without its permission to the start page", async () => {
    request.registry = [guarded];
    signIn();
    expect(await redirectOf(await marketsPage())).toBe("/");
  });

  it("Markets renders for a staff member who may open it", async () => {
    signIn();
    const MarketsPage = await marketsPage();
    const html = renderToStaticMarkup(await MarketsPage());
    expect(html).toContain("The API address is not configured");
  });

  it("the start page opens the first page the staff member may see, or says there is none", async () => {
    const ConsoleHome = (await import("@/app/(console)/page")).default;
    request.registry = [guarded, refunds];
    signIn();
    expect(await redirectOf(ConsoleHome)).toBe("/refunds");
    signIn({ ...tester, permissions: [] });
    const html = renderToStaticMarkup(await ConsoleHome());
    expect(html).toContain("No pages for you in this market");
  });
});
