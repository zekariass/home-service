import { isLocale, type Locale } from "@home-service/i18n/admin";

/** Cookie holding the console's language. English is the default (the reference language). */
export const LOCALE_COOKIE = "hs-admin-locale";

export function resolveLocale(value: string | undefined): Locale {
  return isLocale(value) ? value : "en";
}
