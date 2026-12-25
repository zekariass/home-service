import { unstable_doesMiddlewareMatch } from "next/experimental/testing/server";
import { describe, expect, it } from "vitest";

import { config } from "@/proxy";

/*
 * The proxy's CSRF check must see every post: a server action runs on whatever path it is posted
 * to, a static file's included (security review of P1.W1). Its own file: Next.js's testing helper
 * changes how a stubbed fetch's errors look to the other proxy tests.
 */
describe("proxy matcher", () => {
  it.each(["/", "/en", "/en/account", "/icons/x", "/_next/x", "/_next/static/chunks/x.js", "/_next/image", "/favicon.ico", "/favicon.icox", "/robots.txt"])(
    "runs the proxy for %s",
    (url) => {
      expect(unstable_doesMiddlewareMatch({ config, url })).toBe(true);
    },
  );
});
