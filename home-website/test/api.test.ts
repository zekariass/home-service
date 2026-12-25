import { afterEach, describe, expect, it, vi } from "vitest";

import { createMyAddress } from "@/lib/api/customer";
import { callApi } from "@/lib/api/http";
import { requestSignInChallenge } from "@/lib/api/identity";

import { fakeFetch, json } from "./fixtures";

afterEach(() => vi.restoreAllMocks());

describe("API calls", () => {
  it("send the market, the access token and the Idempotency-Key, never cached", async () => {
    const { fetch, calls } = fakeFetch(json(201, { id: "x" }));
    await createMyAddress(
      { connection: { baseUrl: "http://api.test", fetch }, market: "ET", accessToken: "eyJ.example" },
      { label: "Home", values: { landmark: "Example" } },
      "0195c0de-0000-7000-8000-00000000abcd",
    );
    const call = calls[0]!;
    expect(call.method).toBe("POST");
    expect(call.url).toBe("http://api.test/api/v1/customer/addresses");
    expect(call.headers.get("x-market")).toBe("ET");
    expect(call.headers.get("authorization")).toBe("Bearer eyJ.example");
    expect(call.headers.get("idempotency-key")).toBe("0195c0de-0000-7000-8000-00000000abcd");
    expect(call.cache).toBe("no-store");
  });

  it("return the problem: status, type, correlation ID, Retry-After and the 422 errors", async () => {
    const { fetch } = fakeFetch(
      json(422, { type: "about:blank", status: 422, errors: [{ pointer: "/values/landmark", code: "required" }] }),
      json(429, { status: 429 }, { "retry-after": "120" }),
    );
    const connection = { baseUrl: "http://api.test", fetch };
    const invalid = await callApi(connection, { operation: "x", method: "POST", path: "/x", market: "ET", body: {} });
    expect(invalid).toEqual({ ok: false, problem: expect.objectContaining({ status: 422, errors: [{ pointer: "/values/landmark", code: "required" }], correlationId: "0b7c2d3e-example-correlation" }) });
    const limited = await callApi(connection, { operation: "x", method: "POST", path: "/x", market: "ET" });
    expect(limited).toEqual({ ok: false, problem: expect.objectContaining({ status: 429, retryAfterSeconds: 120 }) });
  });

  it("never log personal data: a failure logs the operation, status and correlation ID only", async () => {
    const warn = vi.spyOn(console, "warn").mockImplementation(() => {});
    const { fetch } = fakeFetch(json(500, { status: 500, detail: "+251900000001" }));
    await requestSignInChallenge({ baseUrl: "http://api.test", fetch }, "ET", { phoneNumber: "+251900000001", accountType: "CUSTOMER" });
    const unreachable = async () => {
      throw new Error("connect ECONNREFUSED +251900000001");
    };
    await requestSignInChallenge({ baseUrl: "http://api.test", fetch: unreachable as typeof globalThis.fetch }, "ET", { phoneNumber: "+251900000001", accountType: "CUSTOMER" });
    const logged = warn.mock.calls.flat().join("\n");
    expect(logged).toContain("requestSignInChallenge");
    expect(logged).not.toContain("251900000001");
  });

  it("refuse an invalid market code or Idempotency-Key before calling", async () => {
    const { fetch, calls } = fakeFetch();
    await expect(callApi({ baseUrl: "http://api.test", fetch }, { operation: "x", method: "GET", path: "/x", market: "et" })).rejects.toThrow();
    await expect(callApi({ baseUrl: "http://api.test", fetch }, { operation: "x", method: "GET", path: "/x", market: "ET", idempotencyKey: "short" })).rejects.toThrow();
    expect(calls).toHaveLength(0);
  });
});
