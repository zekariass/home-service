import { format } from "node:util";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import type { CustomerCaller } from "@/lib/api/customer";
import type { CustomerSession, SignInState } from "@/lib/session/cookies";

import { json, NOW, session, tokens } from "./fixtures";

/*
 * The server actions with the request's cookies and the API faked: what they send, what they keep
 * in the sealed session, and where they redirect. `redirect` throws, as Next.js's does.
 */

const store = vi.hoisted(() => ({
  session: null as CustomerSession | null,
  signIn: null as SignInState | null,
  saved: [] as CustomerSession[],
  fetch: vi.fn<typeof fetch>(),
  // The request's headers, as server actions read them (lib/security/server-action.ts).
  headers: new Headers(),
}));

vi.mock("next/headers", () => ({ headers: async () => store.headers }));

vi.mock("next/navigation", () => ({
  redirect: (url: string) => {
    throw Object.assign(new Error(`redirect ${url}`), { url });
  },
}));

vi.mock("@/lib/market/server", () => ({ getMarketContext: async () => ({ code: "ET", fixedBySession: false, markets: null }) }));

vi.mock("@/lib/session/server", () => ({
  apiConnection: () => ({ baseUrl: "http://api.test", fetch: store.fetch }),
  sessionsConfigured: async () => true,
  getSession: async () => store.session,
  saveSession: async (value: CustomerSession) => {
    store.saved.push(value);
    store.session = value;
    return true;
  },
  getSignInState: async () => store.signIn,
  saveSignInState: async (value: SignInState) => {
    store.signIn = value;
    return true;
  },
  clearSignInState: async () => {
    store.signIn = null;
  },
  signInPath: (locale: string, next: string) => `/${locale}/sign-in?next=${encodeURIComponent(next)}`,
}));

const { requestCode, resendCode, verifyCode } = await import("@/features/sign-in/actions");
const { withStepUp } = await import("@/features/settings/step-up");
const { IDLE } = await import("@/features/sign-in/outcome");
const { CrossOriginActionError } = await import("@/lib/security/server-action");

const ORIGIN = "https://www.shop.test";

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

const challenge = { challengeId: "01941f6c-7c00-7a3e-9b1d-5f2c8e4a6b10", expiresAt: "2099-01-01T00:05:00Z", resendAvailableAt: "2099-01-01T00:01:00Z", codeLength: 6 };

beforeEach(() => {
  store.session = null;
  store.signIn = null;
  store.saved = [];
  store.fetch.mockReset();
  store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test" });
  vi.stubEnv("HOME_WEBSITE_ORIGIN", ORIGIN);
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllEnvs();
});

describe("same-origin check in every action", () => {
  it.each([
    ["another origin", { origin: "https://evil.test", host: "www.shop.test" }],
    ["no Origin", { host: "www.shop.test" }],
  ])("refuses a sign-in action from %s before calling identity", async (_name, values) => {
    store.headers = new Headers(values);
    await expect(requestCode(IDLE, form({ locale: "en", phone: "0900 000 001" }))).rejects.toBeInstanceOf(CrossOriginActionError);
    expect(store.fetch).not.toHaveBeenCalled();
    expect(store.signIn).toBeNull();
  });
});

