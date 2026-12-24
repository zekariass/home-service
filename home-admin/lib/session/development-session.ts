import { PERMISSION_FORMAT } from "@/lib/navigation/entry";

/*
 * DEVELOPMENT-ONLY SIGN-IN PLACEHOLDER (Plan P0.08 "sign-in placeholder").
 *
 * Staff sign-in is blocked on open decision D5 (which identity provider, with mandatory MFA,
 * Design §15.10); the identity contract has no staff sign-in operation and its staff port is
 * disabled. Until it exists, `next dev` offers this placeholder so the shell, the market switcher
 * and the role-aware navigation can be built and tried. It:
 *   - works only when NODE_ENV is "development" (`next dev`). `next build` inlines NODE_ENV as
 *     "production", so a production build cannot create or read this session at all;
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

/** Whether the placeholder may be used: only in `next dev`. */
export function isDevelopmentSignInEnabled(nodeEnv: string | undefined = process.env.NODE_ENV): boolean {
  return nodeEnv === "development";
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
