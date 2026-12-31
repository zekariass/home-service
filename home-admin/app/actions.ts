"use server";

import { isLocale } from "@home-service/i18n/admin";
import { cookies } from "next/headers";
import { redirect } from "next/navigation";

import { LOCALE_COOKIE } from "@/lib/i18n/locale";
import { getMarketContext } from "@/lib/market/server";
import { chosenMarket, MARKET_COOKIE } from "@/lib/market/selection";
import { isDevelopmentBuild } from "@/lib/runtime/environment";
import { sameOriginAction } from "@/lib/security/server-action";
import { DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession, parseDevelopmentSignIn } from "@/lib/session/development-session";
import { getStaffSession, isDevelopmentSignInAllowed } from "@/lib/session/session";

const ONE_YEAR = 60 * 60 * 24 * 365;
const EIGHT_HOURS = 60 * 60 * 8;

const cookieDefaults = {
  httpOnly: true,
  sameSite: "lax",
  path: "/",
  // Secure everywhere except a development build, which `next dev` serves over plain http.
  secure: !isDevelopmentBuild(),
} as const;

/** Market switcher: remembers the chosen market. Every later API call sends it as X-Market. */
export const selectMarket = sameOriginAction(async function selectMarket(formData: FormData): Promise<void> {
  if ((await getStaffSession()) === null) redirect("/sign-in");
  const context = await getMarketContext();
  const market = context.kind === "loaded" ? chosenMarket(context.markets, formData.get("market")) : null;
  if (market !== null) {
    (await cookies()).set(MARKET_COOKIE, market, { ...cookieDefaults, maxAge: ONE_YEAR });
  }
});

/** Language switch, available before and after sign-in. */
export const selectLocale = sameOriginAction(async function selectLocale(formData: FormData): Promise<void> {
  const locale = formData.get("locale");
  if (isLocale(locale)) {
    (await cookies()).set(LOCALE_COOKIE, locale, { ...cookieDefaults, maxAge: ONE_YEAR });
  }
});

export interface DevelopmentSignInState {
  readonly error: { readonly kind: "name" } | { readonly kind: "permission"; readonly code: string } | null;
}

/** The development-only sign-in placeholder (lib/session/development-session.ts). */
export const signInForDevelopment = sameOriginAction(async function signInForDevelopment(_previous: DevelopmentSignInState, formData: FormData): Promise<DevelopmentSignInState> {
  if (!(await isDevelopmentSignInAllowed())) {
    // Where the form is not offered, refuse a hand-made request too, and set no cookie.
    return { error: null };
  }
  const parsed = parseDevelopmentSignIn(String(formData.get("displayName") ?? ""), String(formData.get("permissions") ?? ""));
  if (!parsed.ok) return { error: parsed.error };
  (await cookies()).set(DEVELOPMENT_SESSION_COOKIE, encodeDevelopmentSession(parsed.session), {
    ...cookieDefaults,
    maxAge: EIGHT_HOURS,
  });
  redirect("/");
});

export const signOut = sameOriginAction(async function signOut(): Promise<void> {
  (await cookies()).delete(DEVELOPMENT_SESSION_COOKIE);
  redirect("/sign-in");
});
