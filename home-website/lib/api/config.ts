import { isDevelopmentBuild, runtimeVariable } from "@/lib/runtime/environment";

/** The development default: the API as `npm run dev:api` starts it. */
const DEVELOPMENT_API_BASE_URL = "http://localhost:8080";

/**
 * The API base URL from HOME_SERVICE_API_BASE_URL (see .env.example), read at run time on the
 * server and never sent to the browser: the website calls the API only from its server. Only a
 * development build (`next dev`) falls back to the local API; any other build with the variable
 * unset gets null, and pages show a configuration error instead of calling a guessed address.
 */
export function apiBaseUrl(
  env: Readonly<Record<string, string | undefined>> = process.env,
  developmentBuild: boolean = isDevelopmentBuild(),
): string | null {
  const configured = runtimeVariable("HOME_SERVICE_API_BASE_URL", env)?.trim();
  if (configured) return configured.replace(/\/+$/, "");
  return developmentBuild ? DEVELOPMENT_API_BASE_URL : null;
}
