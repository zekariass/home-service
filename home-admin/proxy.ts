import { NextResponse, type NextRequest } from "next/server";

import { isSameOriginRequest, originPolicy } from "@/lib/security/origin";

/*
 * Runs before every request (Next.js 16 Proxy, Node.js runtime), static files included.
 *
 * CSRF (H-5). Server actions are POSTs, and Next.js already refuses one whose Origin names another
 * host; it lets one without an Origin through, and an action runs on whatever path it is posted
 * to, a static file's included. The console refuses, with 403, every non-GET request whose Origin
 * is missing or not HOME_ADMIN_ORIGIN (lib/security/origin.ts), on top of the SameSite=Lax cookies,
 * on EVERY path. Each action repeats the check (lib/security/server-action.ts). Only after it, a
 * GET or HEAD of a static file goes on untouched, and any other request to one gets 405.
 *
 * Nothing else happens here: the session, permission and market checks stay in the pages and
 * actions.
 */

const SAFE_METHODS = new Set(["GET", "HEAD", "OPTIONS"]);

/** Next.js's own files and the files of public/: served as they are. */
const STATIC_PATH = /^\/(?:_next\/|icons\/|favicon\.ico$)/;

export function isStaticPath(pathname: string): boolean {
  return STATIC_PATH.test(pathname);
}

export function proxy(request: NextRequest): NextResponse {
  // First, on every path and before anything else.
  if (!SAFE_METHODS.has(request.method) && !isSameOriginRequest(request.headers, originPolicy())) {
    return new NextResponse(null, { status: 403 });
  }
  if (isStaticPath(request.nextUrl.pathname) && !SAFE_METHODS.has(request.method)) {
    return new NextResponse(null, { status: 405 });
  }
  return NextResponse.next();
}

export const config = {
  // Every path: the CSRF check must see every post, a static file's included.
  matcher: ["/:path*"],
};
