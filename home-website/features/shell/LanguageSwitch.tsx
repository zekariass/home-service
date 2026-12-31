"use client";

import { createTranslator, locales, type Locale } from "@home-service/i18n/website";
import { usePathname } from "next/navigation";

import { Icon } from "@/components/ui/Icon";
import { switchLocalePath } from "@/lib/i18n/locale";

import styles from "./Shell.module.css";

/**
 * The language switch: the same page in each language. Plain links (a full page load), so the new
 * language's fonts and messages load with the page and the proxy remembers the choice in
 * hs-locale. Each name is written in its own language, with `lang` on it (WCAG 3.1.2).
 */
export function LanguageSwitch({ locale }: { locale: Locale }) {
  return <LanguageLinks locale={locale} pathname={usePathname()} />;
}

/** The links; without the path (before it is known), each language's home page. */
export function LanguageLinks({ locale, pathname: path }: { locale: Locale; pathname: string | null }) {
  const t = createTranslator(locale, "websiteShell");
  const pathname = path ?? `/${locale}`;
  return (
    <nav aria-label={t("language.label")} className={styles.languages}>
      <Icon name="globe" size={20} />
      <ul className={styles.languageList}>
        {locales.map((candidate) => (
          <li key={candidate}>
            {candidate === locale ? (
              <span className={`text-label-m ${styles.languageCurrent}`} lang={candidate} aria-current="true">
                {createTranslator(candidate, "websiteShell")(`language.${candidate}`)}
              </span>
            ) : (
              <a href={switchLocalePath(pathname, candidate)} hrefLang={candidate} lang={candidate} className={`text-label-m ${styles.languageLink}`}>
                {createTranslator(candidate, "websiteShell")(`language.${candidate}`)}
              </a>
            )}
          </li>
        ))}
      </ul>
    </nav>
  );
}
