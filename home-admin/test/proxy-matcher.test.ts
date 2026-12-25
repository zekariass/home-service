import { unstable_doesMiddlewareMatch } from "next/experimental/testing/server";
import { describe, expect, it } from "vitest";

import { config } from "@/proxy";

/*
 * The proxy's CSRF check must see every post: a server action runs on whatever path it is posted
 * to, a static file's included (H-5, as on the website). Its own file, as on the website: Next.js's
 * testing helper is kept apart from the proxy's own tests.
 */
describe("proxy matcher", () => {
  it.each(["/", "/sign-in", "/requests", "/requests/x", "/catalogue/x/price-book/new", "/icons/x", "/_next/x", "/_next/static/chunks/x.js", "/_next/image", "/favicon.ico", "/favicon.icox"])(
    "runs the proxy for %s",
    (url) => {
      expect(unstable_doesMiddlewareMatch({ config, url })).toBe(true);
    },
  );
});
