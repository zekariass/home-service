import { createTranslator, isLocale } from "@home-service/i18n";
import Link from "next/link";
import { locale as localeParam } from "next/root-params";

import { buttonClass } from "@/components/ui/ui";
import { DEFAULT_LOCALE } from "@/lib/i18n/locale";

import styles from "./not-found.module.css";

// not-found.tsx receives no params; the language is the root parameter (next/root-params).
export default async function NotFound() {
  const value = await localeParam();
  const locale = isLocale(value) ? value : DEFAULT_LOCALE;
  const t = createTranslator(locale, "websiteShell");
  return (
    <div className={`page-width ${styles.page}`}>
      <h1 className="text-title-l">{t("notFound.title")}</h1>
      <p className="text-body-l">{t("notFound.body")}</p>
      <Link href={`/${locale}`} className={buttonClass("primary")}>
        {t("notFound.home")}
      </Link>
    </div>
  );
}
