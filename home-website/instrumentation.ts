/*
 * Start-up checks of the website's server (Next.js instrumentation: register runs once, before the
 * server handles a request). A production server that is missing configuration it cannot run
 * safely without stops here instead of serving: HOME_WEBSITE_ORIGIN, the only origin allowed to
 * post (lib/security/origin.ts), and the website server's credential for the payment and sign-in
 * calls, HOME_WEBSITE_SERVICE_KEY and HOME_WEBSITE_CLIENT_IP_HEADER (lib/api/service-key.ts),
 * without which the API rate-limits every visitor as one address. `next build` is not checked: the build needs
 * no runtime configuration, the server that runs it does. `next dev` needs neither credential.
 */
export async function register(): Promise<void> {
  if (process.env.NEXT_RUNTIME !== "nodejs" || process.env.NEXT_PHASE === "phase-production-build") return;
  const { originConfigurationProblem } = await import("./lib/security/origin");
  const { isDevelopmentBuild } = await import("./lib/runtime/environment");
  const { websiteServerConfigurationProblem } = await import("./lib/api/service-key");
  const problem = originConfigurationProblem() ?? (isDevelopmentBuild() ? null : websiteServerConfigurationProblem());
  if (problem !== null) {
    console.error(`[home-website] Not starting: ${problem}.`);
    process.exit(1);
  }
}
