import { isLocale } from "@home-service/i18n/website";
import { locale as localeParam } from "next/root-params";

import { NotFoundView } from "@/features/shell/NotFoundView";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";

// not-found.tsx receives no params; the language is the root parameter (next/root-params).
export default async function NotFound() {
  const value = await localeParam();
  return <NotFoundView locale={isLocale(value) ? value : DEFAULT_LOCALE} />;
}