describe("sign-in actions", () => {
  it("sends the code to the number in E.164 in the visitor's market and language, then asks for the code", async () => {
    store.fetch.mockImplementation(async () => json(202, challenge)());
    const url = await redirectOf(requestCode(IDLE, form({ locale: "am", phone: "0900 000 001", next: "/am/account/addresses" })));
    expect(url).toBe("/am/sign-in/code");
    const request = store.fetch.mock.calls[0]!;
    expect(new Headers(request[1]!.headers).get("x-market")).toBe("ET");
    expect(JSON.parse(String(request[1]!.body))).toEqual({ phoneNumber: "+251900000001", accountType: "CUSTOMER", language: "am" });
    expect(store.signIn).toMatchObject({ challengeId: challenge.challengeId, phoneNumber: "+251900000001", codeLength: 6, next: "/am/account/addresses" });
  });

  it("does not call identity for a number that is not one", async () => {
    expect(await requestCode(IDLE, form({ locale: "en", phone: "12" }))).toMatchObject({ error: "phoneInvalid", phone: "12" });
    expect(store.fetch).not.toHaveBeenCalled();
  });

  it("starts the session on the right code: tokens only in the sealed session, then back to where the customer was", async () => {
    store.signIn = { ...challenge, phoneNumber: "+251900000001", market: "ET", expiresAt: NOW + 300_000, resendAvailableAt: NOW, next: "/en/account/settings" };
    store.fetch.mockImplementation(async () => json(200, tokens)());
    const url = await redirectOf(verifyCode(IDLE, form({ locale: "en", code: "123 456" })));
    expect(url).toBe("/en/account/settings");
    const body = JSON.parse(String(store.fetch.mock.calls[0]![1]!.body));
    expect(body).toMatchObject({ challengeId: challenge.challengeId, code: "123456" });
    expect(body.deviceId).toMatch(/^[A-Za-z0-9._:-]{8,128}$/);
    expect(store.saved[0]).toMatchObject({ refreshToken: tokens.refreshToken, accessToken: tokens.accessToken, deviceId: body.deviceId, market: "ET" });
    expect(store.signIn).toBeNull();
  });

  it("says a wrong code did not work, and pauses sign-in when identity locks the phone", async () => {
    store.signIn = { ...challenge, phoneNumber: "+251900000001", market: "ET", expiresAt: NOW + 300_000, resendAvailableAt: NOW, next: "/en/account" };
    store.fetch.mockImplementationOnce(async () => json(401, { status: 401 })());
    const wrong = await verifyCode(IDLE, form({ locale: "en", code: "111111" }));
    expect(wrong).toMatchObject({ error: "codeWrong" });
    expect(JSON.stringify(wrong)).not.toContain("hsrt_");
    store.fetch.mockImplementationOnce(async () => json(429, { status: 429 }, { "retry-after": "600" })());
    expect(await redirectOf(verifyCode(IDLE, form({ locale: "en", code: "111111" })))).toBe("/en/sign-in/locked?minutes=10");
    expect(store.saved).toEqual([]);
  });

  it("sends an expired sign-in back to the phone step", async () => {
    expect(await redirectOf(verifyCode(IDLE, form({ locale: "en", code: "123456" })))).toBe("/en/sign-in?expired=1");
  });
});

describe("step-up", () => {
  const caller: CustomerCaller = { connection: { baseUrl: "http://api.test", fetch: store.fetch }, market: "ET", accessToken: session.accessToken };

  it("asks for a code when the change needs a step-up", async () => {
    store.fetch.mockImplementationOnce(async () => json(202, challenge)());
    const attempt = vi.fn(async () => ({ ok: false as const, problem: { status: 401, type: "urn:home-service:problem:step-up-required", correlationId: null, retryAfterSeconds: null, errors: [] } }));
    const outcome = await withStepUp(session, caller, form({}), { email: "new@example.com" }, attempt);
    expect(outcome).toEqual({ kind: "form", state: expect.objectContaining({ stepUp: { challengeId: challenge.challengeId, codeLength: 6 }, inputs: { email: "new@example.com" } }) });
    expect(store.fetch.mock.calls[0]![0]).toBe("http://api.test/api/v1/auth/step-up/challenges");
  });

  it("verifies the code, keeps the new access token in the session and sends the change again with it", async () => {
    store.fetch.mockImplementationOnce(async () => json(200, { tokenType: "Bearer", accessToken: "eyJ.stepped-up", expiresIn: 300 })());
    const attempt = vi.fn(async (current: CustomerCaller) => ({ ok: true as const, status: 200, data: current.accessToken, correlationId: null }));
    const outcome = await withStepUp(
      session,
      caller,
      form({ stepUpChallengeId: challenge.challengeId, stepUpCodeLength: "6", stepUpCode: "654321" }),
      {},
      attempt,
    );
    expect(outcome).toEqual({ kind: "done", result: expect.objectContaining({ ok: true, data: "eyJ.stepped-up" }) });
    expect(store.saved[0]).toMatchObject({ accessToken: "eyJ.stepped-up", refreshToken: session.refreshToken });
  });

  it("keeps the prompt after a wrong code, without sending the change", async () => {
    store.fetch.mockImplementationOnce(async () => json(401, { status: 401 })());
    const attempt = vi.fn();
    const outcome = await withStepUp(session, caller, form({ stepUpChallengeId: challenge.challengeId, stepUpCodeLength: "6", stepUpCode: "000000" }), {}, attempt);
    expect(outcome).toEqual({ kind: "form", state: expect.objectContaining({ stepUpError: "codeWrong", stepUp: { challengeId: challenge.challengeId, codeLength: 6 } }) });
    expect(attempt).not.toHaveBeenCalled();
  });
});

