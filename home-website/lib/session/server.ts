import "server-only";

import type { Locale } from "@home-service/i18n/website";
import { io } from "next/cache";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { cache } from "react";

import { apiBaseUrl } from "@/lib/api/config";
import type { ApiConnection } from "@/lib/api/http";

import {
  cookieDefaults,
  expiredCookieOptions,
  openSession,
  openSignInState,
  sealSession,
  sealSignInState,
  SESSION_COOKIE,
  sessionCookieMaxAge,
  SIGN_IN_COOKIE,
  type CustomerSession,
  type SignInState,
} from "./cookies";
import { sessionKeys } from "./keys";

/*
 * Each helper below reads the request's cookies FIRST, before it looks at the configuration. With
 * cache components, a component that reads request data is rendered per request; one that returns
 * before reading it is prerendered at build time. A build made without the session keys (as CI
 * builds) would otherwise store "signed out" (an account page's redirect to sign-in, a header
 * without the account) or "sign-in not set up" in the prerendered pages for good.
 * scripts/check-prerendered-routes.mjs fails the build check if an account page is prerendered as
 * a redirect.
 */

/** The signed-in customer's session for this request, or null. Memoised for one render pass. */
export const getSession = cache(async (): Promise<CustomerSession | null> => {
  const jar = await cookies();
  const keys = await sessionKeys();
  if (keys === null) return null;
  // The expiry check reads the clock: request time only (cache components).
  await io();
  return openSession(keys, jar.get(SESSION_COOKIE)?.value, Date.now());
});

/** The path of the sign-in page that returns to `next` afterwards. */
export function signInPath(locale: Locale, next: string): string {
  return `/${locale}/sign-in?next=${encodeURIComponent(next)}`;
}

/** The session; without one, redirects to sign-in, which returns to `returnTo` afterwards. */
export async function requireSession(locale: Locale, returnTo: string): Promise<CustomerSession> {
  const session = await getSession();
  if (session === null) redirect(signInPath(locale, returnTo));
  return session;
}

/** Stores the session (server actions only: server components cannot set cookies). */
export async function saveSession(session: CustomerSession): Promise<boolean> {
  const keys = await sessionKeys();
  if (keys === null) return false;
  (await cookies()).set(SESSION_COOKIE, await sealSession(keys, session), {
    ...cookieDefaults,
    maxAge: sessionCookieMaxAge(session, Date.now()),
  });
  return true;
}

export async function clearSession(): Promise<void> {
  (await cookies()).set(SESSION_COOKIE, "", expiredCookieOptions);
}

export async function getSignInState(): Promise<SignInState | null> {
  const jar = await cookies();
  const keys = await sessionKeys();
  if (keys === null) return null;
  await io();
  return openSignInState(keys, jar.get(SIGN_IN_COOKIE)?.value, Date.now());
}

export async function saveSignInState(state: SignInState): Promise<boolean> {
  const keys = await sessionKeys();
  if (keys === null) return false;
  (await cookies()).set(SIGN_IN_COOKIE, await sealSignInState(keys, state), {
    ...cookieDefaults,
    maxAge: Math.max(1, Math.ceil((state.expiresAt - Date.now()) / 1000)),
  });
  return true;
}

export async function clearSignInState(): Promise<void> {
  (await cookies()).set(SIGN_IN_COOKIE, "", expiredCookieOptions);
}

/** Whether this server can hold sessions at all (keys configured, or the development fallback). */
export async function sessionsConfigured(): Promise<boolean> {
  await cookies();
  return (await sessionKeys()) !== null;
}

/** The API connection, or null when the API base URL is not configured. */
export function apiConnection(): ApiConnection | null {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? null : { baseUrl };
}
