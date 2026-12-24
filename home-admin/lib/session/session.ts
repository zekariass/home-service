import "server-only";

import { cookies, headers } from "next/headers";
import { redirect } from "next/navigation";
import { cache } from "react";

import { canOpen } from "@/lib/navigation/access";
import { navigationRegistry } from "@/lib/navigation/registry";
import { isDevelopmentBuild, runtimeVariable } from "@/lib/runtime/environment";

import {
  DEVELOPMENT_SESSION_COOKIE,
  DEVELOPMENT_SIGN_IN_FLAG,
  decodeDevelopmentSession,
  developmentSignInGate,
  type DevelopmentSession,
} from "./development-session";

/**
 * The signed-in staff member, as the admin console's pages see it. Today the only kind is the
 * development placeholder; the staff sign-in of P0.12 (after D5) adds the real kind, whose
 * permissions come from GET /api/v1/auth/me with the selected market's X-Market header.
 */
export type StaffSession = DevelopmentSession;

/**
 * Whether this request may use the development sign-in placeholder: a `next dev` build, the
 * HOME_ADMIN_DEVELOPMENT_SIGN_IN=enabled run-time flag, and a loopback Host
 * (lib/session/development-session.ts). Used by the sign-in page, the sign-in action and every
 * session read, so the three always agree.
 */
export async function isDevelopmentSignInAllowed(): Promise<boolean> {
  return developmentSignInGate({
    developmentBuild: isDevelopmentBuild(),
    flag: runtimeVariable(DEVELOPMENT_SIGN_IN_FLAG),
    host: (await headers()).get("host"),
  });
}

/** The current staff session, or null. Memoised for one render pass. */
export const getStaffSession = cache(async (): Promise<StaffSession | null> => {
  if (!(await isDevelopmentSignInAllowed())) return null;
  return decodeDevelopmentSession((await cookies()).get(DEVELOPMENT_SESSION_COOKIE)?.value);
});

/** The current staff session; without one, redirects to the sign-in page. */
export async function requireStaffSession(): Promise<StaffSession> {
  const session = await getStaffSession();
  if (session === null) redirect("/sign-in");
  return session;
}

/**
 * The staff member's permissions in a market. The placeholder has one set for every market; with
 * real sign-in this becomes the `permissions` of GET /api/v1/auth/me for that market.
 */
export function permissionsInMarket(session: StaffSession, marketCode: string | null): readonly string[] {
  void marketCode;
  return session.permissions;
}

/**
 * Checks, in a page, that the staff member may open the navigation entry `id` in the market;
 * otherwise sends them to the console's start page. Pages check this themselves because a layout
 * does not re-render on navigation (Next.js authentication guide).
 */
export function requireNavigationAccess(session: StaffSession, marketCode: string | null, id: string): void {
  const entry = navigationRegistry.find((candidate) => candidate.id === id);
  if (entry === undefined) throw new Error(`No navigation entry "${id}"`);
  if (!canOpen(entry, permissionsInMarket(session, marketCode))) redirect("/");
}
