import type { NextConfig } from "next";

// The admin console renders every page at request time: each one depends on the signed-in staff
// member, the selected market and the language, all read from cookies. Cache Components (which the
// website uses) is left off until a page has shared, cacheable data; see AGENTS.md.
const nextConfig: NextConfig = {
  experimental: {
    agentFeedback: true,
  },
};

export default nextConfig;
