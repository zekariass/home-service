import "server-only";

import type { Locale } from "@home-service/i18n";
import { io } from "next/cache";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";
import { cache } from "react";

import { apiBaseUrl } from "@/lib/api/config";
import type { ApiConnection } from "@/lib/api/http";

import {
  cookieDefaults,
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

/** The signed-in customer's session for this request, or null. Memoised for one render pass. */
export const getSession = cache(async (): Promise<CustomerSession | null> => {
  const keys = await sessionKeys();
  if (keys === null) return null;
  const value = (await cookies()).get(SESSION_COOKIE)?.value;
  // The expiry check reads the clock: request time only (cache components).
  await io();
  return openSession(keys, value, Date.now());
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
  (await cookies()).delete(SESSION_COOKIE);
}

export async function getSignInState(): Promise<SignInState | null> {
  const keys = await sessionKeys();
  if (keys === null) return null;
  const value = (await cookies()).get(SIGN_IN_COOKIE)?.value;
  await io();
  return openSignInState(keys, value, Date.now());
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
  (await cookies()).delete(SIGN_IN_COOKIE);
}

/** Whether this server can hold sessions at all (keys configured, or the development fallback). */
export async function sessionsConfigured(): Promise<boolean> {
  return (await sessionKeys()) !== null;
}

/** The API connection, or null when the API base URL is not configured. */
export function apiConnection(): ApiConnection | null {
  const baseUrl = apiBaseUrl();
  return baseUrl === null ? null : { baseUrl };
}
