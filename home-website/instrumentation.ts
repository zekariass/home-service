/*
 * Start-up checks of the website's server (Next.js instrumentation: register runs once, before the
 * server handles a request). A production server that is missing configuration it cannot run
 * safely without stops here instead of serving: today HOME_WEBSITE_ORIGIN, the only origin allowed
 * to post (lib/security/origin.ts). `next build` is not checked: the build needs no runtime
 * configuration, the server that runs it does. A production server without the payment service key
 * (lib/api/service-key.ts) starts, with a warning: payments still work, only the API's per-customer
 * rate limit then counts every customer as the website.
 */
export async function register(): Promise<void> {
  if (process.env.NEXT_RUNTIME !== "nodejs" || process.env.NEXT_PHASE === "phase-production-build") return;
  const { originConfigurationProblem } = await import("./lib/security/origin");
  const problem = originConfigurationProblem();
  if (problem !== null) {
    console.error(`[home-website] Not starting: ${problem}.`);
    process.exit(1);
  }
  const { isDevelopmentBuild } = await import("./lib/runtime/environment");
  if (!isDevelopmentBuild()) {
    const { serviceKeyWarning } = await import("./lib/api/service-key");
    const warning = serviceKeyWarning();
    if (warning !== null) console.warn(`[home-website] ${warning}.`);
  }
}
