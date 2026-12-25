import type { Locale } from "@home-service/i18n";

/*
 * The payment-link checkout's pages (P1.D3). None carries the token: it is in the link's cookie
 * (token.ts). `/pay/<token>` itself is only the link the customer receives.
 */

/** The checkout, optionally with a method chosen ("I didn't get the prompt") or a notice. */
export function linkCheckoutPath(locale: Locale, query: { readonly method?: string; readonly notice?: string; readonly link?: "invalid" } = {}): string {
  const search = new URLSearchParams();
  for (const [name, value] of Object.entries(query)) if (value !== undefined) search.set(name, value);
  const text = search.toString();
  return `/pay/${locale}/checkout${text === "" ? "" : `?${text}`}`;
}

/** The waiting screen of an attempt started through the link. */
export function linkAttemptPath(locale: Locale, attemptId: string): string {
  return `/pay/${locale}/attempts/${attemptId}`;
}

/** The gateway's return URL for an attempt started through the link: it names the attempt only. */
export function linkReturnPath(attemptId: string): string {
  return `/pay/return/${attemptId}`;
}

/** The same page in another language: `/pay/<locale>/…`. */
export function linkPathIn(path: string, locale: Locale): string {
  return path.replace(/^\/pay\/[^/]+/, `/pay/${locale}`);
}
