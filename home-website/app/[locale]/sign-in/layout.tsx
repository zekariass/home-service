import type { ReactNode } from "react";

/*
 * Sign-in's pages (phone, code, locked).
 *
 * `instant = false`: these pages read the sign-in cookie, the session and the query before they
 * answer and have no <Suspense> boundary, so the server sends the complete page at once, as the
 * account's pages do (app/[locale]/account/layout.tsx). Content streamed inside <Suspense> stays
 * hidden until a script shows it, so without JavaScript a visitor saw only the loading state and
 * could not sign in. The flag turns off the static-shell check for this tree only (Next.js 16,
 * route segment config `instant`). A redirect these pages throw while rendering comes after the
 * response has begun, so proxy.ts makes the same redirects first, as real ones.
 */
export const instant = false;

export default function SignInLayout({ children }: { children: ReactNode }) {
  return children;
}
