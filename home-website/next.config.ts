import type { NextConfig } from "next";

/*
 * Response headers for every page. The website never runs inside another site's frame, sends
 * forms only to itself and never names the previous page to another site (Referrer-Policy
 * same-origin).
 *
 * OPEN-QUESTION (Follow-ups): a full Content-Security-Policy with script nonces. With cache
 * components, a nonce makes every page dynamic, so this first policy covers what needs no nonce.
 */
const securityHeaders = [
  {
    key: "Content-Security-Policy",
    value: "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'",
  },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  // same-origin, not no-referrer: under no-referrer a browser sends `Origin: null` with a plain
  // form post (no JavaScript), which the CSRF check refuses (lib/security/origin.ts), so every form
  // without JavaScript would fail. same-origin sends the real Origin on the website's own posts and
  // never a Referer to another site. Responses that need none at all say so themselves (the
  // payment link's `GET /pay/<token>`), and links to a gateway carry rel="noreferrer".
  { key: "Referrer-Policy", value: "same-origin" },
  { key: "Permissions-Policy", value: "camera=(), microphone=(), geolocation=(self)" },
];

/*
 * HTTPS only, for two years, subdomains included (no preload: that is a separate decision for the
 * domain owner). Not in `next dev`, which serves plain http on localhost.
 */
const strictTransportSecurity = { key: "Strict-Transport-Security", value: "max-age=63072000; includeSubDomains" };

const nextConfig: NextConfig = {
  poweredByHeader: false,
  experimental: {
    agentFeedback: true,
  },
  cacheComponents: true,
  partialPrefetching: true,
  async headers() {
    const production = process.env.NODE_ENV !== "development";
    return [
      { source: "/:path*", headers: production ? [...securityHeaders, strictTransportSecurity] : securityHeaders },
      // Redirects only, never a page with a form: no Referer at all. These come after the rule
      // above because the last matching rule sets a header (it overrides the route's own header):
      // the payment link's token exchange, `GET /pay/<token>` (billing.yaml "PAYMENT-LINK TOKEN"),
      // and the gateways' return pages.
      ...["/pay/:token", "/pay/return/:attemptId", "/:locale/account/invoices/:invoiceId/payments/:attemptId/return"].map((source) => ({
        source,
        headers: [{ key: "Referrer-Policy", value: "no-referrer" }],
      })),
    ];
  },
};

export default nextConfig;
