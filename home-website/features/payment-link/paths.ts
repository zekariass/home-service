import type { Locale } from "@home-service/i18n/website";

/*
 * The payment-link checkout's pages (P1.D3). None carries the token: it is in the link's cookie
 * (token.ts). `/pay/<token>` itself is only the link the customer receives.
 */

/**
 * Why the checkout is shown again: the link is not valid; the page posted was for another link of
 * this browser ("changed"); or the link expired after a request whose answer was lost, so a
 * payment may already be pending ("expiredPending").
 */
export type LinkCheckoutReason = "invalid" | "changed" | "expiredPending";

/** The checkout, optionally with a method chosen ("I didn't get the prompt") or a notice. */
export function linkCheckoutPath(locale: Locale, query: { readonly method?: string; readonly notice?: string; readonly link?: LinkCheckoutReason } = {}): string {
  const search = new URLSearchParams();
  for (const [name, value] of Object.entries(query)) if (value !== undefined) search.set(name, value);
  const text = search.toString();
  return `/pay/${locale}/checkout${text === "" ? "" : `?${text}`}`;
}

/**
 * The waiting screen of an attempt started through the link. `link` is the fingerprint of the
 * link's token (token.ts tokenFingerprint), never the token: the page checks that the browser's
 * link is still the one this attempt was started with. `auto: false` turns automatic updates off.
 */
export function linkAttemptPath(locale: Locale, attemptId: string, options: { readonly link?: string | null; readonly auto?: boolean } = {}): string {
  const search = new URLSearchParams();
  if (options.link) search.set("link", options.link);
  if (options.auto === false) search.set("auto", "off");
  const text = search.toString();
  return `/pay/${locale}/attempts/${attemptId}${text === "" ? "" : `?${text}`}`;
}

/** The gateway's return URL for an attempt started through the link: it names the attempt only. */
export function linkReturnPath(attemptId: string): string {
  return `/pay/return/${attemptId}`;
}

/** The same page in another language: `/pay/<locale>/…`. */
export function linkPathIn(path: string, locale: Locale): string {
  return path.replace(/^\/pay\/[^/]+/, `/pay/${locale}`);
}
