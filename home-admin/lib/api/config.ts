/** The development default: the API as `npm run dev:api` starts it. */
const DEVELOPMENT_API_BASE_URL = "http://localhost:8080";

/**
 * The API base URL from HOME_SERVICE_API_BASE_URL (see .env.example). Read at request time on the
 * server, never sent to the browser. In `next dev` it defaults to the local API; anywhere else an
 * unset value is null, and pages show a configuration error instead of calling a guessed address.
 */
export function apiBaseUrl(env: Readonly<Record<string, string | undefined>> = process.env): string | null {
  const configured = env.HOME_SERVICE_API_BASE_URL?.trim();
  if (configured) return configured;
  return env.NODE_ENV === "development" ? DEVELOPMENT_API_BASE_URL : null;
}
