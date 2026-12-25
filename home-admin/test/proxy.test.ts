import { NextRequest } from "next/server";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import { isStaticPath, proxy } from "@/proxy";

const ORIGIN = "http://admin.ops.test";

function request(path: string, init: { method?: string; headers?: Record<string, string> } = {}) {
  return new NextRequest(`${ORIGIN}${path}`, { method: init.method ?? "GET", headers: { host: "admin.ops.test", ...init.headers } });
}

/** The paths a server action can be posted to: its own page's, another page's, and static files'. */
const PATHS = ["/", "/sign-in", "/requests/01941f6c-8a00-7c11-9e2f-6a5b4c3d2e1f", "/catalogue/x/price-book/new", "/icons/x", "/icons/check-sm.svg", "/_next/x", "/_next/static/chunks/x.js", "/favicon.ico", "/favicon.icox", "/x"];

beforeEach(() => {
  vi.stubEnv("HOME_ADMIN_ORIGIN", ORIGIN);
});

afterEach(() => {
  vi.unstubAllEnvs();
});

describe("CSRF check", () => {
  it("lets a post from the console's origin through", async () => {
    const response = proxy(request("/requests/x", { method: "POST", headers: { origin: ORIGIN, "sec-fetch-site": "same-origin" } }));
    expect(response.status).toBe(200);
    expect(response.headers.get("x-middleware-next")).toBe("1");
  });

  it.each(PATHS)("refuses a post without an Origin to %s", (path) => {
    expect(proxy(request(path, { method: "POST" })).status).toBe(403);
  });

  it.each([
    ["another origin", "http://evil.test"],
    ["another scheme", "https://admin.ops.test"],
    ["another port", "http://admin.ops.test:8080"],
    ['the "null" origin', "null"],
  ])("refuses a post from %s", (_name, origin) => {
    for (const path of ["/requests/x", "/icons/x"]) expect(proxy(request(path, { method: "POST", headers: { origin } })).status).toBe(403);
  });

  it.each(["PUT", "PATCH", "DELETE"])("refuses a %s without an Origin", (method) => {
    expect(proxy(request("/requests/x", { method })).status).toBe(403);
  });

  it("refuses a cross-site fetch even when it names the console's origin", () => {
    expect(proxy(request("/requests/x", { method: "POST", headers: { origin: ORIGIN, "sec-fetch-site": "cross-site" } })).status).toBe(403);
  });

  it("refuses every post when a production server has no HOME_ADMIN_ORIGIN (fail closed)", () => {
    vi.stubEnv("HOME_ADMIN_ORIGIN", "");
    expect(proxy(request("/requests/x", { method: "POST", headers: { origin: ORIGIN } })).status).toBe(403);
    vi.stubEnv("HOME_ADMIN_ORIGIN", "admin.ops.test");
    expect(proxy(request("/requests/x", { method: "POST", headers: { origin: ORIGIN } })).status).toBe(403);
  });

  it("in a development build without HOME_ADMIN_ORIGIN, accepts only the request's own host", () => {
    vi.stubEnv("HOME_ADMIN_ORIGIN", "");
    vi.stubEnv("NODE_ENV", "development");
    expect(proxy(request("/requests/x", { method: "POST", headers: { origin: ORIGIN } })).status).toBe(200);
    expect(proxy(request("/requests/x", { method: "POST" })).status).toBe(403);
    expect(proxy(request("/requests/x", { method: "POST", headers: { origin: "http://evil.test" } })).status).toBe(403);
  });

  it("lets pages and static files be read without an Origin", () => {
    for (const path of PATHS) {
      for (const method of ["GET", "HEAD"]) {
        const response = proxy(request(path, { method }));
        expect(response.headers.get("x-middleware-next")).toBe("1");
        expect(response.headers.get("location")).toBeNull();
      }
    }
  });

  it("refuses a same-origin post to a static file", () => {
    expect(proxy(request("/icons/check-sm.svg", { method: "POST", headers: { origin: ORIGIN } })).status).toBe(405);
    expect(proxy(request("/_next/x", { method: "POST", headers: { origin: ORIGIN } })).status).toBe(405);
    expect(isStaticPath("/favicon.icox")).toBe(false);
    expect(isStaticPath("/requests/icons/x")).toBe(false);
  });
});
