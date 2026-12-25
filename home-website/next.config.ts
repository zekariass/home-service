import type { NextConfig } from "next";

/*
 * Response headers for every page. The website never runs inside another site's frame, sends
 * forms only to itself and never names the previous page to another site.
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
  { key: "Referrer-Policy", value: "no-referrer" },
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
    return [{ source: "/:path*", headers: production ? [...securityHeaders, strictTransportSecurity] : securityHeaders }];
  },
};

export default nextConfig;
