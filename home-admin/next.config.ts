import type { NextConfig } from "next";

// Security headers for every response. The console must never be framed by another site
// (clickjacking), and forms may only post back to it. A full Content-Security-Policy with
// script nonces is a follow-up (see AGENTS.md).
const securityHeaders = [
  {
    key: "Content-Security-Policy",
    value: "frame-ancestors 'none'; base-uri 'self'; form-action 'self'; object-src 'none'",
  },
  { key: "X-Frame-Options", value: "DENY" },
  { key: "X-Content-Type-Options", value: "nosniff" },
  { key: "Referrer-Policy", value: "no-referrer" },
];

// The admin console renders every page at request time: each one depends on the signed-in staff
// member, the selected market and the language, all read from cookies. Cache Components (which the
// website uses) is left off until a page has shared, cacheable data; see AGENTS.md.
const nextConfig: NextConfig = {
  poweredByHeader: false,
  async headers() {
    return [{ source: "/:path*", headers: securityHeaders }];
  },
};

export default nextConfig;
