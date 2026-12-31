import type { Locale } from "@home-service/i18n/website";
import { NextResponse, type NextRequest } from "next/server";

import { returnPath } from "@/features/sign-in/outcome";
import { apiBaseUrl } from "@/lib/api/config";
import { isLocale, LOCALE_COOKIE, preferredLocale } from "@/lib/i18n/locale";
import { isSameOriginRequest, originPolicy } from "@/lib/security/origin";
import { cookieDefaults, expiredCookieOptions, openSession, openSignInState, sealSession, SESSION_COOKIE, sessionCookieMaxAge, SIGN_IN_COOKIE } from "@/lib/session/cookies";
import { sessionKeys } from "@/lib/session/keys";
import { needsRefresh, refreshSession } from "@/lib/session/refresh";

/*
 * Runs before every request (Next.js 16 Proxy, Node.js runtime), static files included:
 *
 * 1. CSRF. Server actions are POSTs, and Next.js already refuses one whose Origin names another
 *    host; it lets one without an Origin through. The website refuses every non-GET request whose
 *    Origin is missing or not HOME_WEBSITE_ORIGIN (lib/security/origin.ts), on top of the
 *    SameSite=Lax session cookie, on EVERY path: a server action runs on whatever path it is posted
 *    to, a static file's included. Each action repeats the check (lib/security/server-action.ts).
 *    Only after it, a GET or HEAD of a static file goes on untouched.
 * 2. Language. A path without a language is redirected to one (lib/i18n/locale.ts), and the
 *    language of the path is remembered in hs-locale for the next visit to "/".
 * 3. Session refresh. When the access token is about to expire, the tokens are refreshed here,
 *    because server components cannot set cookies: the new sealed session goes to the browser in
 *    Set-Cookie and to this request's render in its Cookie header. A refused refresh token, or a
 *    refresh whose answer was lost, ends the session (the cookie is dropped). lib/session/refresh.ts
 *    makes concurrent refreshes share one and never sends a refresh token twice.
 * 4. The account without a session. A GET of an account page without a session that opens is
 *    redirected to sign-in (307), returning to the page, as requireSession does in the page
 *    (lib/session/server.ts). The account's pages render without <Suspense> (app/[locale]/account/
 *    layout.tsx), and with Cache Components a redirect thrown while one renders comes after the
 *    response has begun: the browser gets a 200 and only a script follows the redirect, so without
 *    JavaScript the page stayed blank. Here it is a real redirect. The gateway's return route
 *    answers for itself (its own 303 to sign-in), and posts are server actions, which check the
 *    session themselves.
 * 5. Sign-in's redirects, for the same reason (its pages render without <Suspense> too,
 *    app/[locale]/sign-in/layout.tsx): with a session, the phone step goes where the visitor was
 *    going (returnPath, the same check of `next` the page makes) and the code step to the account;
 *    the code step without a sign-in in progress goes back to the phone step (?expired=1), deleting
 *    a sign-in cookie that does not open. The pages keep their own checks.
 */

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

/** Next.js's own files and the files of public/: served as they are, with no language or session. */
const STATIC_PATH = /^\/(?:_next\/|icons\/|favicon\.ico$|robots\.txt$)/;

export function isStaticPath(pathname: string): boolean {
  return STATIC_PATH.test(pathname);
}

/** `/pay/…`: the payment-link checkout (app/pay). `/pay` alone is not one of its pages. */
export function isPaymentLinkPath(pathname: string): boolean {
  return pathname.startsWith("/pay/");
}

/** `/<locale>/account` and its pages, not the gateway's return route (a route handler). */
export function isAccountPagePath(pathname: string): boolean {
  const [, locale, area, ...rest] = pathname.split("/");
  return isLocale(locale) && area === "account" && rest.at(-1) !== "return";
}

