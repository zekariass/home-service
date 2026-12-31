import { isLocale, locales, type Locale } from "@home-service/i18n/website";

/*
 * The website's language is the first segment of every path (/en/…, /am/…), so a page and its
 * language are one URL: it can be shared, cached and indexed per language. A visitor without one
 * in the path is sent to the language of the hs-locale cookie (their last choice), else the best
 * match of their browser's Accept-Language, else English, the reference language.
 */

export const LOCALE_COOKIE = "hs-locale";
export const DEFAULT_LOCALE: Locale = "en";

export { isLocale, locales, type Locale };

/** The best supported language of an Accept-Language header, or null. */
export function localeFromAcceptLanguage(header: string | null): Locale | null {
  if (header === null) return null;
  const ranked = header
    .split(",")
    .map((part, index) => {
      const [range = "", ...parameters] = part.trim().split(";");
      const q = parameters.map((p) => p.trim()).find((p) => p.startsWith("q="));
      const weight = q === undefined ? 1 : Number(q.slice(2));
      return { language: range.trim().toLowerCase().split("-")[0] ?? "", weight: Number.isFinite(weight) ? weight : 0, index };
    })
    .filter((entry) => entry.weight > 0)
    .sort((a, b) => b.weight - a.weight || a.index - b.index);
  for (const { language } of ranked) {
    if (isLocale(language)) return language;
  }
  return null;
}

export function preferredLocale(cookie: string | undefined, acceptLanguage: string | null): Locale {
  if (isLocale(cookie)) return cookie;
  return localeFromAcceptLanguage(acceptLanguage) ?? DEFAULT_LOCALE;
}

/** The same path in another language: /en/account → /am/account. */
export function switchLocalePath(path: string, locale: Locale): string {
  const segments = path.split("/");
  if (isLocale(segments[1])) segments[1] = locale;
  else segments.splice(1, 0, locale);
  const joined = segments.join("/");
  return joined.endsWith("/") && joined.length > locale.length + 1 ? joined.slice(0, -1) : joined;
}

/** The other languages, in the catalogue's order. */
export function otherLocales(locale: Locale): Locale[] {
  return locales.filter((candidate) => candidate !== locale);
}
