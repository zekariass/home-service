"use server";

import { cookies } from "next/headers";
import { redirect } from "next/navigation";

import { signOut as revokeSession } from "@/lib/api/identity";
import { DEFAULT_LOCALE, isLocale } from "@/lib/i18n/locale";
import { MARKET_COOKIE } from "@/lib/market/market";
import { activeMarkets } from "@/lib/market/server";
import { cookieDefaults, isLocalPath } from "@/lib/session/cookies";
import { apiConnection, clearSession, clearSignInState, getSession, signInPath } from "@/lib/session/server";
import { sameOriginAction } from "@/lib/security/server-action";

const ONE_YEAR = 60 * 60 * 24 * 365;

function localeOf(formData: FormData) {
  const locale = formData.get("locale");
  return isLocale(locale) ? locale : DEFAULT_LOCALE;
}

/**
 * The market switcher, for visitors: remembers an active market. A signed-in customer acts in their
 * account's market, which this never changes.
 */
export const selectMarket = sameOriginAction(async function selectMarket(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  if ((await getSession()) === null) {
    const code = formData.get("market");
    const markets = await activeMarkets();
    if (typeof code === "string" && markets?.some((market) => market.code === code)) {
      (await cookies()).set(MARKET_COOKIE, code, { ...cookieDefaults, maxAge: ONE_YEAR });
    }
  }
  redirect(`/${locale}`);
});

/** Signs out: identity revokes the session (its refresh and access tokens), then the cookies go. */
export const signOut = sameOriginAction(async function signOut(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  const session = await getSession();
  const connection = apiConnection();
  if (session !== null && connection !== null) {
    // 204, or 401 for a session already over: either way it is gone. If the API cannot be
    // reached, the cookies are still deleted; the refresh token then expires unused.
    await revokeSession(connection, session.market, session.accessToken);
  }
  await clearSession();
  await clearSignInState();
  redirect(`/${locale}`);
});

/**
 * After the API refused the session (401: revoked, or signed out elsewhere): drops the cookies and
 * opens sign-in, which returns to the page the customer was on.
 */
export const signInAgain = sameOriginAction(async function signInAgain(formData: FormData): Promise<void> {
  const locale = localeOf(formData);
  const returnTo = formData.get("returnTo");
  await clearSession();
  redirect(signInPath(locale, typeof returnTo === "string" && isLocalPath(returnTo) ? returnTo : `/${locale}/account`));
});
