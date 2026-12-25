import { NextResponse, type NextRequest } from "next/server";

import { apiBaseUrl } from "@/lib/api/config";
import { isLocale, LOCALE_COOKIE, preferredLocale } from "@/lib/i18n/locale";
import { runtimeVariable } from "@/lib/runtime/environment";
import { cookieDefaults, openSession, sealSession, SESSION_COOKIE, sessionCookieMaxAge } from "@/lib/session/cookies";
import { sessionKeys } from "@/lib/session/keys";
import { needsRefresh, refreshSession } from "@/lib/session/refresh";

/*
 * Runs before every page and server action (Next.js 16 Proxy, Node.js runtime):
 *
 * 1. CSRF. Server actions are POSTs, and Next.js already refuses one whose Origin names another
 *    host; it lets one without an Origin through. The website also refuses every non-GET request
 *    whose Origin is missing or another site's (or whose Sec-Fetch-Site says cross-site), on top of
 *    the SameSite=Lax session cookie. HOME_WEBSITE_ORIGIN, when set, is the only accepted origin
 *    (behind a proxy that rewrites Host).
 * 2. Language. A path without a language is redirected to one (lib/i18n/locale.ts), and the
 *    language of the path is remembered in hs-locale for the next visit to "/".
 * 3. Session refresh. When the access token is about to expire, the tokens are refreshed here,
 *    because server components cannot set cookies: the new sealed session goes to the browser in
 *    Set-Cookie and to this request's render in its Cookie header. A refused refresh token ends the
 *    session (both cookies dropped). lib/session/refresh.ts makes concurrent refreshes share one.
 */

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

export function isSameOriginRequest(request: Pick<NextRequest, "headers">, configuredOrigin: string | undefined): boolean {
  if (request.headers.get("sec-fetch-site") === "cross-site") return false;
  const origin = request.headers.get("origin");
  if (origin === null || origin === "null") return false;
  if (configuredOrigin !== undefined && configuredOrigin.length > 0) return origin === configuredOrigin.replace(/\/+$/, "");
  let host: string;
  try {
    host = new URL(origin).host;
  } catch {
    return false;
  }
  return host === request.headers.get("host");
}

export async function proxy(request: NextRequest): Promise<NextResponse> {
  if (!SAFE_METHODS.has(request.method) && !isSameOriginRequest(request, runtimeVariable("HOME_WEBSITE_ORIGIN"))) {
    return new NextResponse(null, { status: 403 });
  }

  const { pathname, search } = request.nextUrl;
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
  if (sealed !== undefined) {
    const keys = await sessionKeys();
    const session = keys === null ? null : await openSession(keys, sealed, now);
    if (keys === null) {
      // Not configured: sessions are not read anywhere; leave the cookie alone.
    } else if (session === null) {
      request.cookies.delete(SESSION_COOKIE);
      setCookies.push((response) => response.cookies.delete(SESSION_COOKIE));
    } else if (needsRefresh(session, now)) {
      const baseUrl = apiBaseUrl();
      const outcome = baseUrl === null ? ({ kind: "unavailable" } as const) : await refreshSession({ baseUrl }, session, now);
      if (outcome.kind === "refreshed") {
        const value = await sealSession(keys, outcome.session);
        request.cookies.set(SESSION_COOKIE, value);
        setCookies.push((response) =>
          response.cookies.set(SESSION_COOKIE, value, { ...cookieDefaults, maxAge: sessionCookieMaxAge(outcome.session, now) }),
        );
      } else if (outcome.kind === "rejected") {
        request.cookies.delete(SESSION_COOKIE);
        setCookies.push((response) => response.cookies.delete(SESSION_COOKIE));
      }
    }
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

export const config = {
  // Everything but Next.js's own files and the static files of public/ (icons, fonts).
  matcher: ["/((?!_next/|icons/|favicon.ico|robots.txt).*)"],
};