export async function proxy(request: NextRequest): Promise<NextResponse> {
  // First, on every path and before anything else.
  if (!SAFE_METHODS.has(request.method) && !isSameOriginRequest(request.headers, originPolicy())) {
    return new NextResponse(null, { status: 403 });
  }

  const { pathname, search } = request.nextUrl;
  if (isStaticPath(pathname)) {
    return SAFE_METHODS.has(request.method) ? NextResponse.next() : new NextResponse(null, { status: 405 });
  }
  // The payment-link checkout (P1.D3) has its own root layout and no language prefix, and is not
  // the account: no locale redirect and no session refresh (the link's cookie is scoped to /pay).
  // The origin check above still applies to its posts.
  if (isPaymentLinkPath(pathname)) return NextResponse.next();
  const first = pathname.split("/")[1];
  if (!isLocale(first)) {
    if (!SAFE_METHODS.has(request.method)) return new NextResponse(null, { status: 404 });
    const locale = preferredLocale(request.cookies.get(LOCALE_COOKIE)?.value, request.headers.get("accept-language"));
    const target = request.nextUrl.clone();
    target.pathname = `/${locale}${pathname === "/" ? "" : pathname}`;
    target.search = search;
    return NextResponse.redirect(target, 307);
  }

  const now = Date.now();
  const setCookies: Array<(response: NextResponse) => void> = [];
  const sealed = request.cookies.get(SESSION_COOKIE)?.value;
  let signedIn = false;
  if (sealed !== undefined) {
    const keys = await sessionKeys();
    const session = keys === null ? null : await openSession(keys, sealed, now);
    signedIn = session !== null;
    if (keys === null) {
      // Not configured: sessions are not read anywhere; leave the cookie alone.
    } else if (session === null) {
      request.cookies.delete(SESSION_COOKIE);
      setCookies.push((response) => response.cookies.set(SESSION_COOKIE, "", expiredCookieOptions));
    } else if (needsRefresh(session, now)) {
      const baseUrl = apiBaseUrl();
      const outcome = baseUrl === null ? ({ kind: "unavailable" } as const) : await refreshSession({ baseUrl }, session, now);
      if (outcome.kind === "refreshed") {
        const value = await sealSession(keys, outcome.session);
        request.cookies.set(SESSION_COOKIE, value);
        setCookies.push((response) =>
          response.cookies.set(SESSION_COOKIE, value, { ...cookieDefaults, maxAge: sessionCookieMaxAge(outcome.session, now) }),
        );
      } else if (outcome.kind === "rejected" || outcome.kind === "lost") {
        // Refused, or rotated without the website getting the new tokens: the session is over.
        signedIn = false;
        request.cookies.delete(SESSION_COOKIE);
        setCookies.push((response) => response.cookies.set(SESSION_COOKIE, "", expiredCookieOptions));
      }
    }
  }

  if (!signedIn && (request.method === "GET" || request.method === "HEAD") && isAccountPagePath(pathname)) {
    const target = request.nextUrl.clone();
    // As signInPath(locale, returnTo) in lib/session/server.ts; the pages return to their path alone.
    target.pathname = `/${first}/sign-in`;
    target.search = `?next=${encodeURIComponent(pathname)}`;
    const redirect = NextResponse.redirect(target, 307);
    for (const set of setCookies) set(redirect);
    return redirect;
  }

  const signInRedirect = request.method === "GET" || request.method === "HEAD" ? await signInRedirectOf(request, first, signedIn, now) : null;
  if (signInRedirect !== null) {
    const redirect = NextResponse.redirect(signInRedirect.url, 307);
    for (const set of setCookies) set(redirect);
    // A sign-in cookie that no longer opens (expired, forged, or sealed with a retired key) is
    // deleted, as a session cookie that does not open is.
    if (signInRedirect.dropSignIn) redirect.cookies.set(SIGN_IN_COOKIE, "", expiredCookieOptions);
    return redirect;
  }

  const response = NextResponse.next({ request: { headers: request.headers } });
  for (const set of setCookies) set(response);
  // Only a page the visitor opens counts as a choice, never a prefetch of the other language's link.
  const isDocument = request.headers.get("sec-fetch-dest") === "document";
  if (request.method === "GET" && isDocument && request.cookies.get(LOCALE_COOKIE)?.value !== first) {
    response.cookies.set(LOCALE_COOKIE, first, { ...cookieDefaults, maxAge: 60 * 60 * 24 * 365 });
  }
  return response;
}

/**
 * Where sign-in's page at this path would redirect to, as the sign-in pages do (app/[locale]/sign-in),
 * and whether the sign-in cookie is to be deleted with it; null if nowhere.
 */
async function signInRedirectOf(request: NextRequest, locale: Locale, signedIn: boolean, now: number): Promise<{ url: URL; dropSignIn: boolean } | null> {
  const { pathname, searchParams } = request.nextUrl;
  const at = (path: string, dropSignIn = false) => ({ url: new URL(path, request.url), dropSignIn });
  if (pathname === `/${locale}/sign-in`) {
    if (!signedIn) return null;
    // As the page reads `next` from its query: a string once, an array if repeated (returnPath refuses it).
    const next = searchParams.getAll("next");
    return at(returnPath(next.length <= 1 ? next[0] : next, locale));
  }
  if (pathname !== `/${locale}/sign-in/code`) return null;
  if (signedIn) return at(`/${locale}/account`);
  const keys = await sessionKeys();
  const cookie = request.cookies.get(SIGN_IN_COOKIE)?.value;
  const state = keys === null ? null : await openSignInState(keys, cookie, now);
  // Not configured: cookies are not read anywhere, so the cookie is left alone (as the session's).
  return state === null ? at(`/${locale}/sign-in?expired=1`, keys !== null && cookie !== undefined) : null;
}

export const config = {
  // Every path: the CSRF check must see every post (isStaticPath skips the rest for static files).
  matcher: ["/:path*"],
};
