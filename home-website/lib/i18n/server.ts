import { locale as localeParam } from "next/root-params";
import { notFound } from "next/navigation";

import { isLocale, type Locale } from "./locale";

/**
 * The page's language, the root parameter (next/root-params). Known when the page is prerendered,
 * unlike the other params of a dynamic route, so a page can render its frame in the language before
 * it reads them inside <Suspense>.
 */
export async function pageLocale(): Promise<Locale> {
  const value = await localeParam();
  if (!isLocale(value)) notFound();
  return value;
}
