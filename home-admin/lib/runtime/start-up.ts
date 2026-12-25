import "server-only";

import { originConfigurationProblem } from "@/lib/security/origin";

/*
 * What the server checks before it handles a request (instrumentation.ts, Node.js runtime only). A
 * production server without a valid HOME_ADMIN_ORIGIN stops: it could not tell the console's own
 * posts from forged ones (lib/security/origin.ts), and would refuse every post anyway.
 */
export function stopUnlessConfigured(): void {
  const problem = originConfigurationProblem();
  if (problem !== null) {
    console.error(`[home-admin] Not starting: ${problem}.`);
    process.exit(1);
  }
}