describe("the website server's credential on identity's code calls (identity.yaml, PER-CLIENT LIMITS)", () => {
  const SERVICE_KEY = "test-website-service-key-not-a-secret-00009";
  const VISITOR = "192.0.2.44";
  const caller: CustomerCaller = { connection: { baseUrl: "http://api.test", fetch: store.fetch }, market: "ET", accessToken: session.accessToken };
  const signInState = (): SignInState => ({ ...challenge, phoneNumber: "+251900000001", market: "ET", expiresAt: NOW + 300_000, resendAvailableAt: NOW, next: "/en/account" });
  const stepUpRequired = async () => ({ ok: false as const, problem: { status: 401, type: "urn:home-service:problem:step-up-required", correlationId: null, retryAfterSeconds: null, errors: [] } });

  beforeEach(() => {
    store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test", "x-real-ip": VISITOR });
  });

  afterEach(() => {
    vi.restoreAllMocks();
  });

  /** Sends a code, resends it, verifies it, and asks for and verifies a step-up code. */
  async function everyCodeCall(answer: () => Response): Promise<void> {
    store.fetch.mockImplementation(async () => answer());
    await redirectOf(requestCode(IDLE, form({ locale: "en", phone: "0900 000 001" }))).catch(() => undefined);
    store.signIn = signInState();
    await redirectOf(resendCode(IDLE, form({ locale: "en" }))).catch(() => undefined);
    store.signIn = signInState();
    await redirectOf(verifyCode(IDLE, form({ locale: "en", code: "123456" }))).catch(() => undefined);
    await withStepUp(session, caller, form({}), {}, stepUpRequired);
    await withStepUp(session, caller, form({ stepUpChallengeId: challenge.challengeId, stepUpCodeLength: "6", stepUpCode: "654321" }), {}, stepUpRequired);
  }

  function sentPaths(): string[] {
    return store.fetch.mock.calls.map(([url]) => String(url).replace("http://api.test", ""));
  }

  it("sends the key and the visitor's address on sign-in, resend, verification and step-up", async () => {
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    vi.stubEnv("HOME_WEBSITE_CLIENT_IP_HEADER", "x-real-ip");
    await everyCodeCall(json(202, challenge));
    // The sign-in code, its resend, the verification, the step-up code and its verification (after
    // which the faked change asks for a step-up again).
    expect(sentPaths().slice(0, 5)).toEqual([
      "/api/v1/auth/otp/challenges",
      "/api/v1/auth/otp/challenges",
      "/api/v1/auth/otp/verifications",
      "/api/v1/auth/step-up/challenges",
      "/api/v1/auth/step-up/verifications",
    ]);
    for (const [, init] of store.fetch.mock.calls) {
      const sent = new Headers(init!.headers);
      expect(sent.get("x-service-key")).toBe(SERVICE_KEY);
      expect(sent.get("x-client-ip")).toBe(VISITOR);
    }
  });

  it("sends neither without a configured key (development), and no address the proxy header does not give", async () => {
    await everyCodeCall(json(202, challenge));
    expect(new Set(sentPaths())).toEqual(new Set(["/api/v1/auth/otp/challenges", "/api/v1/auth/otp/verifications", "/api/v1/auth/step-up/challenges", "/api/v1/auth/step-up/verifications"]));
    for (const [, init] of store.fetch.mock.calls) {
      expect(new Headers(init!.headers).has("x-service-key")).toBe(false);
      expect(new Headers(init!.headers).has("x-client-ip")).toBe(false);
    }

    store.fetch.mockReset();
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    vi.stubEnv("HOME_WEBSITE_CLIENT_IP_HEADER", "x-real-ip");
    store.headers = new Headers({ origin: ORIGIN, host: "www.shop.test", "x-real-ip": "not-an-address" });
    await everyCodeCall(json(202, challenge));
    for (const [, init] of store.fetch.mock.calls) {
      expect(new Headers(init!.headers).get("x-service-key")).toBe(SERVICE_KEY);
      expect(new Headers(init!.headers).has("x-client-ip")).toBe(false);
    }
  });

  it("never logs the key or the visitor's address, whatever identity answers", async () => {
    vi.stubEnv("HOME_WEBSITE_SERVICE_KEY", SERVICE_KEY);
    vi.stubEnv("HOME_WEBSITE_CLIENT_IP_HEADER", "x-real-ip");
    const spies = (["log", "info", "warn", "error", "debug"] as const).map((level) => vi.spyOn(console, level).mockImplementation(() => {}));
    await everyCodeCall(json(500, { status: 500, detail: `${SERVICE_KEY} ${VISITOR}` }));
    await everyCodeCall(json(429, { status: 429 }, { "retry-after": "60" }));
    store.fetch.mockImplementation(async () => {
      throw new Error(`connect ECONNREFUSED ${VISITOR}`);
    });
    await redirectOf(requestCode(IDLE, form({ locale: "en", phone: "0900 000 001" }))).catch(() => undefined);

    // As the console prints them, objects included.
    const logged = spies.flatMap((spy) => spy.mock.calls.map((args) => format(...args))).join("\n");
    expect(logged).toContain("requestSignInChallenge");
    expect(logged).not.toContain(SERVICE_KEY);
    expect(logged).not.toContain(VISITOR);
  });
});
