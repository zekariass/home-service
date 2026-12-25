import "server-only";

import { isDevelopmentBuild, runtimeVariable } from "@/lib/runtime/environment";

/*
 * Which origin may post to the admin console (CSRF, H-5; the same rule as the website's, W1a).
 * Next.js refuses a server action whose Origin names another host, but lets one without an Origin
 * through, on whatever path it is posted to; the console refuses both. Two places apply the same
 * rule: proxy.ts, before any routing, on every path, and every server action itself
 * (lib/security/server-action.ts), so a path the proxy does not see cannot get past.
 *
 * HOME_ADMIN_ORIGIN, for example `https://admin.example.com`, is the console's public origin:
 * scheme, host and port, compared exactly. A production build requires it and fails closed: the
 * server refuses to start without it (instrumentation.ts), and should it run anyway every post is
 * refused. Only a development build (`next dev`) without it compares the Origin's host with the
 * request's Host instead.
 */

export const ADMIN_ORIGIN_VARIABLE = "HOME_ADMIN_ORIGIN";

export type OriginPolicy =
  /** Only this origin (scheme, host and port). */
  | { readonly kind: "origin"; readonly origin: string }
  /** A development build without HOME_ADMIN_ORIGIN: the Origin's host must be the request's Host. */
  | { readonly kind: "same-host" }
  /** Not configured, or not an origin: every post is refused. */
  | { readonly kind: "refuse-all" };

/** The origin of an http or https URL that is only an origin (no path, query, fragment or user), or null. */
export function parseOrigin(text: string): string | null {
  let url: URL;
  try {
    url = new URL(text.trim());
  } catch {
    return null;
  }
  if (url.protocol !== "https:" && url.protocol !== "http:") return null;
  if (url.username !== "" || url.password !== "" || url.search !== "" || url.hash !== "") return null;
  if (url.pathname !== "/" && url.pathname !== "") return null;
  return url.origin;
}

export function originPolicy(
  env: Readonly<Record<string, string | undefined>> = process.env,
  developmentBuild: boolean = isDevelopmentBuild(),
): OriginPolicy {
  const configured = runtimeVariable(ADMIN_ORIGIN_VARIABLE, env)?.trim();
  if (configured) {
    const origin = parseOrigin(configured.replace(/\/+$/, ""));
    return origin === null ? { kind: "refuse-all" } : { kind: "origin", origin };
  }
  return developmentBuild ? { kind: "same-host" } : { kind: "refuse-all" };
}

/** Why the server must not start (production builds), or null when the origin is configured. */
export function originConfigurationProblem(
  env: Readonly<Record<string, string | undefined>> = process.env,
  developmentBuild: boolean = isDevelopmentBuild(),
): string | null {
  const policy = originPolicy(env, developmentBuild);
  if (policy.kind !== "refuse-all") return null;
  return runtimeVariable(ADMIN_ORIGIN_VARIABLE, env)?.trim()
    ? `${ADMIN_ORIGIN_VARIABLE} is not an origin (scheme, host and optional port, for example https://admin.example.com)`
    : `${ADMIN_ORIGIN_VARIABLE} is required in a production build (the console's public origin, for example https://admin.example.com)`;
}

/** Whether a request that changes something comes from the console's own pages. */
export function isSameOriginRequest(headers: Pick<Headers, "get">, policy: OriginPolicy): boolean {
  if (policy.kind === "refuse-all") return false;
  if (headers.get("sec-fetch-site") === "cross-site") return false;
  const header = headers.get("origin");
  if (header === null || header === "null") return false;
  const origin = parseOrigin(header);
  if (origin === null) return false;
  if (policy.kind === "origin") return origin === policy.origin;
  return new URL(origin).host === headers.get("host");
}
