/*
 * Start-up checks of the admin console's server (Next.js instrumentation: register runs once,
 * before the server handles a request). A production server that is missing configuration it
 * cannot run safely without stops here instead of serving: today HOME_ADMIN_ORIGIN, the only
 * origin allowed to post (lib/security/origin.ts). `next build` is not checked: the build needs no
 * runtime configuration, the server that runs it does. The check is Node.js only
 * (lib/runtime/start-up.ts), imported under the NEXT_RUNTIME condition as the instrumentation
 * guide shows.
 */
export async function register(): Promise<void> {
  if (process.env.NEXT_RUNTIME === "nodejs" && process.env.NEXT_PHASE !== "phase-production-build") {
    const { stopUnlessConfigured } = await import("./lib/runtime/start-up");
    stopUnlessConfigured();
  }
}
