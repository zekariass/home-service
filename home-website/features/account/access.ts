import "server-only";

import type { Locale } from "@home-service/i18n/website";
import { redirect } from "next/navigation";

import type { CustomerCaller } from "@/lib/api/customer";
import type { CustomerSession } from "@/lib/session/cookies";
import { apiConnection, getSession, requireSession, signInPath } from "@/lib/session/server";

/*
 * Access to the signed-in customer's own records. Every account page and action goes through
 * here: without a session, to sign-in (returning to the page); without an API address, the
 * not-configured state. The access token goes from the sealed cookie to the API call and nowhere
 * else.
 */

export type AccountAccess =
  | { readonly kind: "ready"; readonly session: CustomerSession; readonly caller: CustomerCaller }
  | { readonly kind: "not-configured" };

export function callerOf(session: CustomerSession): CustomerCaller | null {
  const connection = apiConnection();
  return connection === null ? null : { connection, market: session.market, accessToken: session.accessToken };
}

/** For pages: the session and the caller, or a redirect to sign-in. */
export async function accountAccess(locale: Locale, returnTo: string): Promise<AccountAccess> {
  const session = await requireSession(locale, returnTo);
  const caller = callerOf(session);
  return caller === null ? { kind: "not-configured" } : { kind: "ready", session, caller };
}

/** For server actions: the same, or a redirect to sign-in when the session has ended meanwhile. */
export async function actionAccess(locale: Locale, returnTo: string): Promise<AccountAccess> {
  const session = await getSession();
  if (session === null) redirect(signInPath(locale, returnTo));
  const caller = callerOf(session);
  return caller === null ? { kind: "not-configured" } : { kind: "ready", session, caller };
}
