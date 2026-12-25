import { describe, expect, it } from "vitest";

import { isSameOriginRequest, originConfigurationProblem, originPolicy, parseOrigin } from "@/lib/security/origin";

const headers = (values: Record<string, string>) => new Headers(values);
const site = { kind: "origin", origin: "https://www.shop.test" } as const;

describe("the website's origin", () => {
  it("is an http or https origin and nothing more", () => {
    expect(parseOrigin("https://www.shop.test")).toBe("https://www.shop.test");
    expect(parseOrigin("https://www.shop.test:8443/")).toBe("https://www.shop.test:8443");
    expect(parseOrigin("https://www.shop.test:443")).toBe("https://www.shop.test");
    for (const text of ["www.shop.test", "ftp://www.shop.test", "https://www.shop.test/en", "https://a@www.shop.test", "https://www.shop.test?x=1", "null", ""]) {
      expect(parseOrigin(text)).toBeNull();
    }
  });

  it("is required in a production build: without it, or with a wrong one, every post is refused", () => {
    expect(originPolicy({}, false)).toEqual({ kind: "refuse-all" });
    expect(originPolicy({ HOME_WEBSITE_ORIGIN: "www.shop.test" }, false)).toEqual({ kind: "refuse-all" });
    expect(originPolicy({ HOME_WEBSITE_ORIGIN: "https://www.shop.test/" }, false)).toEqual(site);
    expect(originConfigurationProblem({}, false)).toContain("HOME_WEBSITE_ORIGIN is required");
    expect(originConfigurationProblem({ HOME_WEBSITE_ORIGIN: "www.shop.test" }, false)).toContain("is not an origin");
    expect(originConfigurationProblem({ HOME_WEBSITE_ORIGIN: "https://www.shop.test" }, false)).toBeNull();
  });

  it("falls back to the request's host only in a development build", () => {
    expect(originPolicy({}, true)).toEqual({ kind: "same-host" });
    expect(originConfigurationProblem({}, true)).toBeNull();
    const local = headers({ origin: "http://127.0.0.1:3000", host: "127.0.0.1:3000" });
    expect(isSameOriginRequest(local, { kind: "same-host" })).toBe(true);
    expect(isSameOriginRequest(headers({ origin: "http://127.0.0.1:3001", host: "127.0.0.1:3000" }), { kind: "same-host" })).toBe(false);
  });
});

describe("same-origin check", () => {
  it("accepts the configured origin", () => {
    expect(isSameOriginRequest(headers({ origin: "https://www.shop.test", "sec-fetch-site": "same-origin" }), site)).toBe(true);
  });

  it.each([
    ["another site", { origin: "https://evil.test" }],
    ["another scheme", { origin: "http://www.shop.test" }],
    ["another port", { origin: "https://www.shop.test:8443" }],
    ["a subdomain", { origin: "https://pay.www.shop.test" }],
    ["no origin", {}],
    ['the "null" origin', { origin: "null" }],
    ["a cross-site fetch", { origin: "https://www.shop.test", "sec-fetch-site": "cross-site" }],
    ["a host header that names the site", { host: "www.shop.test", origin: "https://evil.test" }],
  ])("refuses %s", (_name, values) => {
    expect(isSameOriginRequest(headers(values), site)).toBe(false);
  });

  it("refuses everything when the origin is not configured", () => {
    expect(isSameOriginRequest(headers({ origin: "https://www.shop.test", host: "www.shop.test" }), { kind: "refuse-all" })).toBe(false);
  });
});
