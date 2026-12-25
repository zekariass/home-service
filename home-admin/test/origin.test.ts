import { describe, expect, it } from "vitest";

import { isSameOriginRequest, originConfigurationProblem, originPolicy, parseOrigin } from "@/lib/security/origin";

const headers = (values: Record<string, string>) => new Headers(values);
const console_ = { kind: "origin", origin: "https://admin.ops.test" } as const;

describe("the console's origin", () => {
  it("is an http or https origin and nothing more", () => {
    expect(parseOrigin("https://admin.ops.test")).toBe("https://admin.ops.test");
    expect(parseOrigin("https://admin.ops.test:8443/")).toBe("https://admin.ops.test:8443");
    expect(parseOrigin("https://admin.ops.test:443")).toBe("https://admin.ops.test");
    for (const text of ["admin.ops.test", "ftp://admin.ops.test", "https://admin.ops.test/requests", "https://a@admin.ops.test", "https://admin.ops.test?x=1", "https://admin.ops.test#x", "null", ""]) {
      expect(parseOrigin(text)).toBeNull();
    }
  });

  it("is required in a production build: without it, or with a wrong one, every post is refused", () => {
    expect(originPolicy({}, false)).toEqual({ kind: "refuse-all" });
    expect(originPolicy({ HOME_ADMIN_ORIGIN: "  " }, false)).toEqual({ kind: "refuse-all" });
    expect(originPolicy({ HOME_ADMIN_ORIGIN: "admin.ops.test" }, false)).toEqual({ kind: "refuse-all" });
    expect(originPolicy({ HOME_ADMIN_ORIGIN: "https://admin.ops.test/" }, false)).toEqual(console_);
    expect(originConfigurationProblem({}, false)).toContain("HOME_ADMIN_ORIGIN is required");
    expect(originConfigurationProblem({ HOME_ADMIN_ORIGIN: "admin.ops.test" }, false)).toContain("is not an origin");
    expect(originConfigurationProblem({ HOME_ADMIN_ORIGIN: "https://admin.ops.test" }, false)).toBeNull();
  });

  it("is the configured one in a development build too, when it is set", () => {
    expect(originPolicy({ HOME_ADMIN_ORIGIN: "https://admin.ops.test" }, true)).toEqual(console_);
    expect(originPolicy({ HOME_ADMIN_ORIGIN: "admin.ops.test" }, true)).toEqual({ kind: "refuse-all" });
  });

  it("falls back to the request's host only in a development build", () => {
    expect(originPolicy({}, true)).toEqual({ kind: "same-host" });
    expect(originConfigurationProblem({}, true)).toBeNull();
    expect(isSameOriginRequest(headers({ origin: "http://localhost:3001", host: "localhost:3001" }), { kind: "same-host" })).toBe(true);
    expect(isSameOriginRequest(headers({ origin: "http://127.0.0.1:3001", host: "127.0.0.1:3001" }), { kind: "same-host" })).toBe(true);
    expect(isSameOriginRequest(headers({ origin: "http://localhost:3000", host: "localhost:3001" }), { kind: "same-host" })).toBe(false);
    expect(isSameOriginRequest(headers({ origin: "http://evil.test", host: "localhost:3001" }), { kind: "same-host" })).toBe(false);
    expect(isSameOriginRequest(headers({ host: "localhost:3001" }), { kind: "same-host" })).toBe(false);
    expect(isSameOriginRequest(headers({ origin: "null", host: "localhost:3001" }), { kind: "same-host" })).toBe(false);
  });
});

describe("same-origin check", () => {
  it("accepts the configured origin", () => {
    expect(isSameOriginRequest(headers({ origin: "https://admin.ops.test", "sec-fetch-site": "same-origin" }), console_)).toBe(true);
    expect(isSameOriginRequest(headers({ origin: "https://admin.ops.test" }), console_)).toBe(true);
    expect(isSameOriginRequest(headers({ origin: "https://admin.ops.test:443" }), console_)).toBe(true);
  });

  it.each([
    ["another site", { origin: "https://evil.test" }],
    ["another scheme", { origin: "http://admin.ops.test" }],
    ["another port", { origin: "https://admin.ops.test:8443" }],
    ["another host of the same site", { origin: "https://ops.test" }],
    ["a subdomain", { origin: "https://x.admin.ops.test" }],
    ["no origin", {}],
    ['the "null" origin', { origin: "null" }],
    ["an origin with a path", { origin: "https://admin.ops.test/requests" }],
    ["a cross-site fetch", { origin: "https://admin.ops.test", "sec-fetch-site": "cross-site" }],
    ["a Host header that names the console", { host: "admin.ops.test", origin: "https://evil.test" }],
  ])("refuses %s", (_name, values) => {
    expect(isSameOriginRequest(headers(values), console_)).toBe(false);
  });

  it("refuses everything when the origin is not configured", () => {
    expect(isSameOriginRequest(headers({ origin: "https://admin.ops.test", host: "admin.ops.test" }), { kind: "refuse-all" })).toBe(false);
  });
});
