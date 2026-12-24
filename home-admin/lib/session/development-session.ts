import "server-only";

import { PERMISSION_FORMAT } from "@/lib/navigation/entry";

/*
 * DEVELOPMENT-ONLY SIGN-IN PLACEHOLDER (Plan P0.08 "sign-in placeholder").
 *
 * Staff sign-in is blocked on open decision D5 (which identity provider, with mandatory MFA,
 * Design §15.10); the identity contract has no staff sign-in operation and its staff port is
 * disabled. Until it exists, `next dev` offers this placeholder so the shell, the market switcher
 * and the role-aware navigation can be built and tried. It:
 *   - works only when all three hold (`developmentSignInGate`): the code was compiled by
 *     `next dev` (NODE_ENV "development", inlined at compile time); the server runs with
 *     HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled (read at run time; set by the committed
 *     .env.development, which only `next dev` loads); and the request's Host is the loopback
 *     interface. A normal production build fails the first; a build compiled as development by
 *     other means (`next build --debug-prerender`, experimental.allowDevelopmentBuild) still fails
 *     the second unless someone sets the variable on purpose, and the third keeps it off the network;
 *   - holds a display name and a list of permission codes in an httpOnly cookie, nothing else;
 *   - is not an identity: it carries no token, the API never sees it, and the API's own checks
 *     (403 for a staff user without the permission in the market) are untouched by it.
 * It is replaced, not extended, when the staff part of P0.12 lands (see AGENTS.md).
 */

export const DEVELOPMENT_SESSION_COOKIE = "hs-admin-dev-session";

export interface DevelopmentSession {
  readonly kind: "development-placeholder";
  readonly displayName: string;
  /** Permission codes, the same in every market (the real model grants them per market). */
  readonly permissions: readonly string[];
}

/** The run-time switch for the placeholder; `.env.development` sets it to "enabled". */
export const DEVELOPMENT_SIGN_IN_FLAG = "HOME_ADMIN_DEVELOPMENT_SIGN_IN";

const LOOPBACK_HOSTS = new Set(["localhost", "127.0.0.1", "[::1]"]);

/** The hostname of a Host header value, without its port, in lower case. */
function hostnameOf(host: string | null): string | null {
  if (host === null) return null;
  const match = /^(\[[0-9a-f:.]+\]|[^:]+)(?::\d+)?$/i.exec(host.trim());
  return match?.[1]?.toLowerCase() ?? null;
}

/**
 * The placeholder's gate: a development build, the run-time flag set to "enabled", and a request
 * addressed to the loopback interface. All three, or no placeholder.
 */
export function developmentSignInGate(conditions: {
  readonly developmentBuild: boolean;
  readonly flag: string | undefined;
  readonly host: string | null;
}): boolean {
  const hostname = hostnameOf(conditions.host);
  return conditions.developmentBuild && conditions.flag === "enabled" && hostname !== null && LOOPBACK_HOSTS.has(hostname);
}

const MAX_NAME_LENGTH = 60;

export type ParsedSignIn =
  | { readonly ok: true; readonly session: DevelopmentSession }
  | { readonly ok: false; readonly error: { readonly kind: "name" } | { readonly kind: "permission"; readonly code: string } };

/** Validates the placeholder's sign-in form: a display name and permission codes. */
export function parseDevelopmentSignIn(displayName: string, permissionsText: string): ParsedSignIn {
  const name = displayName.trim();
  if (name.length === 0 || name.length > MAX_NAME_LENGTH) {
    return { ok: false, error: { kind: "name" } };
  }
  const codes = permissionsText.split(/[\s,]+/).filter((code) => code.length > 0);
  for (const code of codes) {
    if (code.length > 100 || !PERMISSION_FORMAT.test(code)) {
      return { ok: false, error: { kind: "permission", code: code.slice(0, 100) } };
    }
  }
  return {
    ok: true,
    session: { kind: "development-placeholder", displayName: name, permissions: [...new Set(codes)].sort() },
  };
}

export function encodeDevelopmentSession(session: DevelopmentSession): string {
  return Buffer.from(JSON.stringify({ n: session.displayName, p: session.permissions }), "utf8").toString("base64url");
}

/** Reads the cookie value back; anything malformed or invalid is no session. */
export function decodeDevelopmentSession(value: string | undefined): DevelopmentSession | null {
  if (value === undefined || value.length === 0 || value.length > 4000) return null;
  try {
    const raw: unknown = JSON.parse(Buffer.from(value, "base64url").toString("utf8"));
    if (typeof raw !== "object" || raw === null) return null;
    const { n, p } = raw as { n?: unknown; p?: unknown };
    if (typeof n !== "string" || !Array.isArray(p) || !p.every((code) => typeof code === "string")) return null;
    const parsed = parseDevelopmentSignIn(n, p.join(" "));
    return parsed.ok ? parsed.session : null;
  } catch {
    return null;
  }
}
